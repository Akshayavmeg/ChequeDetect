"""M4 OCR tests. A scripted fake engine stands in for PaddleOCR (not installable on the host); all text is invented, generic
test data - no cheque image or real cheque content. Real-engine behaviour is verified separately in Docker."""
import hashlib
import inspect
import io
import logging
from pathlib import Path

import cv2
import numpy as np
import pytest
from fastapi.testclient import TestClient
from PIL import Image

from app.config import settings
from app.main import app
from app.ocr import rules
from app.ocr.engine import RawLine

KEY = {"X-Internal-Api-Key": "test-only-internal-api-key"}
W, H = 1000, 400


def L(text, conf, x, y):
    """A line centred at fractional (x, y) of a W x H page."""
    cx, cy = x * W, y * H
    return RawLine(text, conf, [[cx - 40, cy - 8], [cx + 40, cy - 8], [cx + 40, cy + 8], [cx - 40, cy + 8]])


class FakeEngine:
    name = "fake-engine"

    def __init__(self, *pages):
        self.pages, self.calls = list(pages), 0

    def recognise(self, img):
        out = self.pages[min(self.calls, len(self.pages) - 1)]
        self.calls += 1
        if isinstance(out, Exception):
            raise out
        sx, sy = img.shape[1] / W, img.shape[0] / H  # polygons are given on a W x H page; scale to the real render size
        return [RawLine(l.text, l.conf, [[x * sx, y * sy] for x, y in l.poly]) for l in out]


def png(w=W, h=H) -> bytes:
    ok, buf = cv2.imencode(".png", np.full((h, w, 3), 255, np.uint8))
    return buf.tobytes()


def pdf(pages: int) -> bytes:
    imgs = [Image.new("RGB", (W, H), "white") for _ in range(pages)]
    b = io.BytesIO()
    imgs[0].save(b, format="PDF", save_all=True, append_images=imgs[1:], resolution=150)
    return b.getvalue()


@pytest.fixture
def client():
    with TestClient(app) as c:  # lifespan runs; OCR_PRELOAD is off so no engine is loaded
        yield c


def post(client, engine, data, headers=KEY, name="x.png"):
    app.state.ocr_engine = engine
    return client.post("/ai/v1/ocr/extract", files={"file": (name, data, "application/octet-stream")}, headers=headers)


GOOD = [
    L("Axis Bank", 0.99, 0.2, 0.05),
    L("12/05/2026", 0.95, 0.8, 0.1),
    L("Pay", 0.96, 0.1, 0.3), L("Test Payee Name", 0.93, 0.3, 0.3),
    L("Rupees Five Thousand", 0.94, 0.3, 0.45), L("Two Hundred Only", 0.94, 0.3, 0.52),
    L("Rs. 5,200.00/-", 0.95, 0.8, 0.5),
    L("A/c No 123456789012", 0.97, 0.2, 0.65),
    L("IFSC UTIB0001234", 0.98, 0.2, 0.7),
    L("123456 110002003 000001 31", 0.97, 0.15, 0.93),
]


def fields(r):
    return r.json()["fields"]


# ---- success -------------------------------------------------------------------------------------------
def test_successful_extraction(client):
    r = post(client, FakeEngine(GOOD), png())
    assert r.status_code == 200, r.text
    b, f = r.json(), fields(r)
    assert f["chequeNumber"] == {"value": "123456", "confidence": 0.97, "status": "DETECTED", "verification": "EVALUATED_RULE"}
    assert f["ifsc"]["value"] == "UTIB0001234" and f["ifsc"]["verification"] == "EVALUATED_RULE"
    assert f["bankName"]["value"] == "AXIS BANK" and f["bankName"]["verification"] == "PROXY_CONSISTENCY"
    assert f["chequeDate"]["value"] == "2026-05-12"
    assert f["payeeName"]["value"] == "Test Payee Name"
    assert f["amountNumeric"]["value"] == "5200.00"
    assert "Five Thousand" in f["amountWords"]["value"]
    assert f["accountNumber"]["value"] == "123456789012"
    assert all(f[k]["verification"] == "UNVERIFIED_HEURISTIC" for k in ("payeeName", "amountNumeric", "amountWords", "chequeDate", "accountNumber"))
    assert b["manualReview"] == {"recommended": False, "reasons": []}
    assert b["imageSha256"] == hashlib.sha256(png()).hexdigest()
    assert b["pageCount"] == 1 and b["selectedPage"] == 1 and b["processingMs"] >= 0
    assert len(b["regions"]) == len(GOOD) and len(b["regions"][0]["bbox"]) == 4
    assert 0 < b["ocrConfidence"] <= 1
    assert "fraud" not in r.text.lower() and "decision" not in r.text.lower() and "approve" not in r.text.lower()


