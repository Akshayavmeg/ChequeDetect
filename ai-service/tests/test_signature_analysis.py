"""Signature analysis tests that never import torch and never train. Uses the real signature dataset and real Development cheque images (no sealed images)."""
import json
import os
import sys
from pathlib import Path

import cv2
import numpy as np
import pytest

from app.signature_analysis.analyze import analyze
from app.signature_analysis.extract import Extraction, extract_signature, usable
from app.signature_analysis.preprocess import H, W, to_input
from app.signature_analysis.reference import ReferenceLibrary, normalise_number

ROOT = Path(__file__).resolve().parents[2]
DATASET = ROOT / "validation-dataset" / "signature-dataset-112"
CHEQUES = Path(r"C:\Users\aksha\OneDrive\Desktop\IDRBT Cheque Image Dataset\300")
INDEX = Path(__file__).resolve().parents[1] / "app" / "signature_analysis" / "data" / "reference_index.json"
GT = json.loads((Path(__file__).parent / "fixtures" / "signature_gt_boxes.json").read_text())
need_data = pytest.mark.skipif(not (DATASET / "signatures").is_dir(), reason="signature dataset not present")
need_cheques = pytest.mark.skipif(not CHEQUES.is_dir(), reason="IDRBT cheque images not present")


@pytest.fixture(scope="module")
def lib():
    return ReferenceLibrary(DATASET, INDEX)


def iou(a, b):
    i = max(0, min(a[2], b[2]) - max(a[0], b[0])) * max(0, min(a[3], b[3]) - max(a[1], b[1]))
    return i / ((a[2] - a[0]) * (a[3] - a[1]) + (b[2] - b[0]) * (b[3] - b[1]) - i)


def test_normalise_number_removes_spaces_and_hyphens_keeps_leading_zeros():
    assert normalise_number(" 0012 345-678 ") == "0012345678" and normalise_number("083655") == "083655"
    assert normalise_number("---") is None and normalise_number(None) is None


@need_data
def test_index_maps_every_signature_to_a_unique_cheque_number(lib):
    assert len(lib.records) == 110 == len(list((DATASET / "signatures").glob("*.png")))
    assert len(lib.cheques) == 110 and all(len(v) == 1 for v in lib.cheques.values())
    assert sum(r["chequeNumber"].startswith("0") for r in lib.records.values()) == 7  # leading zeros preserved
    assert all(len(r["chequeNumber"]) == 6 for r in lib.records.values())
    assert {r["accountNumber"] for r in lib.records.values()} == {"30002010108841", "630801551452", "2854101006936", "911010049001545"}


@need_data
def test_exact_cheque_number_retrieves_its_own_signature(lib):
    st, names = lib.lookup("083 655")
    assert st == "FOUND" and names == ["signature_001.png"] and lib.records[names[0]]["accountNumber"] == "30002010108841" and lib.records[names[0]]["sourceCheque"] == "Cheque 083655.tif"
    assert lib.path(names[0]).is_file()
    st, names = lib.lookup("309-061")  # every record resolves to exactly the image recorded for it
    assert st == "FOUND" and lib.records[names[0]]["chequeNumber"] == "309061"


@need_data
def test_leading_zero_is_significant_and_there_is_no_fuzzy_match(lib):
    assert lib.lookup("83655")[0] == "NOT_FOUND" and lib.lookup("0083655")[0] == "NOT_FOUND" and lib.lookup("08365")[0] == "NOT_FOUND"
    assert lib.lookup("30002010108841")[0] == "NOT_FOUND"  # an account number is not a lookup key


@need_data
def test_reference_not_found_and_missing_number(lib):
    assert lib.lookup("999999")[0] == "NOT_FOUND"
    assert lib.lookup(None)[0] == "NOT_AVAILABLE" and lib.lookup(" - ")[0] == "NOT_AVAILABLE"


def test_duplicate_cheque_number_is_ambiguous_and_never_picked(tmp_path):
    (tmp_path / "signatures").mkdir()
    for n in ("a.png", "b.png", "c.png"): (tmp_path / "signatures" / n).write_bytes(b"x")
    idx = tmp_path / "i.json"
    idx.write_text(json.dumps({"chequeNumbers": {"000111": ["a.png", "b.png"], "000222": ["c.png"]}, "records": {n: {"chequeNumber": "x", "accountNumber": "y", "split": "Development", "sourceCheque": "z"} for n in ("a.png", "b.png", "c.png")}}))
    lib2 = ReferenceLibrary(tmp_path, idx)
    assert lib2.lookup("000111") == ("AMBIGUOUS", ["a.png", "b.png"])
    out = analyze(np.full((1100, 2365, 3), 255, np.uint8), "000-111", None, lib2, None)
    assert out["reference"]["status"] == "AMBIGUOUS" and out["reference"]["image"] is None and out["reference"]["chequeNumber"] is None and "AMBIGUOUS_REFERENCE" in out["warnings"]
    assert lib2.lookup("000222")[0] == "FOUND"


@need_data
def test_preprocess_shape_and_range_on_real_reference(lib):
    x = to_input(cv2.imread(str(lib.path(lib.cheques["083655"][0]))))
    assert x.shape == (1, H, W) and x.dtype == np.float32 and 0 <= x.min() and x.max() <= 1 and x.max() > 0.5


def test_preprocess_blank_image_is_all_zero_not_nan():
    x = to_input(np.full((60, 200, 3), 255, np.uint8))
    assert np.isfinite(x).all() and x.max() == 0


