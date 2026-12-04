"""B2 offline annotation workflow: two independent human annotators + one adjudicator (schema v1.0 + B19-B25). NOTHING here annotates: it makes BLANK templates, validates what humans
fill in, measures agreement, builds the adjudication queue and exports only boxes that two annotators and (where needed) the adjudicator have confirmed. Machine proposals are never read,
never pre-filled and never exported as truth (the templates are blind so the annotators stay independent). No image is opened; sizes come from the manifest.  Signature is not a class.
  python -I b2_annotation_workflow.py template --images images.json --annotator A --out A.csv
  python -I b2_annotation_workflow.py compare --images images.json --a A.csv --b B.csv --queue queue.csv --report agreement.json
  python -I b2_annotation_workflow.py finalize --images images.json --a A.csv --b B.csv --adjudicator ADJ.csv --out final.coco.json
images.json = {"<file name>": {"width": W, "height": H, "layout_family": "..."}}"""
import argparse, csv, json, re, sys
from pathlib import Path

CLASSES = ["bank_name", "cheque_number", "date", "payee", "amount_figures", "amount_words", "ifsc", "account_number", "printed_label", "micr_band", "stamp_or_watermark"]
FIELDS = CLASSES[:8]
STATES = {"PRESENT", "FIELD_ABSENT_CONFIRMED", "UNCERTAIN"}
VOCAB = dict(writing_type={"PRINTED", "HANDWRITTEN", "MIXED", "NONE"}, fill_state={"CROSSED_OUT", "OVERFLOW", "PARTIAL", "COMPLETE", "EMPTY"}, truncation={"NONE", "IMAGE_EDGE", "OCCLUSION"},
             legibility={"CLEAR", "PARTIALLY_ILLEGIBLE", "ILLEGIBLE", "NOT_APPLICABLE"}, label_in_box={"YES", "NO"}, lines={"1", "2", "3"})
COLS = ["image", "class", "state", "x0", "y0", "x1", "y1", *VOCAB, "instance_id", "annotator_note"]
AGREE_IOU = 0.80  # project-owner default for "same box"; recorded in the report


def iou(a, b):
    i = max(0, min(a[2], b[2]) - max(a[0], b[0])) * max(0, min(a[3], b[3]) - max(a[1], b[1]))
    u = (a[2] - a[0]) * (a[3] - a[1]) + (b[2] - b[0]) * (b[3] - b[1]) - i
    return i / u if u else 0.0


def read(p): return list(csv.DictReader(open(p, encoding="utf-8-sig", newline="")))


def template(images, annotator):
    return [dict(zip(COLS, [n, c, "", "", "", "", "", *[""] * len(VOCAB), "", ""])) for n in sorted(images) for c in CLASSES] if annotator else []


def validate(rows, images):
    errs = []
    for i, r in enumerate(rows, 2):
        w = f"row {i} ({r.get('image')}/{r.get('class')})"
        if r["image"] not in images: errs.append(f"{w}: image not in the approved list"); continue
        if r["class"] not in CLASSES: errs.append(f"{w}: unknown class" + (" (signature is out of scope)" if "sign" in r["class"].lower() else "")); continue
        if r["state"] == "": continue  # untouched template row
        if r["state"] not in STATES: errs.append(f"{w}: state"); continue
        if r["state"] != "PRESENT":
            if any(r[k] for k in ("x0", "y0", "x1", "y1")): errs.append(f"{w}: no box allowed for {r['state']}")
            if r["class"] not in FIELDS: errs.append(f"{w}: only the 8 field classes can be absent/uncertain")
            continue
        try: x0, y0, x1, y1 = (float(r[k]) for k in ("x0", "y0", "x1", "y1"))
        except ValueError: errs.append(f"{w}: box needs four numbers"); continue
        W, H = images[r["image"]]["width"], images[r["image"]]["height"]
        if not (0 <= x0 < x1 <= W and 0 <= y0 < y1 <= H): errs.append(f"{w}: box invalid or outside the image")
        for k, ok in VOCAB.items():
            if r[k] not in ok: errs.append(f"{w}: {k}={r[k]!r}")
        if re.search(r"\d{6,}", r.get("annotator_note", "") or ""): errs.append(f"{w}: note looks like a transcription / personal data")
    return errs


def boxes(rows):
    out = {}
    for r in rows:
        if r["state"]: out.setdefault((r["image"], r["class"]), []).append(r)
    return out


def box(r): return [float(r[k]) for k in ("x0", "y0", "x1", "y1")]
def attrs(r): return {k: r[k] for k in VOCAB}


