"""Read-only verification of the IDRBT cheque dataset. Dataset mounted read-only at /data; writes only to /out.
Prints structure and aggregate counts ONLY (no cell values / transcriptions), because metadata may contain account details."""
import csv, hashlib, json, re, zipfile, collections
import xml.etree.ElementTree as ET
from pathlib import Path
from PIL import Image
Image.MAX_IMAGE_PIXELS = None

D, OUT = Path("/data"), Path("/out")
rep = {}

# ---------- images
imgs = sorted((D / "300").glob("*"))
tifs = [p for p in imgs if p.suffix.lower() in (".tif", ".tiff")]
rep["image_dir_entries"] = len(imgs); rep["tif_count"] = len(tifs)
rep["non_tif_in_image_dir"] = [p.name for p in imgs if p not in tifs]
man, sizes = {}, {}
for p in tifs:
    h = hashlib.sha256(p.read_bytes()).hexdigest()
    with Image.open(p) as im:
        sizes[p.name] = im.size
        man[p.name] = dict(sha256=h, bytes=p.stat().st_size, width=im.size[0], height=im.size[1], mode=im.mode,
                           dpi=[round(float(x)) for x in im.info.get("dpi", (0, 0))], compression=im.info.get("compression"),
                           frames=getattr(im, "n_frames", 1))
(OUT / "dataset_manifest.json").write_text(json.dumps(man, indent=1))
dup = collections.defaultdict(list)
for n, m in man.items(): dup[m["sha256"]].append(n)
rep["exact_duplicate_groups"] = [v for v in dup.values() if len(v) > 1]
pat = re.compile(r"^Cheque (\d+)\.tif$", re.I)
rep["names_not_matching_pattern"] = [n for n in man if not pat.match(n)]
nums = sorted(int(pat.match(n).group(1)) for n in man if pat.match(n))
rep["image_number_range"] = [nums[0], nums[-1]] if nums else None
rep["image_numbers_gaps_in_range"] = [i for i in range(nums[0], nums[-1] + 1) if i not in set(nums)] if nums else None
rep["dims_distribution"] = collections.Counter(f"{m['width']}x{m['height']}" for m in man.values()).most_common(8)
rep["mode_distribution"] = collections.Counter(m["mode"] for m in man.values()).most_common()
rep["dpi_distribution"] = collections.Counter(str(m["dpi"]) for m in man.values()).most_common()
rep["compression_distribution"] = collections.Counter(str(m["compression"]) for m in man.values()).most_common()
rep["multi_frame_images"] = [n for n, m in man.items() if m["frames"] > 1]
rep["bytes_min_max"] = [min(m["bytes"] for m in man.values()), max(m["bytes"] for m in man.values())]

# ---------- xlsx (stdlib; values never printed)
ns = {"m": "http://schemas.openxmlformats.org/spreadsheetml/2006/main"}
with zipfile.ZipFile(D / "DATA.xlsx") as z:
    names = z.namelist()
    wbx = ET.fromstring(z.read("xl/workbook.xml"))
    rep["xlsx_sheets"] = [s.get("name") for s in wbx.find("m:sheets", ns)]
    sst = []
    if "xl/sharedStrings.xml" in names:
        for si in ET.fromstring(z.read("xl/sharedStrings.xml")).findall("m:si", ns):
            sst.append("".join(t.text or "" for t in si.iter("{%s}t" % ns["m"])))
    sheetfile = sorted(n for n in names if n.startswith("xl/worksheets/sheet"))[0]
    rows = []
    for r in ET.fromstring(z.read(sheetfile)).find("m:sheetData", ns):
        cells = {}
        for c in r:
            col = re.match(r"[A-Z]+", c.get("r")).group(0); v = c.find("m:v", ns); t = c.get("t")
            if t == "inlineStr": val = "".join(x.text or "" for x in c.iter("{%s}t" % ns["m"]))
            elif v is None: val = None
            elif t == "s": val = sst[int(v.text)]
            else: val = v.text
            cells[col] = val
        rows.append(cells)
