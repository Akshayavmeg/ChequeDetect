"""Render localisation overlays. Inputs (all read-only): /data = IDRBT dataset, /res = ocr-poc/results/idrbt. Output: /overlays only.
GREEN = ground-truth boxes (labelled with field name). RED = PaddleOCR detected polygons (thin = not inside any GT box;
thick + field tag = counted as a hit for that field). No recognised text exists in the inputs and none is drawn."""
import csv, json, re, shutil, zipfile, html
import xml.etree.ElementTree as ET
from pathlib import Path
import numpy as np, cv2
from PIL import Image, ImageDraw, ImageFont
Image.MAX_IMAGE_PIXELS = None
D, RES, OUT = Path("/data"), Path("/res"), Path("/overlays")
F = ["date", "amount", "ifsc", "acno", "sign", "name"]
LABEL = dict(date="DATE", amount="AMOUNT", ifsc="IFSC", acno="ACCOUNT NO", sign="SIGNATURE", name="NAME")
GREEN, RED, DARK = (0, 170, 0), (225, 0, 0), (30, 30, 30)
ann = {r["filename"]: r for r in csv.DictReader(open(D / "cheque_annotations.csv", encoding="utf-8-sig"))}
raw = {}
for l in open(RES / "raw_hybrid.jsonl"):
    e = json.loads(l); raw[e["filename"]] = e
scores = json.load(open(RES / "per_image_scores.json"))["hybrid"]
# bank category per image
ns = {"m": "http://schemas.openxmlformats.org/spreadsheetml/2006/main"}
with zipfile.ZipFile(D / "DATA.xlsx") as z:
    sst = ["".join(t.text or "" for t in si.iter("{%s}t" % ns["m"])) for si in ET.fromstring(z.read("xl/sharedStrings.xml")).findall("m:si", ns)]
    rows = []
    for r in ET.fromstring(z.read("xl/worksheets/sheet1.xml")).find("m:sheetData", ns):
        d = {}
        for c in r:
            v = c.find("m:v", ns); d[re.match(r"[A-Z]+", c.get("r")).group(0)] = None if v is None else (sst[int(v.text)] if c.get("t") == "s" else v.text)
        rows.append(d)
bank_by_no = {re.sub(r"\.0$", "", r["A"]).lstrip("0"): (r["H"] or "").strip() for r in rows[1:]}
files = sorted(ann)
bank = {f: bank_by_no[re.match(r"Cheque (\d+)", f, re.I).group(1).lstrip("0")] for f in files}

def font(sz): return ImageFont.load_default(size=sz)
def hit_ids(fn, W, H):
    """Which detections count as a hit for which field: same >=50%-of-own-area rule as the scoring."""
    out = {}
    boxes = {f: [int(round(float(ann[fn][f"{f}_{k}"]))) for k in ("xmin", "ymin", "xmax", "ymax")] for f in F}
    for i, (poly, _, _) in enumerate(raw[fn]["dets"]):
        m = np.zeros((H, W), np.uint8); cv2.fillPoly(m, [np.round(np.array(poly)).astype(np.int32)], 1); a = m.sum()
        for f, (x0, y0, x1, y1) in boxes.items():
            if a and m[y0:y1, x0:x1].sum() / a >= 0.5: out.setdefault(i, []).append(f)
    return out, boxes

def render(fn, idx):
    img = Image.open(D / "300" / fn).convert("RGB"); W, H = img.size
    hits, boxes = hit_ids(fn, W, H)
    dr = ImageDraw.Draw(img, "RGBA")
    for i, (poly, _, _) in enumerate(raw[fn]["dets"]):           # detections first (under GT boxes)
        pts = [tuple(p) for p in poly]
        if i in hits: dr.line(pts + [pts[0]], fill=RED + (255,), width=5)
        else: dr.line(pts + [pts[0]], fill=RED + (150,), width=2)
    ft = font(30)
    for i, fl in hits.items():                                    # red field tags on hit polygons
        x, y = np.array(raw[fn]["dets"][i][0]).min(0)
        t = "/".join(LABEL[f][:3] for f in fl); w = dr.textlength(t, font=font(22))
        dr.rectangle([x, y - 26, x + w + 8, y - 2], fill=RED + (230,)); dr.text((x + 4, y - 26), t, fill=(255, 255, 255), font=font(22))
    for f, (x0, y0, x1, y1) in boxes.items():                     # GT boxes + green labels
        dr.rectangle([x0, y0, x1, y1], outline=GREEN + (255,), width=6)
        w = dr.textlength(LABEL[f], font=ft); ty = y1 + 2 if y1 + 36 < H else y0 - 36
        dr.rectangle([x0, ty, x0 + w + 10, ty + 34], fill=GREEN + (235,)); dr.text((x0 + 5, ty + 1), LABEL[f], fill=(255, 255, 255), font=ft)
    # header strip with legend + per-field metrics (field names and numbers only)
    S = scores[fn]; hdr_h = 150
    canvas = Image.new("RGB", (W, H + hdr_h), (245, 245, 245)); canvas.paste(img, (0, hdr_h)); c = ImageDraw.Draw(canvas)
    c.text((16, 8), f"#{idx:03d}  {fn}   split={ann[fn]['split']}   bank={bank[fn]}", fill=DARK, font=font(34))
    c.rectangle([16, 58, 56, 82], outline=GREEN, width=6); c.text((66, 56), "ground-truth field box (label = field)", fill=DARK, font=font(26))
    c.line([(760, 70), (800, 70)], fill=RED, width=5); c.text((810, 56), "detected text region counted as hit (tag = field)", fill=DARK, font=font(26))
    c.line([(1470, 70), (1510, 70)], fill=(225, 120, 120), width=2); c.text((1520, 56), "detected text region, not inside any GT box", fill=DARK, font=font(26))
    line = "   ".join(f"{LABEL[f]}: {'MISS' if not S[f]['hit'] else 'IoU %.2f cov %.2f' % (S[f]['iou'], S[f]['coverage'])}" for f in F)
    c.text((16, 98), line, fill=DARK, font=font(28))
    return canvas

