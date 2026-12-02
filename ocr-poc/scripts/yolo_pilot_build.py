"""YOLO annotation PILOT (schema v1.0): builds the 20-image pre-annotation package and the automatic quality evidence. LOCAL ONLY, no image is displayed, decoded or uploaded.

Inputs (all local, read-only): the frozen split (dev list), the frozen annotation CSV (hash-checked), the staged copies of the 82 development images (hash-checked), DATA.xlsx (bank per cheque
number, dev filenames only), and three existing PaddleOCR outputs of the 82 development images (F_S0, F_S1, F_S3: production configuration, English reference, PP-OCRv6 pipeline).
Nothing here reads a sealed image or a sealed-image annotation row (non-development rows are dropped on load). No cheque TEXT is written to any output: outputs hold boxes, counts and indices.
Signature is excluded entirely: the file's `sign` boxes are dropped immediately and never exported. Run with:  python -I yolo_pilot_build.py
"""
import collections
import csv
import hashlib
import json
import re
import statistics as st
from pathlib import Path

ROOT = Path(r"C:\Users\aksha\OneDrive\Desktop\MassMutual-Cheque-System\ocr-poc")
RES = ROOT / "results"
OUT = RES / "yolo_annotation_pilot"
ANN = Path(r"C:\Users\aksha\datasets\idrbt\cheque_annotations.csv")
STAGE = Path(r"C:\Users\aksha\datasets\idrbt-dualocr-input")
RAW = Path(r"C:\Users\aksha\datasets\idrbt-dualocr")
XLSX = Path(r"C:\Users\aksha\Downloads\Indian-Cheque-Datasets\DATA.xlsx")
SEED, PER_BANK = "YOLO-PILOT-1", {"AXIS BANK": 8, "CANARA BANK": 4, "ICICI BANK": 4, "SYNDICATE BANK": 4}
sha = lambda p: hashlib.sha256(Path(p).read_bytes()).hexdigest()

CATS = ["bank_name", "cheque_number", "date", "payee", "amount_figures", "amount_words", "ifsc", "account_number", "printed_label", "micr_band", "stamp_or_watermark"]
FIELD = CATS[:8]
EXISTING = {"date": "date", "name": "payee", "amount": "amount_figures", "ifsc": "ifsc", "acno": "account_number"}  # CSV column prefix -> schema class ('sign' is deliberately absent)
DEFAULT_WRITING = dict(bank_name="PRINTED", cheque_number="PRINTED", ifsc="PRINTED", account_number="PRINTED", date="HANDWRITTEN", payee="HANDWRITTEN", amount_figures="HANDWRITTEN", amount_words="HANDWRITTEN")
NUM_WORDS = set("one two three four five six seven eight nine ten eleven twelve thirteen fourteen fifteen sixteen seventeen eighteen nineteen twenty thirty forty fifty sixty seventy eighty ninety hundred thousand lakh lakhs crore".split())
BANK_KW = {"AXIS BANK": "axis", "CANARA BANK": "canara", "ICICI BANK": "icici", "SYNDICATE BANK": "syndicate"}


def letters(t): return re.sub(r"[^a-z]", "", t.lower())
def bbox_of(poly): return [min(p[0] for p in poly), min(p[1] for p in poly), max(p[0] for p in poly), max(p[1] for p in poly)]
def area(b): return max(0.0, b[2] - b[0]) * max(0.0, b[3] - b[1])
def inter(a, b): return area([max(a[0], b[0]), max(a[1], b[1]), min(a[2], b[2]), min(a[3], b[3])])
def iou(a, b): i = inter(a, b); u = area(a) + area(b) - i; return i / u if u else 0.0
def union(bs): return [min(b[0] for b in bs), min(b[1] for b in bs), max(b[2] for b in bs), max(b[3] for b in bs)]
def cy(b): return (b[1] + b[3]) / 2
def cx(b): return (b[0] + b[2]) / 2
def r1(b): return [round(v, 1) for v in b]


