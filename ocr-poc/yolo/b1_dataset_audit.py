"""B1 development-dataset audit. METADATA ONLY: reads the frozen split (file names), the dataset manifest (sizes/hashes), the existing annotation CSV (dev rows only; sealed rows and the
`sign` columns are dropped at load) and the pilot COCO file. It opens NO image and writes NO cheque text. Run:  python -I b1_dataset_audit.py
Machine proposals are reported separately and are never counted as ground truth."""
import collections, csv, hashlib, json, re, statistics as st
from itertools import combinations
from pathlib import Path

RES = Path(__file__).resolve().parents[1] / "results"
ANN = Path(r"C:\Users\aksha\datasets\idrbt\cheque_annotations.csv")
XLSX = Path(r"C:\Users\aksha\Downloads\Indian-Cheque-Datasets\DATA.xlsx")
HUMAN = {"date": "date", "name": "payee", "amount": "amount_figures", "ifsc": "ifsc", "acno": "account_number"}  # CSV prefix -> class; 'sign' deliberately absent
ALL8 = ["bank_name", "cheque_number", "date", "payee", "amount_figures", "amount_words", "ifsc", "account_number"]


def area(b): return max(0.0, b[2] - b[0]) * max(0.0, b[3] - b[1])
def inter(a, b): return area([max(a[0], b[0]), max(a[1], b[1]), min(a[2], b[2]), min(a[3], b[3])])
def serial(n): return int(re.search(r"(\d{6})", n).group(1))


def groups(names, bank):
    """leakage-safe groups: files of the same bank whose serial numbers form a run (gap <= 3) are one group (same batch / same scanning session)."""
    out, cur, gid = {}, None, 0
    for n in sorted(names, key=serial):
        if cur is None or bank[n] != bank[cur] or serial(n) - serial(cur) > 3: gid += 1
        out[n], cur = f"G{gid:02d}", n
    return out


def audit(dev, dsm, rows, bank, pilot):
    res = {"dev_images": len(dev)}
    sizes = collections.Counter(f"{dsm[n]['width']}x{dsm[n]['height']}" for n in dev)
    res["image_sizes"] = dict(sizes); res["dpi_values"] = sorted({tuple(dsm[n]["dpi"]) for n in dev}); res["modes"] = sorted({dsm[n]["mode"] for n in dev})
    res["duplicate_image_hashes"] = len(dev) - len({dsm[n]["sha256"] for n in dev})
    res["bank_distribution"] = dict(collections.Counter(bank[n] for n in dev))
    res["bank_by_size"] = {k: dict(collections.Counter(bank[n] for n in dev if f"{dsm[n]['width']}x{dsm[n]['height']}" == k)) for k in sizes}
    res["rows_matched_to_dev"] = len(rows); res["dev_without_annotation_row"] = sorted(set(dev) - set(rows))
    csv_size_mismatch = [n for n, r in rows.items() if (r["w"], r["h"]) != (dsm[n]["width"], dsm[n]["height"])]
    res["csv_vs_manifest_size_mismatch"] = csv_size_mismatch
    per = {c: dict(existing_human_boxes=0, invalid=[], area_frac=[], aspect=[], touching_border=0) for c in ALL8}
    overlaps = collections.defaultdict(list)
    for n, r in rows.items():
        W, H = r["w"], r["h"]
        for c, b in r["boxes"].items():
            p = per[c]; p["existing_human_boxes"] += 1
            if not (b[2] > b[0] and b[3] > b[1]) or b[0] < 0 or b[1] < 0 or b[2] > W or b[3] > H: p["invalid"].append(n); continue
            p["area_frac"].append(area(b) / (W * H)); p["aspect"].append((b[2] - b[0]) / (b[3] - b[1]))
            if b[0] <= 1 or b[1] <= 1 or b[2] >= W - 1 or b[3] >= H - 1: p["touching_border"] += 1
        for a, b in combinations(sorted(r["boxes"]), 2):
            i = inter(r["boxes"][a], r["boxes"][b])
            if i > 0: overlaps[f"{a}|{b}"].append(round(i / min(area(r["boxes"][a]), area(r["boxes"][b])), 3))
    classes = {}
    for c in ALL8:
        p = per[c]; af, asp = p.pop("area_frac"), p.pop("aspect")
        p["images_with_human_box"] = p["existing_human_boxes"]; p["invalid_count"] = len(p.pop("invalid"))
        p["area_fraction_median"] = round(st.median(af), 4) if af else None; p["area_fraction_min_max"] = [round(min(af), 4), round(max(af), 4)] if af else None
        p["aspect_median"] = round(st.median(asp), 2) if asp else None
        p["status"] = "EXISTING_HUMAN_BOXES_(original dataset annotation; not yet re-verified against schema v1.0)" if p["existing_human_boxes"] else ("MACHINE_PROPOSAL_ONLY_NOT_GROUND_TRUTH" if c in pilot["proposal_classes"] else "NO_BOXES")
        p["machine_proposals_in_pilot_images_NOT_GROUND_TRUTH"] = pilot["proposals"].get(c, 0)
        classes[c] = p
    res["classes"] = classes
    res["trainable_classes_today"] = [c for c in ALL8 if per[c]["existing_human_boxes"] >= 1]
    res["classes_not_trainable_until_human_annotation"] = [c for c in ALL8 if per[c]["existing_human_boxes"] == 0]
    res["overlapping_pairs"] = {k: dict(images=len(v), max_fraction_of_smaller_box=max(v)) for k, v in sorted(overlaps.items())}
    g = groups(dev, bank)
    res["leakage_groups"] = dict(count=len(set(g.values())), sizes=sorted(collections.Counter(g.values()).values(), reverse=True), rule="same bank + serial gap <= 3 = one group; train/val must never split a group")
    res["absent_field_examples"] = 0; res["states_available"] = ["PRESENT (implicit, existing boxes)"]; res["missing_states_not_represented"] = ["FIELD_ABSENT_CONFIRMED", "UNCERTAIN", "photo/damaged/rotated/low-quality"]
    res["layout_families"] = len(sizes) and "1 effective layout (same template per bank; 5 sizes)" 
    res["risks"] = [
        "82 images / one dominant layout: any metric measures memorisation of this template, not generalisation.",
        "No absent-field, rotated, photographed, damaged or low-quality examples: the detector cannot learn or be tested on them.",
        f"{len(set(g.values()))} leakage groups: a random image-level split leaks near-identical neighbours; use a grouped split.",
        "Axis Bank dominates (64 of 82): per-bank results for the others rest on 5-7 images.",
        "Only 5 classes have human boxes; bank_name, cheque_number, amount_words have none (41 machine proposals in the pilot are NOT ground truth).",
        "40 of the dev images were used for earlier model selection; the sealed 30 are consumed and must never be used here."]
    return res