def compare(a_rows, b_rows):
    A, B, queue, ious = boxes(a_rows), boxes(b_rows), [], {}
    for key in sorted(set(A) | set(B)):
        a, b = A.get(key, []), B.get(key, [])
        if not a or not b: queue.append((*key, "MISSING_FROM_ONE_ANNOTATOR")); continue
        sa, sb = {r["state"] for r in a}, {r["state"] for r in b}
        if sa != sb or sa != {"PRESENT"}: 
            if sa != sb or sa == {"UNCERTAIN"} or sb == {"UNCERTAIN"}: queue.append((*key, "STATE_DISAGREE_OR_UNCERTAIN")); continue
            queue.append((*key, "ABSENCE_NEEDS_ADJUDICATOR_CONFIRMATION")); continue  # absence is never final without the adjudicator
        if len(a) != len(b): queue.append((*key, "BOX_COUNT_DISAGREE")); continue
        v = iou(box(a[0]), box(b[0])); ious.setdefault(key[1], []).append(v)
        if v < AGREE_IOU: queue.append((*key, f"BOX_IOU_{v:.2f}_BELOW_{AGREE_IOU}")); continue
        bad = [k for k in VOCAB if a[0][k] != b[0][k]]
        if bad: queue.append((*key, "ATTRIBUTE_DISAGREE:" + "+".join(bad)))
    rep = dict(agree_iou_threshold=AGREE_IOU, pairs_compared={c: len(v) for c, v in ious.items()}, mean_iou={c: round(sum(v) / len(v), 3) for c, v in ious.items()}, queue_size=len(queue))
    return queue, rep


def finalize(images, a_rows, b_rows, adj_rows):
    queue, _ = compare(a_rows, b_rows)
    qkeys = {(i, c) for i, c, _ in queue}
    ADJ = boxes(adj_rows); A, B = boxes(a_rows), boxes(b_rows)
    final, pending = [], []
    for key in sorted(set(A) | set(B)):
        if key in qkeys:
            if key in ADJ and all(r["state"] for r in ADJ[key]):
                st = {r["state"] for r in ADJ[key]}
                if st == {"UNCERTAIN"}: pending.append(key); continue
                if st == {"FIELD_ABSENT_CONFIRMED"}:
                    if all(r["state"] == "FIELD_ABSENT_CONFIRMED" for r in A.get(key, []) + B.get(key, [])) and images[key[0]].get("layout_family"):
                        final.append(dict(image=key[0], cls=key[1], state="FIELD_ABSENT_CONFIRMED", layout_family=images[key[0]]["layout_family"], source="TWO_ANNOTATORS_PLUS_ADJUDICATOR"))
                    else: pending.append(key)  # needs both annotators AND adjudicator AND a recorded layout family
                else: final += [dict(image=key[0], cls=key[1], state="PRESENT", bbox=box(r), attributes=attrs(r), source="ADJUDICATED") for r in ADJ[key]]
            else: pending.append(key)
        elif A[key][0]["state"] == "PRESENT":
            final.append(dict(image=key[0], cls=key[1], state="PRESENT", bbox=[(x + y) / 2 for x, y in zip(box(A[key][0]), box(B[key][0]))], attributes=attrs(A[key][0]), source="TWO_ANNOTATORS_AGREE"))
    return final, pending


def main(argv=None):
    ap = argparse.ArgumentParser(); ap.add_argument("cmd", choices=["template", "compare", "finalize"]); ap.add_argument("--images", required=True)
    for k in ("annotator", "out", "a", "b", "adjudicator", "queue", "report"): ap.add_argument("--" + k)
    g = ap.parse_args(argv); images = json.loads(Path(g.images).read_text(encoding="utf-8"))
    if g.cmd == "template":
        with open(g.out, "w", encoding="utf-8", newline="") as f:
            w = csv.DictWriter(f, COLS); w.writeheader(); w.writerows(template(images, g.annotator))
        return 0
    a, b = read(g.a), read(g.b)
    errs = [f"A: {e}" for e in validate(a, images)] + [f"B: {e}" for e in validate(b, images)]
    adj = read(g.adjudicator) if g.cmd == "finalize" and g.adjudicator else []
    errs += [f"ADJ: {e}" for e in validate(adj, images)]
    if errs: print("\n".join(errs)); return 2
    if g.cmd == "compare":
        q, rep = compare(a, b)
        with open(g.queue, "w", encoding="utf-8", newline="") as f:
            w = csv.writer(f); w.writerow(["image", "class", "issue", "adjudicator_decision"]); w.writerows([[*x, ""] for x in q])
        Path(g.report).write_text(json.dumps(rep, indent=1), encoding="utf-8"); print(rep); return 0
    fin, pend = finalize(images, a, b, adj)
    Path(g.out).write_text(json.dumps(dict(schema="v1.0+B19-B25", human_verified=True, items=fin, pending_adjudication=[list(k) for k in pend]), indent=1), encoding="utf-8")
    print(f"final {len(fin)}, pending {len(pend)}"); return 0


if __name__ == "__main__": sys.exit(main())