def main():
    OUT.mkdir(parents=True, exist_ok=True)
    man = json.loads((RES / "dual_ocr_v2" / "MANIFEST.json").read_text(encoding="utf-8"))["data"]
    split_p, dsm_p = RES / "idrbt" / "proposed_split.json", RES / "idrbt" / "dataset_manifest.json"
    assert sha(split_p) == man["split_file"]["sha256"] and sha(dsm_p) == man["dataset_manifest"]["sha256"] and sha(ANN) == man["annotation_csv"]["sha256"], "frozen input changed"
    dev = json.loads(split_p.read_text(encoding="utf-8"))["dev"]; devset = set(dev)
    assert len(dev) == 82
    dsm = json.loads(dsm_p.read_text(encoding="utf-8"))
    dev40 = {r["image_filename"] for r in csv.DictReader(open(r"C:\Users\aksha\datasets\idrbt-groundtruth-dev40\dev40_ground_truth.csv", encoding="utf-8-sig", newline=""))}
    import openpyxl
    bank_by_no = {}
    for r in list(openpyxl.load_workbook(XLSX, read_only=True, data_only=True)["cheque data"].iter_rows(values_only=True))[1:]:
        if r[0] is not None: bank_by_no[str(r[0]).strip().zfill(6)] = str(r[7]).strip()
    num = lambda n: re.search(r"(\d{6})", n).group(1)
    bank = {n: bank_by_no.get(num(n), "?") for n in dev}  # only the 82 development filenames are ever looked up

    # ---- 1. deterministic stratified selection of exactly 20 of the 82
    sel = []
    for b, k in PER_BANK.items():
        pool = sorted((n for n in dev if bank[n] == b), key=lambda n: hashlib.sha256(f"{SEED}|{n}".encode()).hexdigest())
        sel += pool[:k]
    sel.sort()
    assert len(sel) == 20 and set(sel) <= devset
    for n in sel:  # the staged copy equals the frozen manifest (bytes hashed locally, never displayed)
        assert sha(STAGE / "300" / n) == dsm[n]["sha256"], n
    (OUT / "selection.json").write_text(json.dumps(dict(
        pilot="YOLO annotation pilot, schema v1.0", rule="exactly 20 of the 82 approved development images; seed and bank quotas fixed before selection; no sealed image touched",
        seed=SEED, per_bank_quota=PER_BANK, available_per_bank=dict(collections.Counter(bank.values())),
        images=[dict(file=n, bank=bank[n], in_dev40_labelled=n in dev40, width=dsm[n]["width"], height=dsm[n]["height"], sha256=dsm[n]["sha256"], path=str(STAGE / "300" / n)) for n in sel],
        note="Images stay in the read-only staging folder (outside OneDrive). They are not copied into this package."), indent=1), encoding="utf-8")

    # ---- 2. existing human boxes for the 20 (sealed rows and the signature boxes are dropped on load)
    boxes = collections.defaultdict(dict)
    size = {}
    for r in csv.DictReader(open(ANN, encoding="utf-8-sig", newline="")):
        n = r["filename"]
        if n not in sel: continue
        size[n] = (float(r["image_width"]), float(r["image_height"]))
        for pre, cls in EXISTING.items():
            b = [float(r[f"{pre}_{s}"]) for s in ("xmin", "ymin", "xmax", "ymax")]
            if b[2] > b[0] and b[3] > b[1]: boxes[n][cls] = b
    # ---- 3. OCR evidence (existing outputs for dev images; text used in memory only)
    ocr = {}
    for tag in ("F_S0", "F_S1", "F_S3"):
        for line in open(RAW / f"{tag}.jsonl", encoding="utf-8"):
            rec = json.loads(line)
            if rec["filename"] in sel and not rec.get("error"):
                ocr.setdefault(rec["filename"], {})[tag] = [dict(i=i, bbox=bbox_of(l["poly"]), conf=l["conf"], t=l["text"]) for i, l in enumerate(rec["lines"])]
    srcs = ("F_S0", "F_S1", "F_S3")

    # ---- 4. proposals for the three missing classes (TEXT EXTENT ONLY: humans must expand to the complete usable region)
    prop = collections.defaultdict(dict)
    prop_cmp = collections.defaultdict(list)
    low_iou = []
    cheque_no_where = {}
    for n in sel:
        W, H = size[n]
        for s in srcs:
            L = ocr[n].get(s, [])
            kw = BANK_KW[bank[n]]
            bl = [l for l in L if kw in letters(l["t"]) and cy(l["bbox"]) < 0.35 * H]
            if bl: prop[n].setdefault("bank_name", {})[s] = dict(bbox=union([max(bl, key=lambda l: l["conf"])["bbox"]]), line_indices=[max(bl, key=lambda l: l["conf"])["i"]])
            no = num(n)
            cl = [l for l in L if no in re.sub(r"\D", "", l["t"]) or no in l["t"].replace(" ", "")]
            top = [l for l in cl if cy(l["bbox"]) < 0.8 * H]
            if top: prop[n].setdefault("cheque_number", {})[s] = dict(bbox=top[0]["bbox"], line_indices=[top[0]["i"]])
            cheque_no_where.setdefault(n, {})[s] = ("top" if top else ("micr_band_only" if cl else "not_found"))
            ex = boxes[n]
            aw = [l for l in L if sum(w in NUM_WORDS for w in re.findall(r"[a-z]+", l["t"].lower())) >= 1 and not re.search(r"\d", l["t"]) and ex["payee"][3] <= cy(l["bbox"]) <= ex["account_number"][1] + 0.04 * H and cx(l["bbox"]) < ex["amount_figures"][0]]
            if aw: prop[n].setdefault("amount_words", {})[s] = dict(bbox=union([l["bbox"] for l in aw]), line_indices=[l["i"] for l in aw])
    for n in sel:
        for cls, d in prop[n].items():
            ss = list(d)
            for a, b in zip(ss, ss[1:]):
                v = iou(d[a]["bbox"], d[b]["bbox"]); prop_cmp[cls].append(v)
                if v < 0.5: low_iou.append(dict(image=n, cls=cls, sources=[a, b], iou=round(v, 2)))

    # ---- 5. COCO package with provenance; nothing is verified by a person yet
    coco = dict(
        info=dict(schema_version="1.0", pilot=True, status="PRE_ANNOTATION_PENDING_HUMAN_REVIEW", note="Boxes for 5 classes come from the existing human annotation file; boxes for 3 classes are MACHINE PROPOSALS from existing OCR output (text extent only) and are UNVERIFIED. No image was viewed to produce this file. Signature is excluded."),
        categories=[dict(id=i, name=c, supercategory="field" if i < 8 else "distractor") for i, c in enumerate(CATS)], images=[], annotations=[], field_states={})
    aid = 0
    for iid, n in enumerate(sel, 1):
        W, H = size[n]
        coco["images"].append(dict(id=iid, file_name=n, width=int(W), height=int(H), sha256=dsm[n]["sha256"], path=str(STAGE / "300" / n),
                                   attributes=dict(bank=bank[n], capture="PENDING_HUMAN", orientation_deg="PENDING_HUMAN", image_quality="PENDING_HUMAN", layout_family="PENDING_HUMAN", language="PENDING_HUMAN",
                                                   material_source="EXISTING_DEV_DATASET_PILOT_ONLY", in_dev40_labelled=n in dev40)))
        fs = {}
        for ci, cls in enumerate(FIELD):
            b, how = None, None
            if cls in boxes[n]: b, how = boxes[n][cls], "EXISTING_HUMAN_BOX"
            elif cls in prop[n]:
                ps = prop[n][cls]; best = ps.get("F_S0") or next(iter(ps.values())); b, how = best["bbox"], "MACHINE_PROPOSAL_TEXT_EXTENT_UNVERIFIED"
            if b:
                aid += 1
                coco["annotations"].append(dict(id=aid, image_id=iid, category_id=ci, bbox=[round(b[0], 1), round(b[1], 1), round(b[2] - b[0], 1), round(b[3] - b[1], 1)], area=round(area(b), 1), iscrowd=0,
                                                provenance=dict(source=how, human_verified=False, sources_agreeing=len(prop[n].get(cls, {})) if how != "EXISTING_HUMAN_BOX" else None),
                                                attributes=dict(writing_type=DEFAULT_WRITING[cls], writing_type_status="UNVERIFIED_DEFAULT", fill_state="PENDING_HUMAN", truncation="PENDING_HUMAN", legibility="PENDING_HUMAN",
                                                                label_in_box="PENDING_HUMAN", lines="PENDING_HUMAN")))
                fs[cls] = dict(state="PRESENT", basis=how)
            else:  # never FIELD_ABSENT_CONFIRMED here: that needs two annotators + adjudication + recorded evidence
                fs[cls] = dict(state="UNCERTAIN", basis="NO_BOX_AND_NO_OCR_EVIDENCE_FOUND", evidence_of_absence=False, note="No automatic evidence of this field. This is NOT evidence of absence.")
        coco["field_states"][n] = fs
    (OUT / "annotations_v1.0_pilot.coco.json").write_text(json.dumps(coco, indent=1), encoding="utf-8")

    # ---- 6. automatic quality evidence for the 5 existing classes
    qc = dict(per_class=collections.defaultdict(lambda: collections.defaultdict(int)), flags=[], overlaps=[], outliers=[], label_evidence={}, extents={})
    label_hits = collections.defaultdict(lambda: collections.Counter())
    margins = collections.defaultdict(list)
    sizes_by_class = collections.defaultdict(list)
    for n in sel:
        W, H = size[n]
        cl = list(boxes[n])
        for a in cl:
            for b in cl:
                if a < b:
                    i = inter(boxes[n][a], boxes[n][b])
                    if i > 0: qc["overlaps"].append(dict(image=n, a=a, b=b, intersection_px=round(i), frac_of_smaller=round(i / min(area(boxes[n][a]), area(boxes[n][b])), 3)))
        for cls, b in boxes[n].items():
            assert 0 <= b[0] < b[2] <= W + 1 and 0 <= b[1] < b[3] <= H + 1
            sizes_by_class[cls].append(((b[2] - b[0]) / W, (b[3] - b[1]) / H, n))
            seen_inside = set()
            for s in srcs:
                ins = [l for l in ocr[n].get(s, []) if area(l["bbox"]) and inter(l["bbox"], b) / area(l["bbox"]) >= 0.9]
                part = [(l, inter(l["bbox"], b) / area(l["bbox"])) for l in ocr[n].get(s, []) if area(l["bbox"]) and 0.1 < inter(l["bbox"], b) / area(l["bbox"]) < 0.9]
                qc["per_class"][cls][f"{s}_lines_inside"] += len(ins)
                qc["per_class"][cls][f"{s}_lines_straddling"] += len(part)
                if part:
                    for l, f in part:
                        edges = [e for e, v in (("left", l["bbox"][0] < b[0]), ("right", l["bbox"][2] > b[2]), ("top", l["bbox"][1] < b[1]), ("bottom", l["bbox"][3] > b[3])) if v]
                        qc["flags"].append(dict(image=n, cls=cls, source=s, kind="OCR_LINE_STRADDLES_BOX_EDGE", edges=edges, fraction_inside=round(f, 2), line_index=l["i"], line_bbox=r1(l["bbox"])))
                if s == "F_S0":
                    for l in ins:
                        t = l["t"]
                        if re.match(r"\s*pay\b", t, re.I): label_hits[cls]["pay_label_line_inside"] += 1
                        if re.search(r"(or\s*bearer|or\s*order|bearer)\s*[.:]*$", t, re.I): label_hits[cls]["bearer_label_line_inside"] += 1
                        if re.search(r"ifsc", t, re.I): label_hits[cls]["line_with_ifsc_word_inside"] += 1
                        if re.search(r"a\s*/\s*c|acc?o?u?n?t", t, re.I): label_hits[cls]["line_with_account_word_inside"] += 1
                if ins: seen_inside.add(s)
            if not seen_inside: qc["flags"].append(dict(image=n, cls=cls, source="all", kind="NO_OCR_TEXT_INSIDE_BOX_POSSIBLY_EMPTY_FIELD_TO_CONFIRM"))
            ins0 = [l["bbox"] for l in ocr[n].get("F_S0", []) if area(l["bbox"]) and inter(l["bbox"], b) / area(l["bbox"]) >= 0.9]
            if ins0:
                u = union(ins0); h = b[3] - b[1]; w = b[2] - b[0]
                margins[cls].append(dict(left=(u[0] - b[0]) / w, right=(b[2] - u[2]) / w, top=(u[1] - b[1]) / h, bottom=(b[3] - u[3]) / h))
    for cls, v in sizes_by_class.items():
        ws, hs = [x[0] for x in v], [x[1] for x in v]
        for k, arr in (("width", ws), ("height", hs)):
            m, sd = st.mean(arr), st.pstdev(arr) or 1e-9
            for x in v:
                z = ((x[0] if k == "width" else x[1]) - m) / sd
                if abs(z) > 2.5: qc["outliers"].append(dict(image=x[2], cls=cls, dim=k, z=round(z, 2)))
    qc["extents"] = {c: {k: dict(median=round(st.median(m[k] for m in ms), 3), min=round(min(m[k] for m in ms), 3), n=len(ms)) for k in ("left", "right", "top", "bottom")} for c, ms in margins.items()}
    qc["label_evidence"] = {c: dict(v) for c, v in label_hits.items()}
    qc["per_class"] = {c: dict(v) for c, v in qc["per_class"].items()}

    # ---- 7. proposal agreement + counts + cheque-number location evidence
    counts = {c: dict(images_with_box=sum(1 for a in coco["annotations"] if a["category_id"] == i), existing_human=sum(1 for a in coco["annotations"] if a["category_id"] == i and a["provenance"]["source"] == "EXISTING_HUMAN_BOX"),
                      machine_proposal=sum(1 for a in coco["annotations"] if a["category_id"] == i and a["provenance"]["source"].startswith("MACHINE")),
                      uncertain=sum(1 for n in sel if coco["field_states"][n][c]["state"] == "UNCERTAIN"), absent_confirmed=0) for i, c in enumerate(FIELD)}
    agree = {c: dict(pairs=len(v), mean_iou=round(st.mean(v), 3) if v else None, below_0_5=sum(1 for x in v if x < 0.5)) for c, v in prop_cmp.items()}
    srcs_per_class = {c: collections.Counter(len(prop[n].get(c, {})) for n in sel) for c in ("bank_name", "cheque_number", "amount_words")}
    cn = collections.Counter(tuple(sorted(set(cheque_no_where[n].values()))) for n in sel)
    by_bank = collections.Counter(bank[n] for n in sel)
    out = dict(selected=len(sel), by_bank=dict(by_bank), in_dev40=sum(n in dev40 for n in sel), counts=counts, proposal_agreement_between_ocr_sources=agree,
               proposal_sources_found={c: {str(k): v for k, v in cc.items()} for c, cc in srcs_per_class.items()}, cheque_number_location_evidence={" / ".join(k): v for k, v in cn.items()},
               overlaps_between_field_boxes=qc["overlaps"], straddle_flags=[f for f in qc["flags"] if f["kind"] == "OCR_LINE_STRADDLES_BOX_EDGE"], possibly_empty_flags=[f for f in qc["flags"] if f["kind"].startswith("NO_OCR")],
               size_outliers=qc["outliers"], low_agreement_proposals=low_iou, proposals_with_fewer_than_3_sources={c: [n for n in sel if 0 < len(prop[n].get(c, {})) < 3] for c in ("bank_name", "cheque_number", "amount_words")}, no_proposal={c: [n for n in sel if c not in prop[n]] for c in ("bank_name", "cheque_number", "amount_words")}, largest_overlaps=sorted(qc["overlaps"], key=lambda o: -o["frac_of_smaller"])[:5], per_class_ocr_evidence=qc["per_class"], text_extent_margins_vs_box=qc["extents"], label_words_inside_boxes=qc["label_evidence"])
    (OUT / "qc_results.json").write_text(json.dumps(out, indent=1), encoding="utf-8")
    # ---- 8. adjudication log (everything that needs a person; nothing is decided here)
    rows = []
    for f in out["straddle_flags"]: rows.append([f["image"], f["cls"], f"{f['kind']} {f['source']} edges={'+'.join(f['edges'])} fraction_inside={f['fraction_inside']} line={f['line_index']}", "PENDING_HUMAN", "", "", ""])
    for f in out["possibly_empty_flags"]: rows.append([f["image"], f["cls"], f["kind"], "PENDING_HUMAN", "", "", ""])
    for n in sel:
        for c in FIELD:
            s = coco["field_states"][n][c]
            if s["state"] == "UNCERTAIN": rows.append([n, c, "FIELD_STATE_UNCERTAIN no box and no OCR evidence: a person must look (present / absent / unclear)", "PENDING_HUMAN", "", "", ""])
        for a in [a for a in coco["annotations"] if a["image_id"] == sel.index(n) + 1 and a["provenance"]["source"].startswith("MACHINE")]:
            rows.append([n, FIELD[a["category_id"]], f"MACHINE_PROPOSAL text extent only (sources agreeing={a['provenance']['sources_agreeing']}): verify and expand to the complete usable region", "PENDING_HUMAN", "", "", ""])
    with open(OUT / "adjudication_log.csv", "w", newline="", encoding="utf-8") as f:
        w = csv.writer(f); w.writerow(["image", "class", "issue_or_evidence", "status", "annotator_1_decision", "annotator_2_decision", "adjudicated_outcome_and_evidence"]); w.writerows(rows)
    print(json.dumps(dict(selected=len(sel), by_bank=dict(by_bank), counts=counts, agree=agree, straddle=len(out["straddle_flags"]), possibly_empty=len(out["possibly_empty_flags"]), overlaps=len(qc["overlaps"]),
                          outliers=len(qc["outliers"]), cheque_no=out["cheque_number_location_evidence"], sources_found=out["proposal_sources_found"], adjudication_rows=len(rows)), indent=1))


if __name__ == "__main__":
    main()
