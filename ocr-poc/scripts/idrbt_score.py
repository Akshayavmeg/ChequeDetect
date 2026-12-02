"""Score field LOCALISATION (not text accuracy) for hybrid vs standard on the 112 IDRBT images. Thresholds fixed before any result was seen:
  hit      : >=1 detected polygon with >=50% of ITS OWN area inside the GT box
  coverage : area(union of hit polygons  ∩ GT box) / area(GT box)
  IoU      : IoU(GT box, axis-aligned bounding rectangle of the hit polygons), success at >=0.3 and >=0.5
Only a text detector's polygons are used; recognised text was never stored."""
import csv, json, math, re, zipfile, collections, statistics as st
import xml.etree.ElementTree as ET
import numpy as np, cv2
from pathlib import Path
D, OUT = Path("/data"), Path("/out")
F = ["date", "amount", "ifsc", "acno", "sign", "name"]
ann = {r["filename"]: r for r in csv.DictReader(open(D / "cheque_annotations.csv", encoding="utf-8-sig"))}
# bank per image (category only)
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
bank = {f: bank_by_no[re.match(r"Cheque (\d+)", f, re.I).group(1).lstrip("0")] for f in ann}

def wilson(k, n, z=1.96):
    if n == 0: return (None, None)
    p = k / n; d = 1 + z * z / n; c = p + z * z / (2 * n); m = z * math.sqrt(p * (1 - p) / n + z * z / (4 * n * n))
    return (round((c - m) / d, 3), round((c + m) / d, 3))

def score_image(fn, dets):
    r = ann[fn]; W, H = int(r["image_width"]), int(r["image_height"]); res = {}
    masks = []
    for poly, _, _ in dets:
        m = np.zeros((H, W), np.uint8); cv2.fillPoly(m, [np.round(np.array(poly)).astype(np.int32)], 1); masks.append(m)
    hit_ids = collections.defaultdict(set)
    for f in F:
        x0, y0, x1, y1 = (int(round(float(r[f"{f}_{k}"]))) for k in ("xmin", "ymin", "xmax", "ymax"))
        box = np.zeros((H, W), np.uint8); box[y0:y1, x0:x1] = 1
        hits = [i for i, m in enumerate(masks) if m.sum() > 0 and (m & box).sum() / m.sum() >= 0.5]
        for i in hits: hit_ids[i].add(f)
        if hits:
            union = np.zeros((H, W), np.uint8)
            for i in hits: union |= masks[i]
            cov = float((union & box).sum() / box.sum())
            pts = np.concatenate([np.array(dets[i][0]) for i in hits]); ux0, uy0 = pts.min(0); ux1, uy1 = pts.max(0)
            iw, ih = min(x1, ux1) - max(x0, ux0), min(y1, uy1) - max(y0, uy0)
            inter = max(0, iw) * max(0, ih); iou = inter / ((x1 - x0) * (y1 - y0) + (ux1 - ux0) * (uy1 - uy0) - inter)
        else: cov, iou = 0.0, 0.0
        res[f] = dict(hit=bool(hits), n_hits=len(hits), coverage=cov, iou=float(iou))
    shared = sum(1 for s in hit_ids.values() if len(s) > 1)
    inside_any = len(hit_ids)
    return res, dict(dets=len(dets), outside_all_boxes=len(dets) - inside_any, shared_across_fields=shared)

def load(impl):
    raw = [json.loads(l) for l in open(OUT / f"raw_{impl}.jsonl")]; meta = json.load(open(OUT / f"meta_{impl}.json"))
    per, extra, lat, errs = {}, {}, [], []
    for e in raw:
        lat.append(e["time_s"])
        if e["error"]: errs.append(e["filename"])
        per[e["filename"]], extra[e["filename"]] = score_image(e["filename"], e["dets"])
    return dict(per=per, extra=extra, lat=lat, errs=errs, meta=meta)

R = {i: load(i) for i in ("hybrid", "standard")}
def agg(per, files, f):
    v = [per[x][f] for x in files]; n = len(v); k = sum(a["hit"] for a in v)
    out = dict(n=n, hit=k, hit_rate=round(k / n, 3), hit_ci=wilson(k, n), cov_mean=round(st.mean(a["coverage"] for a in v), 3), cov_median=round(st.median(a["coverage"] for a in v), 3),
               iou_mean=round(st.mean(a["iou"] for a in v), 3), iou_median=round(st.median(a["iou"] for a in v), 3))
    for t in (0.3, 0.5):
        kk = sum(a["iou"] >= t for a in v); out[f"iou>={t}"] = kk; out[f"iou>={t}_rate"] = round(kk / n, 3); out[f"iou>={t}_ci"] = wilson(kk, n)
    return out
all_files = sorted(ann)
groups = {"all": all_files, **{f"split={s}": [x for x in all_files if ann[x]["split"] == s] for s in ("train", "validation", "test")},
          **{f"bank={b}": [x for x in all_files if bank[x] == b] for b in sorted(set(bank.values()))}}
