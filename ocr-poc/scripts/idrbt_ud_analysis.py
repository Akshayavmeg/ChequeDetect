"""Analysis of USER1/USER2 and LETTERS WRITTEN 1/2 using the official description ('pair of volunteers wrote AND MODIFIED the cheques').
Part 1 structure D vs G (strings, no values printed). Part 2 ink colour per field box vs pen colours (pixels only, all 112). Part 3 line-level OCR probe on 28 cheques
(text in memory only; prints positions/counts, never content). Output: numbers only."""
import csv, json, re, zipfile, collections, statistics as st
import xml.etree.ElementTree as ET
from difflib import SequenceMatcher
from pathlib import Path
import numpy as np, cv2
D, OUT = Path("/data"), Path("/out"); F = ["date", "amount", "ifsc", "acno", "sign", "name"]
ann = {r["filename"]: r for r in csv.DictReader(open(D / "cheque_annotations.csv", encoding="utf-8-sig"))}
ns = {"m": "http://schemas.openxmlformats.org/spreadsheetml/2006/main"}
with zipfile.ZipFile(D / "DATA.xlsx") as z:
    sst = ["".join(t.text or "" for t in si.iter("{%s}t" % ns["m"])) for si in ET.fromstring(z.read("xl/sharedStrings.xml")).findall("m:si", ns)]
    def sheet(n):
        rows = []
        for r in ET.fromstring(z.read(n)).find("m:sheetData", ns):
            d = {}
            for c in r:
                v = c.find("m:v", ns); d[re.match(r"[A-Z]+", c.get("r")).group(0)] = None if v is None else (sst[int(v.text)] if c.get("t") == "s" else v.text)
            rows.append(d)
        return rows
    s1, s2 = sheet("xl/worksheets/sheet1.xml"), sheet("xl/worksheets/sheet2.xml")
pencol = {r["A"]: (r["C"] or "").strip().lower() for r in s2[1:] if r.get("A")}
key = lambda s: re.sub(r"\.0$", "", s.strip()).lstrip("0")
meta = {key(r["A"]): dict(u1=r["B"], p1=pencol[r["C"]], u2=r["E"], p2=pencol[r["F"]], D=(r["D"] or "").replace("\xa0", " "), G=(r["G"] or "").replace("\xa0", " ")) for r in s1[1:]}
num_of = lambda f: key(re.match(r"Cheque (\d+)", f, re.I).group(1)); files = sorted(ann)
AW = re.compile(r"\b(thousand|lakh|lakhs|hundred|crore|only|rupees?)\b", re.I)
def seg(s):
    out = []
    for p in [p.strip() for p in re.split(r"(?<!\d),|,(?!\d)", s) if p.strip()]:
        t = "digits" if re.fullmatch(r"[\d\s.,/\-]+", p) and re.search(r"\d", p) else "words" if AW.search(p) else "alpha" if re.fullmatch(r"[A-Za-z .&']+", p) else "other"
        out.append((t, p))
    return out
norm = lambda s: re.sub(r"[^a-z0-9]", "", s.lower()); digs = lambda s: re.sub(r"\D", "", s)
sm = lambda a, b: SequenceMatcher(None, a, b, autojunk=False).ratio() if a and b else 0.0
res = {}
# ---------- Part 1: D vs G structure
rows = [(num_of(f), seg(meta[num_of(f)]["D"]), seg(meta[num_of(f)]["G"])) for f in files]
Dtypes = collections.Counter("+".join(t for t, _ in d) for _, d, _ in rows); Gtypes = collections.Counter("+".join(t for t, _ in g) for _, _, g in rows)
res["P1_D_pattern"] = Dtypes.most_common(); res["P1_G_pattern"] = Gtypes.most_common()
def same_vs_ctrl(i):
    t, c = [], []
    for a in range(len(rows)):
        da, ga = rows[a][1], rows[a][2]
        if len(da) > i and len(ga) > i:
            t.append(sm(norm(da[i][1]), norm(ga[i][1])))
            b = (a + 17) % len(rows); db, gb = rows[b][1], rows[b][2]
            if len(gb) > i: c.append(sm(norm(da[i][1]), norm(gb[i][1])))
    return dict(true_mean=round(st.mean(t), 3), control_mean=round(st.mean(c), 3), n=len(t), share_true_ge_0_8=round(sum(x >= .8 for x in t) / len(t), 3))
res["P1_D_vs_G_same_row_similarity_by_segment_index"] = {f"seg{i}": same_vs_ctrl(i) for i in range(3)}
rel = collections.Counter(); ratios = []; n = 0
for _, d, g in rows:
    dd = [digs(s) for t, s in d if t == "digits"]; gd = [digs(s) for t, s in g if t == "digits"]
    if not dd or not gd or not dd[-1] or not gd[-1]: rel["missing"] += 1; continue
    a, b = dd[-1], gd[-1]; n += 1
    rel["equal"] += a == b; rel["G_substring_of_D"] += b in a and a != b; rel["D_substring_of_G"] += a in b and a != b
    rel["G_is_prefix_of_D"] += a.startswith(b) and a != b; rel["G_is_suffix_of_D"] += a.endswith(b) and a != b
    rel["G_len_shorter"] += len(b) < len(a); rel["G_len_equal"] += len(b) == len(a); rel["G_len_longer"] += len(b) > len(a)
    if int(b) > 0 and int(a) > 0: ratios.append(round(np.log10(int(a) / int(b))))
