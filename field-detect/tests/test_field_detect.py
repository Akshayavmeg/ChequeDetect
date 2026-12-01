import io, os, sys
from pathlib import Path

os.environ["INTERNAL_API_KEY"] = "k"
sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import numpy as np
import pytest
from fastapi.testclient import TestClient
from PIL import Image

from field_detect import geometry as g
from field_detect.detector import Detection, FakeDetector, ModelInfo
from field_detect import main as m

H = {"X-Internal-Api-Key": "k"}
def png(w=600, h=250):
    b = io.BytesIO(); Image.new("RGB", (w, h), "white").save(b, "PNG"); return b.getvalue()

def client(detector):
    with TestClient(m.app) as c:
        m.app.state.detector = detector; yield c

@pytest.fixture
def none(): yield from client(None)
@pytest.fixture
def fake(): yield from client(FakeDetector())

def test_default_has_no_detector_and_says_so(none, monkeypatch):
    monkeypatch.delenv("FIELD_DETECT_DETECTOR", raising=False); assert m.build_detector() is None
    assert none.get("/health").json()["detectorLoaded"] is False
    assert none.post("/ai/v1/fields/detect", files={"file": ("a", png())}, headers=H).status_code == 503

def test_fake_needs_two_explicit_settings(monkeypatch):
    monkeypatch.setenv("FIELD_DETECT_DETECTOR", "fake"); monkeypatch.delenv("FIELD_DETECT_ALLOW_FAKE", raising=False)
    with pytest.raises(RuntimeError): m.build_detector()
    monkeypatch.setenv("FIELD_DETECT_ALLOW_FAKE", "true"); assert isinstance(m.build_detector(), FakeDetector)

def test_auth_required(fake):
    assert fake.post("/ai/v1/fields/detect", files={"file": ("a", png())}).status_code == 401
    assert fake.post("/ai/v1/fields/detect", files={"file": ("a", png())}, headers={"X-Internal-Api-Key": "x"}).status_code == 401

def test_response_matches_backend_contract_and_is_labelled_fake(fake):
    import hashlib
    d = png(); r = fake.post("/ai/v1/fields/detect", files={"file": ("a", d)}, headers=H).json()
    assert set(r) == {"schema", "imageSha256", "imageSize", "model", "detections", "processingMs", "note"}  # exactly the backend allow-list
    assert r["imageSha256"] == hashlib.sha256(d).hexdigest() and r["imageSize"] == {"width": 600, "height": 250} and r["model"]["name"] == "fake-test-detector"
    assert all(set(x) == {"class", "score", "bbox", "source"} and x["source"] == "FAKE_TEST_DETECTOR" for x in r["detections"])
    assert {x["class"] for x in r["detections"]} == set(FakeDetector.LAYOUT) and all(0 <= x["bbox"][0] < x["bbox"][2] <= 600 for x in r["detections"])
    assert "not proof it is absent" in r["note"]

def test_missing_fields_are_simply_not_listed_and_overlap_survives(none):
    class Overlap:
        info = ModelInfo("t", "0" * 64); source = "TEST"
        def detect(self, rgb, w, h): return [Detection("date", .9, (10, 10, 100, 60)), Detection("payee", .8, (50, 10, 300, 60)), Detection("signature", .9, (1, 1, 5, 5)), Detection("micr_band", .9, (1, 1, 5, 5)), Detection("ifsc", .7, (-20, 10, 9000, 9000))]
    m.app.state.detector = Overlap()
    with TestClient(m.app) as c:
        m.app.state.detector = Overlap()
        r = c.post("/ai/v1/fields/detect", files={"file": ("a", png())}, headers=H).json()
    assert [x["class"] for x in r["detections"]] == ["date", "payee", "ifsc"]  # partial list, overlapping boxes kept, signature/distractors dropped
    assert r["detections"][2]["bbox"] == [0.0, 10.0, 600.0, 250.0]  # clipped to the image

def test_bad_inputs(fake):
    assert fake.post("/ai/v1/fields/detect", files={"file": ("a", b"not an image")}, headers=H).status_code == 415

def test_geometry_roundtrip_and_nms():
    w, h = 2365, 1100; r, px, py = g.letterbox_params(w, h)
    orig = np.array([[100.0, 200.0, 900.0, 300.0]])
    model = orig * r + np.array([px, py, px, py])  # forward letterbox
    assert np.allclose(g.to_original(model, w, h), orig, atol=1e-6)
    b = np.array([[0, 0, 100, 50], [5, 0, 105, 50], [200, 0, 300, 50]], float)
    assert g.nms(b, np.array([.9, .8, .7])) == [0, 2]  # near-duplicate suppressed, distinct kept


def test_decode_yolox_maps_to_original_and_keeps_overlapping_different_classes():
    w, h = 2365, 1100; r, px, py = g.letterbox_params(w, h)
    def row(box, cls, obj=0.9, p=0.9, C=3):
        x0, y0, x1, y1 = [v * r for v in box]; x0 += px; x1 += px; y0 += py; y1 += py
        v = np.zeros(5 + C); v[:5] = [(x0 + x1) / 2, (y0 + y1) / 2, x1 - x0, y1 - y0, obj]; v[5 + cls] = p; return v
    out = np.stack([row((100, 200, 900, 300), 0), row((105, 202, 905, 302), 0, 0.8), row((500, 220, 1500, 320), 1), row((10, 10, 50, 50), 2, 0.1, 0.1)])
    d = g.decode_yolox(out, w, h, 3)
    assert [c for c, _, _ in d] == [0, 1]  # near-duplicate suppressed, overlapping other class kept, low score dropped
    assert np.allclose(d[0][2], (100, 200, 900, 300), atol=1.5)

def test_onnx_adapter_refuses_a_model_that_does_not_match_its_pinned_hash(tmp_path):
    from field_detect.onnx_detector import OnnxDetector
    f = tmp_path / "m.onnx"; f.write_bytes(b"not a model")
    with pytest.raises(RuntimeError): OnnxDetector(str(f), "0" * 64, ["date"])
