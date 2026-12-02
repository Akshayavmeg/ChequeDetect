import csv, json, sys
from pathlib import Path
sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import b2_annotation_workflow as w

IMG = {"i1.tif": dict(width=1000, height=400, layout_family="L1")}
def row(cls, state="PRESENT", box=(100, 100, 300, 150), **kw):
    r = {c: "" for c in w.COLS}; r.update(image="i1.tif", **{"class": cls}, state=state)
    if state == "PRESENT": r.update(x0=box[0], y0=box[1], x1=box[2], y1=box[3], writing_type="PRINTED", fill_state="COMPLETE", truncation="NONE", legibility="CLEAR", label_in_box="NO", lines="1")
    r.update(kw); return r

def test_template_is_blank_and_has_no_signature():
    t = w.template(IMG, "A"); assert len(t) == 11 and all(r["state"] == "" and r["x0"] == "" for r in t) and "signature" not in {r["class"] for r in t}

def test_validation_rejects_signature_bad_box_vocab_and_transcription():
    e = w.validate([row("signature"), row("date", box=(0, 0, 5000, 10)), row("payee", writing_type="CURSIVE"), row("ifsc", annotator_note="123456789"), row("amount_words", "FIELD_ABSENT_CONFIRMED", x0="1")], IMG)
    assert len(e) == 5 and "signature is out of scope" in e[0]

def test_agreement_and_disagreement_queue():
    a = [row("date"), row("payee"), row("ifsc"), row("amount_words", "FIELD_ABSENT_CONFIRMED")]
    b = [row("date", box=(102, 100, 300, 150)), row("payee", box=(500, 100, 700, 150)), row("ifsc", fill_state="PARTIAL"), row("amount_words", "FIELD_ABSENT_CONFIRMED")]
    q, rep = w.compare(a, b); got = {(c, i.split(":")[0].split("_IOU")[0]) for _, c, i in q}
    assert ("payee", "BOX") in got and ("ifsc", "ATTRIBUTE_DISAGREE") in got and ("amount_words", "ABSENCE_NEEDS_ADJUDICATOR_CONFIRMATION") in got and not any(c == "date" for _, c, _ in q)

def test_finalize_only_confirmed_never_absence_without_adjudicator():
    a = [row("date"), row("payee"), row("amount_words", "FIELD_ABSENT_CONFIRMED")]; b = [row("date"), row("payee", box=(500, 100, 700, 150)), row("amount_words", "FIELD_ABSENT_CONFIRMED")]
    fin, pend = w.finalize(IMG, a, b, [])
    assert [f["cls"] for f in fin] == ["date"] and sorted(k[1] for k in pend) == ["amount_words", "payee"]
    fin, pend = w.finalize(IMG, a, b, [row("payee", box=(110, 100, 310, 150)), row("amount_words", "FIELD_ABSENT_CONFIRMED")])
    assert {f["cls"]: f["source"] for f in fin} == {"date": "TWO_ANNOTATORS_AGREE", "payee": "ADJUDICATED", "amount_words": "TWO_ANNOTATORS_PLUS_ADJUDICATOR"} and not pend
    # adjudicator alone cannot confirm absence when one annotator saw the field
    fin, pend = w.finalize(IMG, [row("amount_words")], [row("amount_words", "FIELD_ABSENT_CONFIRMED")], [row("amount_words", "FIELD_ABSENT_CONFIRMED")])
    assert not fin and pend

def test_cli_end_to_end_with_no_humans_means_nothing_final(tmp_path):
    (tmp_path / "i.json").write_text(json.dumps(IMG)); p = lambda n: str(tmp_path / n)
    w.main(["template", "--images", p("i.json"), "--annotator", "A", "--out", p("A.csv")]); w.main(["template", "--images", p("i.json"), "--annotator", "B", "--out", p("B.csv")])
    assert w.main(["finalize", "--images", p("i.json"), "--a", p("A.csv"), "--b", p("B.csv"), "--out", p("f.json")]) == 0
    d = json.loads(Path(p("f.json")).read_text()); assert d["items"] == [] and d["pending_adjudication"] == []
