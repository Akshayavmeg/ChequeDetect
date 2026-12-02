"""Ground-truth relationship probe v2. 28 cheques (every 4th). OCR text only in memory; ONLY numbers written/printed.
Strings are split into TYPED segments (digits / amount-words / alpha-name / other) with a comma-between-digits-safe splitter, then each segment
is compared with the OCR text inside GT boxes, true cheque vs 27 mismatched cheques (control)."""
import csv, json, re, zipfile, collections, statistics as st
import xml.etree.ElementTree as ET
from difflib import SequenceMatcher
from pathlib import Path
import numpy as np, cv2
from hybrid_ocr import HybridOCR
D, OUT = Path("/data"), Path("/out")
F = ["date", "amount", "ifsc", "acno", "sign", "name"]
ann = {r["filename"]: r for r in csv.DictReader(open(D / "cheque_annotations.csv", encoding="utf-8-sig"))}
ns = {"m": "http://schemas.openxmlformats.org/spreadsheetml/2006/main"}
with zipfile.ZipFile(D / "DATA.xlsx") as z:
    sst = ["".join(t.text or "" for t in si.iter("{%s}t" % ns["m"])) for si in ET.fromstring(z.read("xl/sharedStrings.xml")).findall("m:si", ns)]
    rows = []
    for r in ET.fromstring(z.read("xl/worksheets/sheet1.xml")).find("m:sheetData", ns):
        d = {}
        for c in r:
            v = c.find("m:v", ns); d[re.match(r"[A-Z]+", c.get("r")).group(0)] = None if v is None else (sst[int(v.text)] if c.get("t") == "s" else v.text)
        rows.append(d)
num_of = lambda f: re.match(r"Cheque (\d+)", f, re.I).group(1).lstrip("0")
meta = {re.sub(r"\.0$", "", r["A"]).strip().lstrip("0"): dict(D=(r["D"] or "").replace("\xa0", " "), G=(r["G"] or "").replace("\xa0", " ")) for r in rows[1:]}
AW = re.compile(r"\b(thousand|lakh|lakhs|hundred|crore|only|rupees?)\b", re.I)
def seg(s):
    parts = [p.strip() for p in re.split(r"(?<!\d),|,(?!\d)", s) if p.strip()]
    out = []
    for p in parts:
        if re.fullmatch(r"[\d\s.,/\-]+", p) and re.search(r"\d", p): t = "digits"
        elif AW.search(p): t = "words"
        elif re.fullmatch(r"[A-Za-z .&']+", p): t = "alpha"
        else: t = "other"
        out.append((t, p))
    return out
allsegs = {n: {c: seg(m[c]) for c in ("D", "G")} for n, m in meta.items()}
res = {"segment_type_patterns_all112": {c: collections.Counter("+".join(t for t, _ in v[c]) for v in allsegs.values()).most_common(8) for c in ("D", "G")}}
files = sorted(ann)[::4]; res["n_cheques"] = len(files); res["chance_top1"] = round(1 / len(files), 3)
ocr = HybridOCR(cpu_threads=2); texts, page = {}, {}
for fn in files:
    img = cv2.imread(str(D / "300" / fn)); H, W = img.shape[:2]; o = ocr.predict(img); assert o.error is None
    boxes = {f: [int(round(float(ann[fn][f"{f}_{k}"]))) for k in ("xmin", "ymin", "xmax", "ymax")] for f in F}; tx = {f: [] for f in F}
    for l in o.lines:
        m = np.zeros((H, W), np.uint8); cv2.fillPoly(m, [np.round(np.array(l.polygon)).astype(np.int32)], 1); a = m.sum()
        for f, (x0, y0, x1, y1) in boxes.items():
            if a and m[y0:y1, x0:x1].sum() / a >= 0.5: tx[f].append(l.text)
    texts[fn] = {f: " ".join(v) for f, v in tx.items()}; page[fn] = " ".join(l.text for l in o.lines)
norm = lambda s: re.sub(r"[^a-z0-9]", "", s.lower()); digs = lambda s: re.sub(r"\D", "", s)
def contain(a, b):
    if not a or not b: return 0.0
    return sum(m.size for m in SequenceMatcher(None, a, b, autojunk=False).get_matching_blocks()) / len(a)
def score(kind, s, text):  # digit segments are compared on digits only, the rest on alnum chars
    return contain(digs(s), digs(text)) if kind == "digits" else contain(norm(s), norm(text))
tests = {}
for col in ("D", "G"):
    for kind in ("digits", "words", "alpha"):
        for box in ("name", "amount", "date", "acno", "ifsc", "page"):
            true_s, top1, strict, ctrl = [], 0, 0, []; n = 0
            for fn in files:
                mine = [s for t, s in allsegs[num_of(fn)][col] if t == kind and (kind != "digits" or len(digs(s)) >= 3)]
                if not mine: continue
                seg_s = max(mine, key=len); tgt = lambda f: page[f] if box == "page" else texts[f][box]
                t = score(kind, seg_s, tgt(fn)); others = []
                for o in files:
                    if o == fn: continue
                    om = [s for tt, s in allsegs[num_of(o)][col] if tt == kind and (kind != "digits" or len(digs(s)) >= 3)]
                    if om: others.append(score(kind, max(om, key=len), tgt(fn)))
                n += 1; true_s.append(t); ctrl += others
                top1 += all(t >= x for x in others); strict += all(t > x for x in others)
            if n >= 10:
                tests[f"{col}|{kind}-segment vs {box}"] = dict(n=n, true_mean=round(st.mean(true_s), 3), control_mean=round(st.mean(ctrl), 3), gap=round(st.mean(true_s) - st.mean(ctrl), 3), top1_incl_ties=f"{top1}/{n}", strictly_best=f"{strict}/{n}",
                                                                      exact_digit_containment=None)
res["relationship_tests_top12_by_gap"] = dict(sorted(tests.items(), key=lambda kv: -kv[1]["gap"])[:12])
# strict digit-equality hypotheses (amount numerals): is the longest digits segment (>=3 digits) fully present in the amount box digits?
for col in ("D", "G"):
    hit = ctl = n = 0
    for fn in files:
        m = [digs(s) for t, s in allsegs[num_of(fn)][col] if t == "digits" and len(digs(s)) >= 3]
        if not m: continue
        n += 1; v = max(m, key=len); hit += v in digs(texts[fn]["amount"]) or v in digs(page[fn])
        ctl += sum(1 for o in files if o != fn and (lambda om: bool(om) and max(om, key=len) in digs(page[fn]))([digs(s) for t, s in allsegs[num_of(o)][col] if t == "digits" and len(digs(s)) >= 3])) / (len(files) - 1)
    res[f"{col}_digits_segment_exactly_found_in_page_text"] = dict(true=f"{hit}/{n}", expected_by_chance_mismatches=round(ctl, 2))
print(json.dumps(res, indent=1)); (OUT / "gt_probe_sample28.json").write_text(json.dumps(res, indent=1))
