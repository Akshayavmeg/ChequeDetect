import sys
from pathlib import Path
sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import pytest
import b3_train_prepare as t
import b4_evaluate as e

def final(n_per_class=25, source="TWO_ANNOTATORS_AGREE", verified=True):
    items = [dict(image=f"i{k}.tif", cls=c, state="PRESENT", bbox=[10, 10, 100, 40], source=source) for c in ("date", "payee") for k in range(n_per_class)]
    return dict(human_verified=verified, items=items)

IMAGES = {f"i{k}.tif": dict(width=1000, height=400, group=f"G{k % 5}") for k in range(25)}

def test_ram_gate_blocks_below_4gb(tmp_path):
    r = t.prepare(final(), IMAGES, tmp_path, free=2.7)
    assert r["status"] == "BLOCKED_RAM" and not list(tmp_path.iterdir())

def test_machine_or_unverified_input_is_refused(tmp_path):
    with pytest.raises(ValueError): t.prepare(final(source="MACHINE_PROPOSAL"), IMAGES, tmp_path, free=8)
    with pytest.raises(ValueError): t.prepare(final(verified=False), IMAGES, tmp_path, free=8)

def test_no_confirmed_annotations_means_nothing_is_prepared(tmp_path):
    assert t.prepare(dict(human_verified=True, items=[]), IMAGES, tmp_path, free=8)["status"] == "BLOCKED_NO_CONFIRMED_ANNOTATIONS"

def test_prepare_groups_never_split_and_no_pretrained_weights(tmp_path):
    m = t.prepare(final(), IMAGES, tmp_path, free=8)
    assert m["status"] == "PREPARED" and m["classes"] == ["date", "payee"] and m["pretrained_weights"] is None
    import json
    tr = {i["file_name"] for i in json.loads((tmp_path / "train.json").read_text())["images"]}; va = {i["file_name"] for i in json.loads((tmp_path / "val.json").read_text())["images"]}
    assert tr and va and not tr & va and not {IMAGES[n]["group"] for n in tr} & {IMAGES[n]["group"] for n in va}
    exp = (tmp_path / "exp_fields_nano.py").read_text(); assert "num_classes = 2" in exp and "pretrained" not in exp.lower().replace("no pretrained weights", "") and "ckpt" not in exp

def test_rare_class_is_not_trained(tmp_path):
    f = final(); f["items"] += [dict(image="i0.tif", cls="ifsc", state="PRESENT", bbox=[1, 1, 5, 5], source="ADJUDICATED")]
    assert "ifsc" not in t.prepare(f, IMAGES, tmp_path, free=8)["classes"]

def test_metrics_perfect_missed_and_false_and_sample_size_honesty():
    gt = {"a": [dict(cls="date", bbox=[0, 0, 10, 10]), dict(cls="payee", bbox=[20, 0, 40, 10])], "b": [dict(cls="date", bbox=[0, 0, 10, 10])]}
    pred = {"a": [dict(cls="date", score=.9, bbox=[0, 0, 10, 10]), dict(cls="ifsc", score=.8, bbox=[50, 50, 60, 60])], "b": []}
    r = e.evaluate(gt, pred, ["date", "payee"])
    d, p = r["per_class"]["date"], r["per_class"]["payee"]
    assert d["recall"] == 0.5 and d["precision"] == 1.0 and d["missed_field_rate"] == 0.5 and d["ap50"] == 0.5
    assert p["recall"] == 0.0 and p["missed_field_rate"] == 1.0 and p["precision"] is None
    assert d["ap50_95"] is None and "not reported" in d["ap50_95_note"] and r["map50_95"] is None  # 2 boxes cannot support mAP@0.5:0.95
    assert r["false_detections_per_image"] == 0.0  # the ifsc prediction is for a class not being evaluated here

def test_iou_threshold_and_duplicates_count_as_false():
    gt = {"a": [dict(cls="date", bbox=[0, 0, 10, 10])]}
    pred = {"a": [dict(cls="date", score=.9, bbox=[0, 0, 10, 10]), dict(cls="date", score=.8, bbox=[0, 0, 10, 10]), dict(cls="date", score=.7, bbox=[6, 0, 16, 10])]}
    r = e.evaluate(gt, pred, ["date"])["per_class"]["date"]
    assert r["false_detections"] == 2 and r["precision"] == round(1 / 3, 4)