# ---- cheque number --------------------------------------------------------------------------------------
def test_missing_cheque_number_is_an_explicit_failure_never_invented(client):
    page = [l for l in GOOD if "110002003" not in l.text]
    r = post(client, FakeEngine(page), png())
    c = fields(r)["chequeNumber"]
    assert c == {"value": None, "confidence": None, "status": "NOT_FOUND", "verification": "EVALUATED_RULE"}
    assert "CHEQUE_NUMBER_NOT_FOUND" in r.json()["manualReview"]["reasons"]
    assert r.json()["manualReview"]["recommended"] is True


def test_digits_outside_the_bottom_band_are_not_a_cheque_number(client):
    page = [L("123456", 0.99, 0.1, 0.5)]
    assert fields(post(client, FakeEngine(page), png()))["chequeNumber"]["status"] == "NOT_FOUND"


def test_leftmost_candidate_and_longer_run_prefix_is_flagged(client):
    page = [L("98765432101", 0.95, 0.5, 0.95), L("111111", 0.99, 0.7, 0.95)]
    r = post(client, FakeEngine(page), png())
    assert fields(r)["chequeNumber"]["value"] == "987654"  # first 6 digits of the run, nothing reconstructed
    assert "CHEQUE_NUMBER_FROM_LONGER_DIGIT_RUN" in r.json()["manualReview"]["reasons"]


def test_canara_cheque_number_failure_falls_back_to_manual_review(client):
    page = [L("Canara Bank", 0.99, 0.2, 0.05), L("IFSC CNRB0001234", 0.97, 0.2, 0.7)]  # no number in the OCR output (the measured Canara failure)
    r = post(client, FakeEngine(page), png())
    assert fields(r)["chequeNumber"]["status"] == "NOT_FOUND" and fields(r)["bankName"]["value"] == "CANARA BANK"
    m = r.json()["manualReview"]
    assert m["recommended"] and {"CHEQUE_NUMBER_NOT_FOUND", "CANARA_CHEQUE_NUMBER_UNRELIABLE"} <= set(m["reasons"])


def test_canara_with_a_number_is_still_flagged(client):
    page = [L("Canara Bank", 0.99, 0.2, 0.05), L("123456", 0.99, 0.1, 0.93), L("CNRB0001234", 0.99, 0.2, 0.7)]
    m = post(client, FakeEngine(page), png()).json()["manualReview"]
    assert "CANARA_CHEQUE_NUMBER_UNRELIABLE" in m["reasons"] and m["recommended"]


# ---- IFSC / bank ----------------------------------------------------------------------------------------
def test_strict_ifsc_only_old_relaxed_rule_is_not_used(client):
    # letter O in the 5th position: the defective relaxed rule accepted this; the strict rule must not.
    assert rules.select_ifsc([("UTIBO123456", 0.99, 0.5, 0.5)]) is None
    assert rules.select_ifsc([("UTIB0123456", 0.9, 0.5, 0.5)])[0] == "UTIB0123456"
    r = post(client, FakeEngine([L("UTIBO123456", 0.99, 0.2, 0.7), L("123456", 0.99, 0.1, 0.93)]), png())
    assert fields(r)["ifsc"]["status"] == "NOT_FOUND" and "IFSC_NOT_FOUND" in r.json()["manualReview"]["reasons"]


