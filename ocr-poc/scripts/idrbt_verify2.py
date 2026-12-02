"""Second read-only pass: per-field bbox validity, CSV-vs-actual image size, xlsx column semantics, writer/bank leakage across the supplied split.
Aggregates only: no writer names, no cell values other than bank-name category counts."""
import csv, json, re, zipfile, collections, statistics as st
import xml.etree.ElementTree as ET
from pathlib import Path
D, OUT = Path("/data"), Path("/out")
man = json.load(open(OUT / "dataset_manifest.json"))
ann = list(csv.DictReader(open(D / "cheque_annotations.csv", encoding="utf-8-sig")))
F = ["date", "amount", "ifsc", "acno", "sign", "name"]
rep = {}
# --- bbox validity per field
for f in F:
    bad = collections.Counter(); areas = []; wr = []; hr = []; pos = []
    for r in ann:
        W, H = float(r["image_width"]), float(r["image_height"]); a = man[r["filename"]]
        if (W, H) != (a["width"], a["height"]): bad["csv_size_differs_from_tif"] += 1
        x0, y0, x1, y1 = (float(r[f"{f}_{k}"]) for k in ("xmin", "ymin", "xmax", "ymax"))
        if not (x0 < x1 and y0 < y1): bad["inverted_or_zero"] += 1
        if x0 < 0 or y0 < 0 or x1 > W or y1 > H: bad["outside_image"] += 1
        areas.append((x1 - x0) * (y1 - y0) / (W * H)); wr.append((x1 - x0) / W); hr.append((y1 - y0) / H); pos.append(((x0 + x1) / 2 / W, (y0 + y1) / 2 / H))
    rep[f] = dict(problems=dict(bad), area_frac_median=round(st.median(areas), 4), w_frac_range=[round(min(wr), 3), round(max(wr), 3)], h_frac_range=[round(min(hr), 3), round(max(hr), 3)],
                  centre_x_range=[round(min(p[0] for p in pos), 2), round(max(p[0] for p in pos), 2)], centre_y_range=[round(min(p[1] for p in pos), 2), round(max(p[1] for p in pos), 2)])
# overlaps between different fields on the same cheque
ov = collections.Counter()
for r in ann:
    bx = {f: [float(r[f"{f}_{k}"]) for k in ("xmin", "ymin", "xmax", "ymax")] for f in F}
    for i, a in enumerate(F):
        for b in F[i + 1:]:
            A, B = bx[a], bx[b]
            iw, ih = min(A[2], B[2]) - max(A[0], B[0]), min(A[3], B[3]) - max(A[1], B[1])
            if iw > 0 and ih > 0: ov[f"{a}&{b}"] += 1
rep["cross_field_box_overlaps_count_of_cheques"] = dict(ov)
# --- xlsx semantics
ns = {"m": "http://schemas.openxmlformats.org/spreadsheetml/2006/main"}
with zipfile.ZipFile(D / "DATA.xlsx") as z:
    sst = ["".join(t.text or "" for t in si.iter("{%s}t" % ns["m"])) for si in ET.fromstring(z.read("xl/sharedStrings.xml")).findall("m:si", ns)]
    def sheet(n):
        rows = []
        for r in ET.fromstring(z.read(n)).find("m:sheetData", ns):
            d = {}
            for c in r:
                v = c.find("m:v", ns); col = re.match(r"[A-Z]+", c.get("r")).group(0)
                d[col] = None if v is None else (sst[int(v.text)] if c.get("t") == "s" else v.text)
            rows.append(d)
        return rows
    s1, s2 = sheet("xl/worksheets/sheet1.xml"), sheet("xl/worksheets/sheet2.xml")
hdr, body = s1[0], s1[1:]
sem = {}
for c, name in hdr.items():
    vals = [(r.get(c) or "").strip() for r in body]; num = [v for v in vals if re.fullmatch(r"-?\d+(\.\d+)?", v)]
    sem[name.strip()] = dict(distinct=len(set(vals)), numeric_values=len(num), looks=("numeric" if len(num) == len(vals) else "text"),
                             **({"min": min(map(float, num)), "max": max(map(float, num))} if num and len(num) == len(vals) and len(set(vals)) > 12 else {}))
rep["xlsx_columns"] = sem
bank_col = [c for c, n in hdr.items() if "BANK" in n.upper()][0]
rep["bank_name_distribution"] = collections.Counter((r.get(bank_col) or "").strip() for r in body).most_common()
rep["pen_details_sheet"] = dict(rows=len(s2), header=s2[0])
# --- join to split and check leakage
num = lambda s: re.sub(r"\.0$", "", s.strip()).lstrip("0")
by_no = {num(r["A"]): r for r in body}
sp = {}
for r in ann:
    n = re.match(r"Cheque (\d+)", r["filename"], re.I).group(1).lstrip("0"); sp[n] = r["split"]
ucol = [c for c, n in hdr.items() if re.fullmatch(r"USER [12]", n.strip())]
members = collections.defaultdict(set)
for n, s in sp.items():
    for c in ucol: members[(by_no[n].get(c) or "").strip()].add(s)
rep["writers_distinct"] = len(members)
rep["writers_in_more_than_one_split"] = sum(1 for v in members.values() if len(v) > 1)
rep["cheques_per_split"] = collections.Counter(sp.values())
rep["bank_by_split"] = {s: dict(collections.Counter((by_no[n].get(bank_col) or "").strip() for n, x in sp.items() if x == s)) for s in ("train", "validation", "test")}
wc = collections.Counter(w for n in sp for w in [(by_no[n].get(c) or "").strip() for c in ucol])
rep["cheques_per_writer_distribution"] = collections.Counter(wc.values()).most_common()
print(json.dumps(rep, indent=1, default=str))
(OUT / "dataset_verification_2.json").write_text(json.dumps(rep, indent=1, default=str))