cols = sorted({k for r in rows for k in r}, key=lambda s: (len(s), s))
header = rows[0]
rep["xlsx_header"] = {c: header.get(c) for c in cols}
body = rows[1:]
rep["xlsx_data_rows"] = len(body)
rep["xlsx_non_empty_per_column"] = {header.get(c) or c: sum(1 for r in body if (r.get(c) or "").strip() != "") for c in cols}
key = cols[0]
xl_keys = [(r.get(key) or "").strip() for r in body if (r.get(key) or "").strip()]
rep["xlsx_key_column"] = header.get(key)
rep["xlsx_duplicate_keys"] = [k for k, c in collections.Counter(xl_keys).items() if c > 1]
def norm(s): s = re.sub(r"\.0$", "", s.strip()); return s.lstrip("0") or "0"
img_keys = {norm(str(i)) for i in nums}; xl_norm = {norm(k) for k in xl_keys}
rep["match_image_vs_xlsx"] = dict(images=len(img_keys), xlsx_keys=len(xl_norm), matched=len(img_keys & xl_norm),
    images_without_xlsx=sorted(img_keys - xl_norm, key=int), xlsx_without_image=sorted(xl_norm - img_keys, key=lambda s: (not s.isdigit(), s)))

# ---------- annotations csv
with open(D / "cheque_annotations.csv", encoding="utf-8-sig", newline="") as f:
    rd = csv.DictReader(f); ann = list(rd); fields = rd.fieldnames
rep["csv_columns"] = fields; rep["csv_rows"] = len(ann)
rep["csv_non_empty_per_column"] = {c: sum(1 for r in ann if (r.get(c) or "").strip()) for c in fields}
rep["csv_low_cardinality_columns"] = {c: dict(collections.Counter(r.get(c) for r in ann)) for c in fields if len({r.get(c) for r in ann}) <= 12}
fn = "filename" if "filename" in fields else fields[0]
img_lower = {n.lower(): n for n in man}
ann_names = collections.Counter((r.get(fn) or "").strip().lower() for r in ann)
rep["csv_filename_column"] = fn
rep["csv_distinct_filenames"] = len(ann_names)
rep["csv_rows_per_image_distribution"] = collections.Counter(ann_names.values()).most_common()
rep["match_image_vs_csv"] = dict(matched=len(set(ann_names) & set(img_lower)), images_without_annotations=sorted(set(img_lower) - set(ann_names)),
    annotations_without_image=sorted(set(ann_names) - set(img_lower)))
# bbox sanity (numeric columns that look like coordinates)
coord = [c for c in fields if re.search(r"x|y|w|h|left|top|right|bottom|bbox|min|max", c, re.I) and c != fn]
rep["csv_coordinate_like_columns"] = coord
bad = collections.Counter(); out_of_img = 0; checked = 0
for r in ann:
    try: vals = {c: float(r[c]) for c in coord if (r.get(c) or "").strip() != ""}
    except ValueError: bad["non_numeric"] += 1; continue
    nm = img_lower.get((r.get(fn) or "").strip().lower())
    if not vals: bad["no_coords"] += 1; continue
    if any(v < 0 for v in vals.values()): bad["negative"] += 1
    if nm:
        W, H = sizes[nm]; checked += 1
        xs = [v for c, v in vals.items() if re.search(r"x|left|right|w", c, re.I)]; ys = [v for c, v in vals.items() if re.search(r"y|top|bottom|h", c, re.I)]
        if (xs and max(xs) > W * 1.001) or (ys and max(ys) > H * 1.001): out_of_img += 1
rep["csv_bbox_problems"] = dict(bad); rep["csv_rows_with_coords_beyond_image_size"] = out_of_img; rep["csv_rows_checked_against_image_size"] = checked
(OUT / "dataset_verification.json").write_text(json.dumps(rep, indent=1, default=str))
print(json.dumps(rep, indent=1, default=str))