@need_cheques
def test_extraction_on_real_development_cheques():
    names = [n for n in sorted(GT)[:12] if (CHEQUES / n).is_file()]
    assert names
    hits = 0
    for n in names:
        e = extract_signature(cv2.imread(str(CHEQUES / n)))
        assert e.status == "EXTRACTED" and e.crop_bgr is not None
        hits += iou(e.bbox, GT[n]["box"]) >= 0.5
    assert hits >= 0.75 * len(names)  # measured on 110 cheques: 104 reach IoU 0.5; a small sample must be mostly right


@need_cheques
def test_original_image_is_not_modified():
    img = cv2.imread(str(CHEQUES / sorted(GT)[0])); before = img.copy()
    extract_signature(img)
    assert np.array_equal(img, before)


def test_blank_cheque_has_no_signature_and_tiny_image_rejected():
    assert extract_signature(np.full((1100, 2365, 3), 255, np.uint8)).status == "NOT_FOUND"
    assert extract_signature(np.full((50, 50, 3), 255, np.uint8)).warnings == ["IMAGE_TOO_SMALL"]


def test_poor_quality_crop_is_not_usable():
    assert not usable(Extraction("EXTRACTED", [0, 0, 1, 1], None, {}, ["BLURRY"]))
    assert not usable(Extraction("NOT_FOUND"))
    assert usable(Extraction("EXTRACTED", [0, 0, 1, 1], None, {}, ["DESKEWED"]))


@need_data
def test_pipeline_not_available_without_cheque_number_or_reference_or_model(lib):
    img = np.full((1100, 2365, 3), 255, np.uint8)
    out = analyze(img, None, "30002010108841", lib, None)  # an account number alone must NOT retrieve a reference
    assert out["reference"]["status"] == "NOT_AVAILABLE" and out["reference"]["image"] is None and out["ocrAccountNumber"] == "30002010108841" and "NO_CHEQUE_NUMBER" in out["warnings"]
    out = analyze(img, "999999", None, lib, None)
    assert out["reference"]["status"] == "NOT_FOUND" and out["comparison"]["status"] == "NOT_AVAILABLE" and out["comparison"]["similarityPercent"] is None
    assert "MODEL_UNAVAILABLE" in out["warnings"] and any("probability" in x for x in out["limitations"]) and any("same cheque" in x for x in out["limitations"])


@need_data
def test_pipeline_found_reference_without_model_gives_no_score(lib):
    out = analyze(np.full((1100, 2365, 3), 255, np.uint8), "083655", "30002010108841", lib, None)
    assert out["reference"]["status"] == "FOUND" and out["reference"]["chequeNumber"] == "083655" and out["comparison"]["status"] == "NOT_AVAILABLE" and out["comparison"]["similarityPercent"] is None
    assert out["reference"]["image"].startswith("data:image/png;base64,")  # both signatures stay visible without a model


MODELS = Path(__file__).resolve().parents[1] / "app" / "signature_analysis" / "models"


@pytest.mark.skipif(not (MODELS / "model_card.json").is_file(), reason="no trained model weights present (training has not been completed)")
@need_data
def test_snn_inference_when_weights_are_available(lib):
    pytest.importorskip("torch")
    from app.signature_analysis.snn import Scorer
    s = Scorer(MODELS)
    a = s.embed(to_input(cv2.imread(str(lib.path("signature_001.png"))))); b = s.embed(to_input(cv2.imread(str(lib.path("signature_050.png")))))
    assert -1.0 <= s.similarity(a, a) <= 1.0001 and s.similarity(a, a) > s.similarity(a, b) and 0 <= s.percent(s.similarity(a, b)) <= 100


# ---- API (FastAPI TestClient; no model, no torch) -------------------------------------------------------------
def _client(monkeypatch):
    from fastapi.testclient import TestClient
    from app.config import settings
    from app.main import app
    monkeypatch.setattr(settings, "signature_dataset_dir", str(DATASET))
    app.state.sig_lib = None
    return TestClient(app)


@need_data
def test_api_requires_internal_key(monkeypatch):
    c = _client(monkeypatch)
    assert c.post("/ai/v1/signature/analyze", files={"file": ("x.png", b"x", "image/png")}).status_code in (401, 403)


@need_data
def test_api_rejects_unreadable_image_and_answers_not_available_without_model(monkeypatch):
    from app.api import signature as sig
    from app.config import settings
    c = _client(monkeypatch)
    h = {"x-internal-api-key": settings.internal_api_key}
    monkeypatch.setattr(sig, "Scorer", None, raising=False)
    assert c.post("/ai/v1/signature/analyze", headers=h, files={"file": ("x.png", b"not an image", "image/png")}).status_code == 422
    ok, buf = cv2.imencode(".png", np.full((1100, 2365, 3), 255, np.uint8))
    r = c.post("/ai/v1/signature/analyze", headers=h, data={"chequeNumber": "083655", "accountNumber": "630801551452"}, files={"file": ("x.png", buf.tobytes(), "image/png")})
    assert r.status_code == 200, r.text
    body = r.json()
    assert body["reference"]["status"] == "FOUND" and body["reference"]["chequeNumber"] == "083655" and body["comparison"]["status"] == "NOT_AVAILABLE" and body["comparison"]["similarityPercent"] is None


def test_torch_was_never_imported():
    assert "torch" not in sys.modules
