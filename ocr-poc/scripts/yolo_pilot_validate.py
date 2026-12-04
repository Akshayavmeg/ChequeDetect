"""Validator for annotation schema v1.0 packages (COCO + field_states). Checks ONLY structure and rules; it reads no image and no cheque text.
Usage:  python -I yolo_pilot_validate.py <package.coco.json>        |   python -I yolo_pilot_validate.py --selftest
Rules come from docs/yolo-preparation/05-ANNOTATION-SCHEMA.md. PENDING_HUMAN values are counted as incomplete, never as valid."""
import collections
import json
import sys

FIELD = ["bank_name", "cheque_number", "date", "payee", "amount_figures", "amount_words", "ifsc", "account_number"]
DISTRACT = ["printed_label", "micr_band", "stamp_or_watermark"]
ENUM = dict(writing_type={"PRINTED", "HANDWRITTEN", "MIXED", "NONE"}, fill_state={"EMPTY", "PARTIAL", "COMPLETE", "OVERFLOW", "CROSSED_OUT"}, truncation={"NONE", "IMAGE_EDGE", "OCCLUSION"},
            legibility={"CLEAR", "PARTIALLY_ILLEGIBLE", "ILLEGIBLE", "NOT_APPLICABLE"}, label_in_box={"YES", "NO"})
PENDING = "PENDING_HUMAN"
GT_STATES = {"PRESENT", "FIELD_ABSENT_CONFIRMED", "UNCERTAIN"}
DETECTOR_ONLY = {"DETECTED", "NOT_DETECTED_NEEDS_REVIEW"}
ABSENT_EVIDENCE = ("annotator_1", "annotator_2", "adjudicator", "evidence", "layout_family")
MAX_FIELD_OVERLAP_FRAC = 0.0  # schema v1.0: boxes of different FIELD classes must not overlap


def area(b): return max(0, b[2] - b[0]) * max(0, b[3] - b[1])


def inter(a, b): return area([max(a[0], b[0]), max(a[1], b[1]), min(a[2], b[2]), min(a[3], b[3])])


def check_attributes(a: dict, img: dict) -> list[str]:
    """Rule checks for one annotation's attributes; returns problems (not the PENDING_HUMAN placeholders, which are reported separately)."""
    p, t = [], a["attributes"]
    for k, allowed in ENUM.items():
        v = t.get(k)
        if v not in (None, PENDING) and v not in allowed: p.append(f"{k}={v!r} not in {sorted(allowed)}")
    if t.get("lines") not in (None, PENDING) and t["lines"] not in (1, 2, 3): p.append("lines must be 1-3")
    fs, wt, lg = t.get("fill_state"), t.get("writing_type"), t.get("legibility")
    if fs == "EMPTY" and wt not in (None, PENDING, "NONE"): p.append("EMPTY requires writing_type=NONE")
    if wt == "NONE" and fs not in (None, PENDING, "EMPTY"): p.append("writing_type=NONE requires fill_state=EMPTY")
    if fs == "EMPTY" and lg not in (None, PENDING, "NOT_APPLICABLE"): p.append("EMPTY requires legibility=NOT_APPLICABLE")
    if lg == "NOT_APPLICABLE" and fs not in (None, PENDING, "EMPTY"): p.append("legibility=NOT_APPLICABLE requires fill_state=EMPTY")
    if t.get("truncation") == "IMAGE_EDGE":
        x, y, w, h = a["bbox"]; W, H = img["width"], img["height"]
        if not (x <= 2 or y <= 2 or x + w >= W - 2 or y + h >= H - 2): p.append("truncation=IMAGE_EDGE but the box does not touch the image border")
    return p