OUT.mkdir(parents=True, exist_ok=True)
for sub in ("all", "thumbs", "selected"): (OUT / sub).mkdir(exist_ok=True)
names = {}
for idx, fn in enumerate(files, 1):
    out = OUT / "all" / f"{idx:03d}_{Path(fn).stem.replace(' ', '_')}.jpg"; names[fn] = out
    cv = render(fn, idx); cv.save(out, quality=88)
    t = cv.copy(); t.thumbnail((700, 700)); t.save(OUT / "thumbs" / out.name, quality=80)
    if idx % 20 == 0: print(f"{idx}/112", flush=True)

# selections (rule-based, from the existing scores; hybrid == standard)
def iou(fn, f): return scores[fn][f]["iou"]
sel = {}
sel["1_amount_not_localised"] = [fn for fn in files if not scores[fn]["amount"]["hit"]]
sel["2_account_number_lowest_iou"] = sorted(files, key=lambda x: iou(x, "acno"))[:8]
sel["3_ifsc_lowest_iou"] = sorted(files, key=lambda x: iou(x, "ifsc"))[:6]
sel["4_amount_lowest_iou_among_hits"] = sorted([x for x in files if scores[x]["amount"]["hit"]], key=lambda x: iou(x, "amount"))[:8]
mean_iou = lambda x: sum(iou(x, f) for f in F) / 6
sel["5_strong_highest_mean_iou"] = sorted(files, key=mean_iou, reverse=True)[:8]
for cat, lst in sel.items():
    (OUT / "selected" / cat).mkdir(exist_ok=True)
    for fn in lst: shutil.copy(names[fn], OUT / "selected" / cat / names[fn].name)

# contact sheets (thumbnails, 3 x 5 per sheet) + index.html
cols, per = 3, 15
thumbs = sorted((OUT / "thumbs").glob("*.jpg"))
for s in range(0, len(thumbs), per):
    ch = thumbs[s:s + per]; tw, th = 700, max(Image.open(t).size[1] for t in ch)
    sheet = Image.new("RGB", (cols * (tw + 10) + 10, ((len(ch) + cols - 1) // cols) * (th + 10) + 10), (255, 255, 255))
    for j, t in enumerate(ch):
        im = Image.open(t); sheet.paste(im, (10 + (j % cols) * (tw + 10), 10 + (j // cols) * (th + 10)))
    sheet.save(OUT / f"contact_sheet_{s // per + 1:02d}.jpg", quality=85)
def row(fn):
    n = names[fn].name; S = scores[fn]
    cells = " | ".join(f"{LABEL[f]} {'MISS' if not S[f]['hit'] else '%.2f' % S[f]['iou']}" for f in F)
    return f'<div class="c"><a href="all/{n}"><img src="thumbs/{n}" loading="lazy"></a><div>{html.escape(fn)} &middot; {ann[fn]["split"]} &middot; {html.escape(bank[fn])}<br><small>IoU: {cells}</small></div></div>'
h = ["<!doctype html><meta charset=utf-8><title>IDRBT localisation overlays</title><style>body{font:14px sans-serif;margin:16px}.c{display:inline-block;width:46%;vertical-align:top;margin:6px}img{width:100%;border:1px solid #999}h2{margin-top:32px}</style>",
     "<h1>IDRBT field-localisation overlays (local files only)</h1><p><b>Green</b> = ground-truth field box (labelled). <b>Red thick + tag</b> = detected text region counted as a hit for that field. <b>Red thin</b> = detected text region outside every GT box. Localisation only: no recognised text is stored or shown. Click a thumbnail for the full-resolution overlay.</p>"]
titles = {"1_amount_not_localised": "Amount not localised (no hit)", "2_account_number_lowest_iou": "Account number: lowest IoU", "3_ifsc_lowest_iou": "IFSC: lowest IoU",
          "4_amount_lowest_iou_among_hits": "Amount: lowest IoU (among hits)", "5_strong_highest_mean_iou": "Strong localisation: highest mean IoU across the six fields"}
for cat, lst in sel.items(): h.append(f"<h2>{titles[cat]}</h2>" + "".join(row(fn) for fn in lst))
h.append("<h2>All 112 images</h2>" + "".join(row(fn) for fn in files))
(OUT / "index.html").write_text("\n".join(h), encoding="utf-8")
(OUT / "README.txt").write_text("Overlays of PaddleOCR detected text regions vs IDRBT ground-truth field boxes. Generated locally from the original images (read-only) and saved results. No recognised text is drawn or stored.\nOpen index.html. all/ = full-res overlays, selected/ = categories, contact_sheet_*.jpg = overview sheets.\n", encoding="utf-8")
print("overlays", len(list((OUT / "all").glob("*.jpg"))), "selected", {k: len(v) for k, v in sel.items()}, "contact sheets", len(list(OUT.glob("contact_sheet_*.jpg"))))
