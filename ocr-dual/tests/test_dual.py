"""Experimental Dual-OCR service tests. Fake detector/recognisers (no Paddle, no weights) and invented generic values: no cheque image is used."""
import hashlib
import io
import json

import cv2
import numpy as np
import pytest
from fastapi.testclient import TestClient
from PIL import Image

import hybrid_ocr as H
from dual_ocr.engine import PINNED, DualEngine, WeightsError, verify_weights
from dual_ocr.main import app
from dual_ocr.schemas import ModelIdentity
from dual_ocr.service import run_dual

KEY = {"X-Internal-Api-Key": "test-only-internal-api-key"}


def png(w=400, h=200) -> bytes:  # a blank generic image: the fakes below decide what is "read"
    b = io.BytesIO()
    Image.fromarray(np.full((h, w, 3), 255, np.uint8)).save(b, "PNG")
    return b.getvalue()


class FakeDet:
    def __init__(self, polys):
        self.polys, self.calls = polys, 0

    def predict(self, img, **kw):
        self.calls += 1
        assert kw == H.DET_PARAMS  # the evaluated detector parameters, unchanged
        return iter([{"dt_polys": self.polys}])


class FakeRec:
    def __init__(self, texts, score):
        self.texts, self.score, self.calls = texts, score, 0

    def predict(self, crops):
        self.calls += 1
        return [{"rec_text": self.texts[i % len(self.texts)], "rec_score": self.score} for i in range(len(crops))]


def box(x0, y0, x1, y1):
    return [[x0, y0], [x1, y0], [x1, y1], [x0, y1]]


IDS = {k: ModelIdentity(recogniser=r, recogniserSha256="a" * 64, detector="PP-OCRv5_mobile_det", detectorSha256="b" * 64, paddleocrVersion="3.7.0")
       for k, r in (("baseline", "PP-OCRv5_mobile_rec"), ("candidate", "PP-OCRv6_small_rec"))}


def engine(polys=None):
    polys = polys or [box(10, 10, 200, 40), box(10, 60, 200, 90), box(10, 170, 200, 195)]
    return DualEngine(FakeDet(polys), FakeRec(["Pay", "alpha one", "123456 000"], 0.91), FakeRec(["Pay", "alpha 0ne", "123456 000"], 0.55), IDS)


def test_both_recognisers_read_the_same_detections_and_the_detector_runs_once():
    e = engine()
    r = run_dual(e, png())
    assert e.det.calls == 1  # one shared detection, not one per recogniser
    assert [x.bbox for x in r.baseline.regions] == [x.bbox for x in r.candidate.regions]  # region i is the same place in both
    assert len(r.sharedDetection.pages[0].polygons) == len(r.baseline.regions) == 3
    assert e.rec5.calls == 1 and e.rec6.calls == 1
    assert r.architecture == "SHARED_V5_DETECTION" and r.sharedDetection.params == H.DET_PARAMS


def test_results_are_independent_and_never_merged():
    r = run_dual(engine(), png())
    assert [x.text for x in r.baseline.regions] != [x.text for x in r.candidate.regions]
    assert r.baseline.engineUsed != r.candidate.engineUsed
    assert {x.confidence for x in r.baseline.regions} == {0.91} and {x.confidence for x in r.candidate.regions} == {0.55}  # each keeps its own scores
    assert r.baseline.imageSha256 == r.candidate.imageSha256 == hashlib.sha256(png()).hexdigest()
    assert set(r.models) == {"baseline", "candidate"} and r.models["baseline"].recogniser != r.models["candidate"].recogniser


def test_response_has_no_decision_field_and_both_results_use_the_production_nine_key_shape():
    d = run_dual(engine(), png()).model_dump()
    assert set(d) == {"architecture", "baseline", "candidate", "sharedDetection", "models", "processingMs"}
    for side in ("baseline", "candidate"):
        assert set(d[side]["fields"]) == {"chequeNumber", "bankName", "ifsc", "accountNumber", "payeeName", "amountNumeric", "amountWords", "chequeDate"}
        assert set(d[side]) == {"engineUsed", "imageSha256", "pageCount", "selectedPage", "fields", "ocrConfidence", "regions", "manualReview", "processingMs"}


def test_crop_contract_matches_the_evaluated_hybrid_code():
    img = np.full((200, 400, 3), 255, np.uint8)
    cv2.rectangle(img, (20, 20), (180, 60), (0, 0, 0), -1)
    polys, crops = engine([box(20, 20, 180, 60), [[1, 1], [1, 1], [1, 1], [1, 1]]]).detect(img)  # the degenerate polygon is dropped like in the evaluation
    assert len(polys) == len(crops) == 1 and crops[0].shape[:2] == (40, 160)
    assert np.array_equal(crops[0], H.crop_polygon(img, polys[0]))


def test_no_detections_gives_two_empty_results():
    r = run_dual(engine([[[0, 0], [0, 0], [0, 0], [0, 0]]]), png())
    assert r.baseline.regions == [] and r.candidate.regions == [] and r.baseline.manualReview.reasons == ["NO_TEXT_DETECTED"]


def test_weights_must_match_the_pinned_hashes(tmp_path):
    (tmp_path / "m").mkdir()
    (tmp_path / "m" / "inference.json").write_bytes(b"x")
    good = hashlib.sha256(b"x").hexdigest()
    assert len(verify_weights(tmp_path / "m", {"inference.json": good})) == 64
    with pytest.raises(WeightsError):
        verify_weights(tmp_path / "m", {"inference.json": "0" * 64})
    with pytest.raises(WeightsError):
        verify_weights(tmp_path / "m", {"inference.pdiparams": good})  # a missing file is refused too


def test_pinned_file_lists_the_three_evaluated_models():
    pin = json.loads(PINNED.read_text())
    assert {"PP-OCRv5_mobile_det", "PP-OCRv5_mobile_rec", "PP-OCRv6_small_rec"} <= set(pin) and "PP-OCRv6_small_det" not in pin  # the v6 detector is not used


class TestApi:
    def client(self, eng):
        app.state.engine = eng
        return TestClient(app)

    def test_requires_the_internal_key(self):
        c = self.client(engine())
        assert c.post("/ai/v1/ocr/dual", files={"file": ("x", png())}).status_code == 401
        assert c.get("/ai/v1/health").json() == {"status": "ok", "engineLoaded": True}  # health needs no key

    def test_engine_unavailable_is_503(self):
        assert self.client(None).post("/ai/v1/ocr/dual", files={"file": ("x", png())}, headers=KEY).status_code == 503

    def test_ok_and_bad_file(self):
        c = self.client(engine())
        r = c.post("/ai/v1/ocr/dual", files={"file": ("x", png())}, headers=KEY)
        assert r.status_code == 200 and r.json()["baseline"]["fields"]["chequeNumber"]["status"] in ("DETECTED", "NOT_FOUND")
        assert c.post("/ai/v1/ocr/dual", files={"file": ("x", b"not an image")}, headers=KEY).status_code == 415
        assert c.post("/ai/v1/ocr/dual", files={"file": ("x", b"")}, headers=KEY).status_code == 400