res["P1_digit_parts_relation_D_vs_G"] = dict(rel); res["P1_log10_ratio_D_over_G_hist"] = sorted(collections.Counter(ratios).items())
tok = lambda ps: {w for t, p in ps if t == "words" for w in re.findall(r"[a-z]+", p.lower())}
res["P1_words_G_tokens_not_in_D_rows"] = sum(bool(tok(g) - tok(d)) for _, d, g in rows)
res["P1_words_rows_with_words_D_G"] = [sum(bool(tok(d)) for _, d, _ in rows), sum(bool(tok(g)) for _, _, g in rows)]
# ---------- Part 2: ink colour vs pen colour (pixels only)
def ink(img, box):
    x0, y0, x1, y1 = box; roi = img[y0:y1, x0:x1].astype(np.int16); b, g, r = roi[..., 0], roi[..., 1], roi[..., 2]
    lum = (0.114 * b + 0.587 * g + 0.299 * r); dark = lum < 150
    blue = dark & (b - r > 25) & (b - g > 8); other = dark & ~blue
    n = dark.sum(); return (blue.sum() / n if n > 150 else None), int(n)
frac = {f: [] for f in F}
for fn in files:
    img = cv2.imread(str(D / "300" / fn)); m = meta[num_of(fn)]
    for f in F:
        bx = [int(round(float(ann[fn][f"{f}_{k}"]))) for k in ("xmin", "ymin", "xmax", "ymax")]; fr, n = ink(img, bx)
        frac[f].append((m["p1"], m["p2"], fr))
tab = {}
for f in F:
    g = collections.defaultdict(list)
    for p1, p2, fr in frac[f]:
        if fr is None: continue
        g["both_blue" if p1 == p2 == "blue" else "both_black" if p1 == p2 == "black" else "P1blue_P2black" if p1 == "blue" else "P1black_P2blue"].append(fr)
    tab[f] = {k: dict(n=len(v), mean_blue_share_of_ink=round(st.mean(v), 3), median=round(st.median(v), 3)) for k, v in sorted(g.items())}
res["P2_blue_share_of_dark_ink_by_field_and_pen_pairing"] = tab
# ---------- Part 3: line-level OCR probe (28 cheques); positions only
from hybrid_ocr import HybridOCR
ocr = HybridOCR(cpu_threads=2); sample = files[::4]; res["P3_n_cheques"] = len(sample)
lines = {}
for fn in sample:
    o = ocr.predict(str(D / "300" / fn)); assert o.error is None; H = int(ann[fn]["image_height"])
    lines[fn] = [(norm(l.text), np.mean(np.array(l.polygon)[:, 1]) / H) for l in o.lines]
def best(segn, ls):
    sc = [(sum(m.size for m in SequenceMatcher(None, segn, t, autojunk=False).get_matching_blocks()) / len(segn), y) for t, y in ls if t]
    return max(sc) if sc else (0.0, None)
P3 = {}
for col, idx in (("D", 1), ("G", 2)):
    for kind in ("alpha", "words", "digits"):
        for si in range(3):
            tr, ct, ys = [], [], []
            for fn in sample:
                s = seg(meta[num_of(fn)][col]); 
                if len(s) <= si or s[si][0] != kind: continue
                sn = digs(s[si][1]) if kind == "digits" else norm(s[si][1])
                if len(sn) < (3 if kind == "digits" else 3): continue
                sc, y = best(sn, lines[fn] if kind != "digits" else [(digs(t), yy) for t, yy in lines[fn]]); tr.append(sc)
                if sc >= 0.8 and y is not None: ys.append(round(y, 1))
                for o in sample:
                    if o == fn: continue
                    so = seg(meta[num_of(o)][col])
                    if len(so) > si and so[si][0] == kind:
                        sn2 = digs(so[si][1]) if kind == "digits" else norm(so[si][1])
                        if len(sn2) >= 3: ct.append(best(sn2, lines[fn] if kind != "digits" else [(digs(t), yy) for t, yy in lines[fn]])[0])
            if len(tr) >= 8:
                P3[f"{col}.seg{si}.{kind}"] = dict(n=len(tr), best_line_score_true=round(st.mean(tr), 3), control=round(st.mean(ct), 3), share_true_ge_0_8=round(sum(x >= .8 for x in tr) / len(tr), 3),
                                                  share_control_ge_0_8=round(sum(x >= .8 for x in ct) / len(ct), 3), y_band_of_strong_matches=sorted(collections.Counter(ys).items()))
res["P3_segment_best_line_match_and_vertical_position"] = P3
print(json.dumps(res, indent=1)); (OUT / "gt_ud_analysis.json").write_text(json.dumps(res, indent=1))