def validate(coco: dict) -> dict:
    prob, pending, counts = [], collections.Counter(), collections.Counter()
    cats = {c["id"]: c["name"] for c in coco["categories"]}
    if set(cats.values()) != set(FIELD + DISTRACT): prob.append(f"category set differs from schema v1.0: {sorted(set(cats.values()) ^ set(FIELD + DISTRACT))}")
    def keys(o):  # structural check only (class names and field names): free-text notes may mention the word without being signature content
        if isinstance(o, dict):
            for k, v in o.items():
                yield str(k).lower(); yield from keys(v)
        elif isinstance(o, list):
            for v in o: yield from keys(v)
    sig = lambda t: t == "sign" or t.startswith("sign_") or "signature" in t
    if any(sig(n.lower()) for n in cats.values()) or any(sig(k) for k in keys({k: v for k, v in coco.items() if k != "info"})): prob.append("signature content found: it must be excluded entirely")
    imgs = {i["id"]: i for i in coco["images"]}
    by_img = collections.defaultdict(list)
    for a in coco["annotations"]:
        im = imgs.get(a["image_id"])
        if im is None or a["category_id"] not in cats: prob.append(f"annotation {a['id']}: unknown image or category"); continue
        x, y, w, h = a["bbox"]
        if w <= 0 or h <= 0 or x < 0 or y < 0 or x + w > im["width"] + 1 or y + h > im["height"] + 1: prob.append(f"annotation {a['id']} ({im['file_name']}): box outside image or not positive")
        counts[cats[a["category_id"]]] += 1
        by_img[a["image_id"]].append(a)
        for q in check_attributes(a, im): prob.append(f"annotation {a['id']} ({im['file_name']}, {cats[a['category_id']]}): {q}")
        for k in ("fill_state", "truncation", "legibility", "label_in_box", "lines"):
            if a["attributes"].get(k) == PENDING: pending[k] += 1
        if a.get("provenance", {}).get("source", "").startswith("MACHINE") and a["provenance"].get("human_verified"): pass
    overl = []
    for iid, anns in by_img.items():
        f = [a for a in anns if cats[a["category_id"]] in FIELD]
        for i, a in enumerate(f):
            for b in f[i + 1:]:
                A = [a["bbox"][0], a["bbox"][1], a["bbox"][0] + a["bbox"][2], a["bbox"][1] + a["bbox"][3]]; B = [b["bbox"][0], b["bbox"][1], b["bbox"][0] + b["bbox"][2], b["bbox"][1] + b["bbox"][3]]
                if inter(A, B) / max(1, min(area(A), area(B))) > MAX_FIELD_OVERLAP_FRAC: overl.append((imgs[iid]["file_name"], cats[a["category_id"]], cats[b["category_id"]]))
    for fn, fsd in coco.get("field_states", {}).items():
        iid = next((i["id"] for i in coco["images"] if i["file_name"] == fn), None)
        have = {cats[a["category_id"]] for a in by_img.get(iid, [])}
        for c in FIELD:
            s = fsd.get(c)
            if s is None: prob.append(f"{fn}: no field state for {c}"); continue
            st = s["state"]
            if st in DETECTOR_ONLY: prob.append(f"{fn}/{c}: detector state {st} used as ground truth")
            elif st not in GT_STATES: prob.append(f"{fn}/{c}: unknown state {st}")
            if st == "PRESENT" and c not in have: prob.append(f"{fn}/{c}: PRESENT without a box")
            if st in ("FIELD_ABSENT_CONFIRMED", "UNCERTAIN") and c in have: prob.append(f"{fn}/{c}: {st} but a box exists")
            if st == "FIELD_ABSENT_CONFIRMED":
                miss = [k for k in ABSENT_EVIDENCE if not s.get(k)]
                if miss: prob.append(f"{fn}/{c}: FIELD_ABSENT_CONFIRMED without recorded {miss}")
            counts[f"state:{st}"] += 1
    return dict(problems=prob, pending_attribute_values=dict(pending), annotation_counts=dict(counts), field_box_overlaps_violating_v1_0=collections.Counter((a, b) for _, a, b in overl) and {f"{a}|{b}": n for (a, b), n in collections.Counter((a, b) for _, a, b in overl).items()}, overlap_cases=len(overl))


def selftest() -> None:
    img = dict(file_name="x", width=1000, height=500)
    ok = lambda **t: check_attributes(dict(bbox=[10, 10, 100, 50], attributes=t), img)
    assert ok(writing_type="PRINTED", fill_state="COMPLETE", truncation="NONE", legibility="CLEAR", label_in_box="NO", lines=1) == []
    assert ok(writing_type="NONE", fill_state="EMPTY", legibility="NOT_APPLICABLE") == []
    assert any("EMPTY requires writing_type" in p for p in ok(writing_type="HANDWRITTEN", fill_state="EMPTY"))
    assert any("requires fill_state=EMPTY" in p for p in ok(writing_type="NONE", fill_state="COMPLETE"))
    assert any("legibility=NOT_APPLICABLE" in p for p in ok(fill_state="COMPLETE", legibility="NOT_APPLICABLE"))
    assert any("not in" in p for p in ok(fill_state="HALF"))
    assert any("IMAGE_EDGE" in p for p in ok(truncation="IMAGE_EDGE"))
    assert ok(truncation="IMAGE_EDGE") != [] and check_attributes(dict(bbox=[0, 10, 100, 50], attributes=dict(truncation="IMAGE_EDGE")), img) == []
    assert any("lines" in p for p in ok(lines=5))
    base = dict(categories=[dict(id=i, name=n) for i, n in enumerate(FIELD + DISTRACT)], images=[dict(id=1, file_name="x", width=1000, height=500)], annotations=[],
                field_states=dict(x={c: dict(state="UNCERTAIN") for c in FIELD}))
    assert validate(base)["problems"] == []
    bad = json.loads(json.dumps(base)); bad["field_states"]["x"]["date"] = dict(state="FIELD_ABSENT_CONFIRMED")
    assert any("without recorded" in p for p in validate(bad)["problems"])
    bad["field_states"]["x"]["date"] = dict(state="NOT_DETECTED_NEEDS_REVIEW")
    assert any("detector state" in p for p in validate(bad)["problems"])
    bad2 = json.loads(json.dumps(base)); bad2["categories"].append(dict(id=99, name="signature"))
    assert any("signature" in p for p in validate(bad2)["problems"])
    bad3 = json.loads(json.dumps(base)); bad3["field_states"]["x"]["payee"] = dict(state="PRESENT")
    assert any("PRESENT without a box" in p for p in validate(bad3)["problems"])
    print("selftest ok: attribute rules, precedence-related consistency, state rules, absent-field evidence, signature exclusion")


if __name__ == "__main__":
    if sys.argv[1:] == ["--selftest"]: selftest()
    else: print(json.dumps(validate(json.load(open(sys.argv[1], encoding="utf-8"))), indent=1))