def load():
    man = json.loads((RES / "dual_ocr_v2" / "MANIFEST.json").read_text(encoding="utf-8"))["data"]
    split = json.loads((RES / "idrbt" / "proposed_split.json").read_text(encoding="utf-8"))
    dsm = json.loads((RES / "idrbt" / "dataset_manifest.json").read_text(encoding="utf-8"))
    assert hashlib.sha256(ANN.read_bytes()).hexdigest() == man["annotation_csv"]["sha256"], "annotation file changed"
    dev = split["dev"]; devset = set(dev); assert len(dev) == 82 and not (devset & set(split["test"]))
    rows = {}
    for r in csv.DictReader(open(ANN, encoding="utf-8-sig", newline="")):
        if r["filename"] not in devset: continue  # sealed rows are dropped immediately, never inspected
        bx = {}
        for pre, cls in HUMAN.items():
            b = [float(r[f"{pre}_{s}"]) for s in ("xmin", "ymin", "xmax", "ymax")]
            bx[cls] = b
        rows[r["filename"]] = dict(w=float(r["image_width"]), h=float(r["image_height"]), boxes=bx)
    import openpyxl
    by_no = {}
    for r in list(openpyxl.load_workbook(XLSX, read_only=True, data_only=True)["cheque data"].iter_rows(values_only=True))[1:]:
        if r[0] is not None: by_no[str(r[0]).strip().zfill(6)] = str(r[7]).strip()
    bank = {n: by_no.get(f"{serial(n):06d}", "?") for n in dev}
    coco = json.loads((RES / "yolo_annotation_pilot" / "annotations_v1.0_pilot.coco.json").read_text(encoding="utf-8"))
    cats = {c["id"]: c["name"] for c in coco["categories"]}
    prop = collections.Counter(cats[a["category_id"]] for a in coco["annotations"] if a["provenance"]["source"].startswith("MACHINE_PROPOSAL"))
    pilot = dict(proposals=dict(prop), proposal_classes=set(prop), pilot_images=len(coco["images"]))
    return dev, dsm, rows, bank, pilot


def main():
    dev, dsm, rows, bank, pilot = load()
    res = audit(dev, dsm, rows, bank, pilot)
    out = RES / "yolo_dataset_audit"; out.mkdir(exist_ok=True)
    (out / "b1_audit.json").write_text(json.dumps(res, indent=1, sort_keys=True), encoding="utf-8")
    L = ["# B1 development dataset audit", "", "Metadata and existing annotation files only. No image opened, no sealed-set data read, no cheque text. Machine proposals are **not** ground truth.", "",
         f"- Development images: **{res['dev_images']}**; annotation rows matched: {res['rows_matched_to_dev']}; without a row: {len(res['dev_without_annotation_row'])}; size mismatch CSV vs manifest: {len(res['csv_vs_manifest_size_mismatch'])}",
         f"- Image sizes: {res['image_sizes']}; DPI {res['dpi_values']}; modes {res['modes']}; duplicate hashes: {res['duplicate_image_hashes']}",
         f"- Banks: {res['bank_distribution']}", f"- Leakage groups: {res['leakage_groups']['count']} (sizes {res['leakage_groups']['sizes']})", "",
         "| Class | Existing human boxes | Invalid | Area frac. median | Aspect median | Touching border | Status | Machine proposals (NOT truth) |", "|---|---|---|---|---|---|---|---|"]
    for c, p in res["classes"].items():
        L.append(f"| {c} | {p['existing_human_boxes']} | {p['invalid_count']} | {p['area_fraction_median']} | {p['aspect_median']} | {p['touching_border']} | {p['status']} | {p['machine_proposals_in_pilot_images_NOT_GROUND_TRUTH']} |")
    L += ["", f"Trainable today (>=1 human box): {res['trainable_classes_today']}", f"Not trainable until human annotation: {res['classes_not_trainable_until_human_annotation']}", "", "## Overlapping human boxes (fraction of the smaller box)"]
    L += [f"- {k}: {v['images']} images, max {v['max_fraction_of_smaller_box']}" for k, v in res["overlapping_pairs"].items()] or ["- none"]
    L += ["", "## Not represented", f"{res['missing_states_not_represented']}", "", "## Risks"] + [f"- {r}" for r in res["risks"]]
    (out / "B1_DATASET_AUDIT.md").write_text("\n".join(L) + "\n", encoding="utf-8")
    print(json.dumps({k: res[k] for k in ("dev_images", "trainable_classes_today", "classes_not_trainable_until_human_annotation")}))


if __name__ == "__main__": main()