def test_unknown_bank_is_unknown_not_guessed(client):
    page = [L("Some Other Bank", 0.99, 0.2, 0.05), L("HDFC0001234", 0.99, 0.2, 0.7), L("123456", 0.99, 0.1, 0.93)]
    r = post(client, FakeEngine(page), png())
    b = fields(r)["bankName"]
    assert b["value"] is None and b["status"] == "UNSUPPORTED"
    assert fields(r)["ifsc"]["value"] == "HDFC0001234"  # IFSC format is still detected
    assert "BANK_UNKNOWN_OR_UNSUPPORTED" in r.json()["manualReview"]["reasons"]


# ---- optional fields / confidence ----------------------------------------------------------------------
def test_missing_payee_amount_date_are_explicit(client):
    page = [L("Axis Bank", 0.99, 0.2, 0.05), L("UTIB0001234", 0.99, 0.2, 0.7), L("123456", 0.99, 0.1, 0.93)]
    r = post(client, FakeEngine(page), png())
    for k in ("payeeName", "amountNumeric", "amountWords", "chequeDate", "accountNumber"):
        assert fields(r)[k]["value"] is None and fields(r)[k]["status"] == "NOT_FOUND"
    assert {"PAYEE_NOT_DETECTED", "AMOUNT_NOT_DETECTED", "AMOUNT_WORDS_NOT_DETECTED", "DATE_NOT_DETECTED"} <= set(r.json()["manualReview"]["reasons"])


def test_ambiguous_heuristic_fields_are_not_guessed(client):
    page = GOOD + [L("13/05/2026", 0.9, 0.7, 0.12)]  # two different valid dates
    assert fields(post(client, FakeEngine(page), png()))["chequeDate"]["status"] == "NOT_FOUND"


def test_low_confidence_fields_trigger_manual_review(client):
    page = [L("Axis Bank", 0.99, 0.2, 0.05), L("UTIB0001234", 0.60, 0.2, 0.7), L("123456", 0.70, 0.1, 0.93)]
    reasons = post(client, FakeEngine(page), png()).json()["manualReview"]["reasons"]
    assert "CHEQUE_NUMBER_LOW_CONFIDENCE" in reasons and "IFSC_LOW_CONFIDENCE" in reasons


def test_empty_ocr_output(client):
    r = post(client, FakeEngine([]), png())
    assert r.status_code == 200
    assert r.json()["manualReview"] == {"recommended": True, "reasons": ["NO_TEXT_DETECTED"]}
    assert r.json()["ocrConfidence"] is None and r.json()["regions"] == []
    assert all(v["value"] is None for v in fields(r).values())


# ---- invalid input -------------------------------------------------------------------------------------
@pytest.mark.parametrize("data,status,code", [
    (b"", 400, "INVALID_FILE"),
    (b"just some text, not an image", 415, "UNSUPPORTED_FILE_TYPE"),
    (b"\x89PNG\r\n\x1a\n" + b"corrupt", 422, "UNREADABLE_FILE"),
    (b"%PDF-1.4 truncated", 422, "UNREADABLE_FILE"),
])
def test_invalid_files(client, data, status, code):
    r = post(client, FakeEngine([]), data)
    assert (r.status_code, r.json()["errorCode"]) == (status, code)


def test_oversized_upload(client, monkeypatch):
    monkeypatch.setattr(settings, "ocr_max_file_bytes", 1000)
    r = post(client, FakeEngine([]), png())  # larger than 1000 bytes? ensure
    assert len(png()) <= 1000 or r.status_code == 413
    r = post(client, FakeEngine([]), b"\xff\xd8\xff" + b"0" * 2000)
    assert r.status_code == 413 and r.json()["errorCode"] == "FILE_TOO_LARGE"


