"""Ground-truth RELATIONSHIP probe (not a benchmark). 16 cheques (every 7th). OCR text lives only in memory; ONLY numbers are written/printed.
Question: do the DATA.xlsx strings correspond to what is on the matching image? Test: similarity of each xlsx segment to the OCR text inside each GT box
for the TRUE cheque vs the same segment type from the OTHER 15 cheques (mismatch control). If xlsx is ground truth for an image region,
true-pair similarity should clearly beat the control and rank first far more often than chance (1/16)."""
import csv, json, re, zipfile, statistics as st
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
meta = {}
for r in rows[1:]:
    no = re.sub(r"\.0$", "", r["A"]).strip()
    meta[no.lstrip("0")] = dict(cheque_no=no, bank=(r["H"] or "").strip().upper(), D=(r["D"] or "").replace("\xa0", " "), G=(r["G"] or "").replace("\xa0", " "))
files = sorted(ann)[::7]; assert len(files) == 16
num = lambda f: re.match(r"Cheque (\d+)", f, re.I).group(1)
ocr = HybridOCR(cpu_threads=2)
texts, page = {}, {}
for fn in files:
    img = cv2.imread(str(D / "300" / fn)); H, W = img.shape[:2]
    o = ocr.predict(img); assert o.error is None
    boxes = {f: [int(round(float(ann[fn][f"{f}_{k}"]))) for k in ("xmin", "ymin", "xmax", "ymax")] for f in F}
    tx = {f: [] for f in F}
    for l in o.lines:
        m = np.zeros((H, W), np.uint8); cv2.fillPoly(m, [np.round(np.array(l.polygon)).astype(np.int32)], 1); a = m.sum()
        for f, (x0, y0, x1, y1) in boxes.items():
            if a and m[y0:y1, x0:x1].sum() / a >= 0.5: tx[f].append(l.text)
    texts[fn] = {f: " ".join(v) for f, v in tx.items()}; page[fn] = " ".join(l.text for l in o.lines)
norm = lambda s: re.sub(r"[^a-z0-9]", "", s.lower()); digs = lambda s: re.sub(r"\D", "", s)
def contain(seg, text, digits=False):
    a, b = (digs(seg), digs(text)) if digits else (norm(seg), norm(text))
    if not a or not b: return 0.0
    return sum(m.size for m in SequenceMatcher(None, a, b, autojunk=False).get_matching_blocks()) / len(a)
segs = {fn: {c: [s.strip() for s in meta[num(fn).lstrip("0")][c].split(",") if s.strip()] for c in ("D", "G")} for fn in files}
res = {"n_cheques": len(files), "chance_rank1": round(1 / len(files), 3)}
# segment-vs-box matching with mismatch control
tab = {}
for col in ("D", "G"):
    for si in range(3):
        for box in ("name", "amount", "date", "acno", "ifsc"):
            for digits in (False, True):
                true_s, rank1, ctrl = [], 0, []
                valid = [fn for fn in files if len(segs[fn][col]) > si]
                for fn in valid:
                    t = contain(segs[fn][col][si], texts[fn][box], digits); true_s.append(t)
                    others = [contain(segs[o][col][si], texts[fn][box], digits) for o in valid if o != fn]
                    ctrl += others; rank1 += all(t > x for x in others)
                if len(valid) >= 8:
                    tab[f"{col}.seg{si}|{box}|{'digits' if digits else 'chars'}"] = dict(n=len(valid), true_mean=round(st.mean(true_s), 3), control_mean=round(st.mean(ctrl), 3), gap=round(st.mean(true_s) - st.mean(ctrl), 3), rank1=f"{rank1}/{len(valid)}")
res["segment_vs_box"] = dict(sorted(tab.items(), key=lambda kv: -kv[1]["gap"])[:14])
# structural checks that need no xlsx text: cheque number, bank name, IFSC
pref = {"AXIS BANK": "UTIB", "CANARA BANK": "CNRB", "ICICI BANK": "ICIC", "SYNDICATE BANK": "SYNB"}
bankkw = {"AXIS BANK": "axis", "CANARA BANK": "canara", "ICICI BANK": "icici", "SYNDICATE BANK": "syndicate"}
chk = dict(cheque_no_in_page_text=0, cheque_no_padded_in_page_text=0, bank_keyword_in_page_text=0, ifsc_regex_found_in_ifsc_box=0, ifsc_prefix_matches_bank=0, ifsc_box_text_nonempty=0)
for fn in files:
    m = meta[num(fn).lstrip("0")]; pt = norm(page[fn]); pd = digs(page[fn])
    chk["cheque_no_in_page_text"] += m["cheque_no"].lstrip("0") in pd; chk["cheque_no_padded_in_page_text"] += m["cheque_no"].zfill(6) in pd
    chk["bank_keyword_in_page_text"] += bankkw.get(m["bank"], "@@") in pt
    ib = re.sub(r"[^A-Za-z0-9]", "", texts[fn]["ifsc"]).upper(); chk["ifsc_box_text_nonempty"] += bool(ib)
    mm = re.search(r"[A-Z]{4}0[A-Z0-9]{6}", ib); chk["ifsc_regex_found_in_ifsc_box"] += bool(mm); chk["ifsc_prefix_matches_bank"] += bool(mm and mm.group(0)[:4] == pref.get(m["bank"]))
res["structural_checks_of_16"] = chk
res["ocr_text_nonempty_boxes"] = {f: sum(bool(texts[fn][f].strip()) for fn in files) for f in F}
print(json.dumps(res, indent=1)); (OUT / "gt_probe_sample16.json").write_text(json.dumps(res, indent=1))