rep = {"thresholds": dict(hit_inside_area=0.5, iou=[0.3, 0.5]), "n_images": len(all_files), "pipelines": {}}
for impl, d in R.items():
    P = {g: {f: agg(d["per"], fs, f) for f in F} for g, fs in groups.items()}
    allt = lambda fs, fields, key: sum(all(d["per"][x][f][key] if key == "hit" else d["per"][x][f]["iou"] >= 0.5 for f in fields) for x in fs)
    textf = ["date", "amount", "ifsc", "acno", "name"]
    cheque = {"all_5_text_fields_hit": allt(all_files, textf, "hit"), "all_6_fields_hit": allt(all_files, F, "hit"),
              "all_5_text_fields_iou>=0.5": allt(all_files, textf, "iou"), "all_6_fields_iou>=0.5": allt(all_files, F, "iou"), "of": len(all_files)}
    for k in list(cheque):
        if k != "of": cheque[k + "_ci"] = wilson(cheque[k], len(all_files))
    lat = sorted(d["lat"])
    rep["pipelines"][impl] = dict(by_group=P, complete_cheque=cheque, errors=d["errs"],
        latency_s=dict(mean=round(st.mean(lat), 2), median=round(st.median(lat), 2), p95=round(lat[int(round(.95 * (len(lat) - 1)))], 2), max=round(lat[-1], 2)),
        detections_per_image=dict(mean=round(st.mean(e["dets"] for e in d["extra"].values()), 1), outside_all_boxes_mean=round(st.mean(e["outside_all_boxes"] for e in d["extra"].values()), 1),
                                  images_with_zero_detections=sum(e["dets"] == 0 for e in d["extra"].values()), detections_serving_2plus_fields_total=sum(e["shared_across_fields"] for e in d["extra"].values())),
        meta=d["meta"])
# paired comparison per field
pair = {}
for f in F:
    h, s = R["hybrid"]["per"], R["standard"]["per"]
    pair[f] = dict(both_hit=sum(h[x][f]["hit"] and s[x][f]["hit"] for x in all_files), only_hybrid=sum(h[x][f]["hit"] and not s[x][f]["hit"] for x in all_files),
                   only_standard=sum(s[x][f]["hit"] and not h[x][f]["hit"] for x in all_files), neither=sum(not h[x][f]["hit"] and not s[x][f]["hit"] for x in all_files),
                   cov_mean_diff_hybrid_minus_standard=round(st.mean(h[x][f]["coverage"] - s[x][f]["coverage"] for x in all_files), 4),
                   iou_mean_diff_hybrid_minus_standard=round(st.mean(h[x][f]["iou"] - s[x][f]["iou"] for x in all_files), 4))
rep["paired_hybrid_vs_standard"] = pair
(OUT / "localisation_report.json").write_text(json.dumps(rep, indent=1))
(OUT / "per_image_scores.json").write_text(json.dumps({i: R[i]["per"] for i in R}))
# markdown
L = ["# IDRBT field LOCALISATION results (112 original images)", "", "Localisation only. No text accuracy, no fraud result, no accuracy claim. Thresholds fixed before the run: hit = detection with >=50% of its area in the GT box; IoU >=0.3 / >=0.5.", ""]
for impl in R:
    p = rep["pipelines"][impl]; a = p["by_group"]["all"]
    L += [f"## {impl}", "", "| Field | Hit rate (95% CI) | Mean coverage | Median coverage | Mean IoU | IoU>=0.3 | IoU>=0.5 |", "|---|---|---|---|---|---|---|"]
    for f in F:
        x = a[f]; L.append(f"| {f} | {x['hit']}/{x['n']} = {x['hit_rate']:.1%} ({x['hit_ci'][0]:.0%}-{x['hit_ci'][1]:.0%}) | {x['cov_mean']:.2f} | {x['cov_median']:.2f} | {x['iou_mean']:.2f} | {x['iou>=0.3']}/{x['n']} ({x['iou>=0.3_rate']:.0%}) | {x['iou>=0.5']}/{x['n']} ({x['iou>=0.5_rate']:.0%}) |")
    c = p["complete_cheque"]
    L += ["", f"Cheques with all 5 text fields hit: {c['all_5_text_fields_hit']}/{c['of']}; all 6 fields hit: {c['all_6_fields_hit']}/{c['of']}; all 5 text fields IoU>=0.5: {c['all_5_text_fields_iou>=0.5']}/{c['of']}; all 6 IoU>=0.5: {c['all_6_fields_iou>=0.5']}/{c['of']}.",
          f"Latency/image s: mean {p['latency_s']['mean']}, median {p['latency_s']['median']}, p95 {p['latency_s']['p95']}, max {p['latency_s']['max']}. Peak RSS {p['meta']['peak_rss_mb']} MB, CPU cores used {p['meta']['cpu_cores_used']}. Errors: {len(p['errors'])}.",
          f"Detections/image mean {p['detections_per_image']['mean']} (outside all GT boxes: {p['detections_per_image']['outside_all_boxes_mean']}); images with 0 detections: {p['detections_per_image']['images_with_zero_detections']}.", ""]
(OUT / "REPORT.md").write_text("\n".join(L)); print("\n".join(L))
print("\nPAIRED", json.dumps(pair, indent=1))