def test_image_with_too_many_pixels(client, monkeypatch):
    monkeypatch.setattr(settings, "ocr_max_pixels", 1000)
    r = post(client, FakeEngine([]), png())
    assert r.status_code == 422 and r.json()["errorCode"] == "UNACCEPTABLE_IMAGE_SIZE"


# ---- PDF -----------------------------------------------------------------------------------------------
def test_multipage_pdf_selects_the_page_with_a_cheque_number_and_flags_review(client):
    eng = FakeEngine([L("Cover sheet", 0.9, 0.5, 0.5)], GOOD)
    r = post(client, eng, pdf(2), name="x.pdf")
    assert r.status_code == 200, r.text
    b = r.json()
    assert (b["pageCount"], b["selectedPage"], eng.calls) == (2, 2, 2)
    assert b["fields"]["chequeNumber"]["value"] == "123456"
    assert "MULTI_PAGE_DOCUMENT" in b["manualReview"]["reasons"] and b["manualReview"]["recommended"]


def test_single_page_pdf(client):
    r = post(client, FakeEngine([GOOD[-1]]), pdf(1), name="x.pdf")
    assert r.status_code == 200 and r.json()["pageCount"] == 1


def test_pdf_with_too_many_pages_is_refused_before_ocr(client, monkeypatch):
    monkeypatch.setattr(settings, "ocr_max_pdf_pages", 2)
    eng = FakeEngine([])
    r = post(client, eng, pdf(3), name="x.pdf")
    assert (r.status_code, r.json()["errorCode"], eng.calls) == (422, "TOO_MANY_PAGES", 0)


# ---- engine failure / auth / health --------------------------------------------------------------------
def test_engine_not_loaded_returns_503(client):
    r = post(client, None, png())
    assert r.status_code == 503 and r.json()["errorCode"] == "OCR_ENGINE_UNAVAILABLE"


def test_engine_crash_returns_generic_500_without_leaking(client, caplog):
    caplog.set_level(logging.INFO)
    r = post(client, FakeEngine(RuntimeError("secret-account-9876543210")), png())
    assert r.status_code == 500 and r.json()["errorCode"] == "OCR_FAILED"
    assert "9876543210" not in r.text and "9876543210" not in caplog.text


@pytest.mark.parametrize("headers", [{}, {"X-Internal-Api-Key": "wrong"}])
def test_requires_internal_api_key(client, headers):
    eng = FakeEngine(GOOD)
    r = post(client, eng, png(), headers=headers)
    assert r.status_code == 401 and eng.calls == 0


def test_logs_never_contain_extracted_values(client, caplog):
    caplog.set_level(logging.DEBUG)
    post(client, FakeEngine(GOOD), png())
    for secret in ("123456789012", "UTIB0001234", "Test Payee Name", "5,200"):
        assert secret not in caplog.text


def test_health_still_works_and_is_truthful(client):
    app.state.ocr_engine = None
    b = client.get("/ai/v1/health").json()
    assert b == {"status": "ok", "ocrEngine": None, "openCvVersion": None}
    app.state.ocr_engine = FakeEngine()
    b = client.get("/ai/v1/health").json()
    assert b["status"] == "ok" and b["ocrEngine"] == "fake-engine" and b["openCvVersion"]


# ---- frozen rules --------------------------------------------------------------------------------------
FROZEN = Path(__file__).resolve().parents[2] / "ocr-poc" / "m3_7_2" / "m372_rules.py"


@pytest.mark.skipif(not FROZEN.exists(), reason="frozen M3.7-2 source not present (e.g. inside the Docker build)")
def test_rules_are_identical_to_the_frozen_m3_7_2_source():
    import importlib.util

    spec = importlib.util.spec_from_file_location("frozen", FROZEN)
    m = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(m)
    assert m.CFG == rules.CFG and m.IFSC_RE.pattern == rules.IFSC_RE.pattern
    for fn in ("select_cheque_number", "strict_ifsc_candidates", "select_ifsc"):
        assert inspect.getsource(getattr(m, fn)) == inspect.getsource(getattr(rules, fn)), fn
