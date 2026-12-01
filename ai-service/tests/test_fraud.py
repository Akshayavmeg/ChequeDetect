"""M6 AI-service tests. ONLY generic numeric arrays and tiny in-memory files are used (noise fields, flat arrays, simple strokes, a text chunk,
an EXIF tag, minimal PDF bytes). No cheque image - real, synthetic or derived - is read or created, and none of this claims cheque-detection accuracy."""
import io

import cv2
import numpy as np
import pytest
from fastapi.testclient import TestClient
from PIL import Image
from PIL.PngImagePlugin import PngInfo

from app.fraud_detection import integrity
from app.main import app
from app.signature_analysis import region

KEY = {"X-Internal-Api-Key": "test-only-internal-api-key"}
client = TestClient(app)


def noise_page(h=640, w=1024, sigma=3.0, seed=1):
    rng = np.random.default_rng(seed)
    g = np.clip(rng.normal(180, sigma, (h, w)), 0, 255)
    return np.stack([g, g, g], axis=2).astype(np.uint8)


def png(arr) -> bytes:
    ok, buf = cv2.imencode(".png", arr)
    assert ok
    return buf.tobytes()


def scribble(canvas, x0, y0, width=300, height=90, thickness=3):
    xs = np.arange(0, width, 4)
    pts = np.stack([x0 + xs, (y0 + height / 2 + (height / 2.2) * np.sin(xs / 14.0) * np.cos(xs / 53.0)).astype(int)], axis=1).astype(np.int32)
    cv2.polylines(canvas, [pts], False, (20, 20, 20), thickness, cv2.LINE_AA)
    return canvas


# ---------------- integrity: pixel check on generic noise fields ----------------
def test_a_patch_with_different_noise_is_reported_as_a_weak_indicator_with_a_stated_comparison():
    img = noise_page()
    rng = np.random.default_rng(7)
    patch = np.clip(rng.normal(180, 14.0, (160, 256)), 0, 255).astype(np.uint8)
    img[200:360, 320:576] = patch[:, :, None]
    ind, why = integrity.noise_inconsistency(img, page=1)
    assert why == [] and len(ind) == 1
    i = ind[0]
    assert i["code"] == "NOISE_LEVEL_INCONSISTENCY" and i["strength"] == "WEAK"  # capped while unevaluated
    x0, y0, x1, y1 = i["regions"][0]["bbox"]
    assert x0 < 576 and x1 > 320 and y0 < 360 and y1 > 200  # overlaps the patch
    assert i["detail"]["comparedWith"] == "flat background blocks of the same page"


def test_a_smoother_patch_is_found_too():
    img = noise_page()
    img[200:360, 320:576] = 180
    ind, _ = integrity.noise_inconsistency(img, page=1)
    assert len(ind) == 1


def test_uniform_noise_raises_nothing():
    for seed in range(5):
        ind, why = integrity.noise_inconsistency(noise_page(seed=seed), page=1)
        assert ind == [] and why == []


def test_noise_that_differs_over_most_of_the_page_is_not_reported_as_a_localised_region():
    rng = np.random.default_rng(3)
    g = np.clip(180 + rng.standard_normal((640, 1024)) * 3.0, 0, 255)
    g[:, 700:] = np.clip(180 + rng.standard_normal((640, 324)) * 12.0, 0, 255)  # ~30% of the page: global inhomogeneity
    ind, why = integrity.noise_inconsistency(np.stack([g, g, g], axis=2).astype(np.uint8), page=1)
    assert ind == [] and why == ["NOISE_NOT_LOCALISED"]


def test_a_smooth_noise_ramp_creates_no_false_region():
    rng = np.random.default_rng(3)
    sig = np.linspace(2, 30, 1024)[None, :]
    g = np.clip(180 + rng.standard_normal((640, 1024)) * sig, 0, 255).astype(np.uint8)
    ind, _ = integrity.noise_inconsistency(np.stack([g, g, g], axis=2), page=1)
    assert ind == []


def test_small_or_textureless_images_are_inapplicable_not_clean():
    assert integrity.noise_inconsistency(noise_page(100, 100), page=1) == ([], ["IMAGE_TOO_SMALL"])
    assert integrity.noise_inconsistency(np.full((600, 900, 3), 200, np.uint8), page=1) == ([], ["IMAGE_HAS_NO_TEXTURE"])
    out = integrity.analyse(png(np.full((600, 900, 3), 200, np.uint8)))
    assert out["applicable"] is False and out["indicators"] == []


def test_analyse_returns_limitations_and_never_a_probability():
    out = integrity.analyse(png(noise_page()))
    assert "UNCALIBRATED_THRESHOLDS" in out["limitations"] and "CLEAN_RESULT_IS_NOT_EVIDENCE_OF_AUTHENTICITY" in out["limitations"]
    assert set(out) == {"applicable", "reasons", "facts", "indicators", "limitations", "pagesAnalysed"}
    assert out["pagesAnalysed"] == 1


# ---------------- integrity: deterministic file-structure facts ----------------
def test_png_software_tag_is_a_fact_and_the_raw_string_is_not_returned():
    buf = io.BytesIO()
    info = PngInfo()
    info.add_text("Software", "Adobe Photoshop 25.1 (Windows)")
    Image.fromarray(noise_page(300, 400)).save(buf, "PNG", pnginfo=info)
    facts = integrity.structure_facts(buf.getvalue(), "png")
    assert [f["code"] for f in facts] == ["SOFTWARE_TAG_PRESENT", "EDITOR_SOFTWARE_TAG"]
    assert facts[1]["detail"] == {"editorFamily": "photoshop"}
    assert "Windows" not in str(facts) and "25.1" not in str(facts)


def test_jpeg_exif_software_tag_and_an_untagged_file():
    buf = io.BytesIO()
    exif = Image.Exif()
    exif[305] = "GIMP 2.10.34"
    Image.fromarray(noise_page(300, 400)).save(buf, "JPEG", exif=exif)
    assert [f["code"] for f in integrity.structure_facts(buf.getvalue(), "jpeg")] == ["SOFTWARE_TAG_PRESENT", "EDITOR_SOFTWARE_TAG"]
    plain = io.BytesIO()
    Image.fromarray(noise_page(300, 400)).save(plain, "PNG")
    assert integrity.structure_facts(plain.getvalue(), "png") == []
    other = io.BytesIO()
    info = PngInfo()
    info.add_text("Software", "Some Scanner Driver 3")
    Image.fromarray(noise_page(300, 400)).save(other, "PNG", pnginfo=info)
    assert [f["code"] for f in integrity.structure_facts(other.getvalue(), "png")] == ["SOFTWARE_TAG_PRESENT"]  # present, but not a listed editor


def test_pdf_revisions_and_producer():
    buf = io.BytesIO()
    Image.fromarray(noise_page(300, 400)).save(buf, "PDF")
    base = buf.getvalue()
    assert not any(f["code"] == "PDF_MULTIPLE_REVISIONS" for f in integrity.structure_facts(base, "pdf"))
    revised = base + b"\n1 0 obj<<>>endobj\ntrailer<< /Prev 1 >>\nstartxref\n0\n%%EOF\n"
    f = [x for x in integrity.structure_facts(revised, "pdf") if x["code"] == "PDF_MULTIPLE_REVISIONS"]
    assert f and f[0]["detail"]["revisions"] >= 2
    crafted = b"%PDF-1.4\n<< /Producer (Adobe Photoshop 25) >>\n%%EOF"
    assert [x["code"] for x in integrity.structure_facts(crafted, "pdf")] == ["SOFTWARE_TAG_PRESENT", "EDITOR_SOFTWARE_TAG"]


# ---------------- signature region: locate + quality ONLY ----------------
def page():
    return np.full((900, 1600, 3), 255, np.uint8)


def test_a_stroke_cluster_in_the_search_window_is_located_with_quality_measures():
    img = scribble(page(), 1100, 600)
    out = region.assess(img, [])
    assert out["located"] is True and out["comparisonPerformed"] is False
    x0, y0, x1, y1 = out["region"]["bbox"]
    assert x0 < 1400 and x1 > 1100 and y0 < 690 and y1 > 600
    q = out["quality"]
    assert q["usable"] is True and set(q["measures"]) == {"widthPx", "heightPx", "inkRatio", "sharpness", "lineShare"}
    assert "UNCALIBRATED_HEURISTICS" in out["limitations"] and "NO_SIGNATURE_COMPARISON_IN_THIS_RELEASE" in out["limitations"]


def test_nothing_resembling_a_comparison_is_returned():
    out = region.assess(scribble(page(), 1100, 600), [])
    text = str(out).lower()
    assert not any(w in text for w in ("similar", "match", "genuine", "forg", "score", "reference"))


def test_strokes_covered_by_a_text_box_are_masked_out():
    img = scribble(page(), 1100, 600)
    out = region.assess(img, [[1080, 580, 1420, 720]])
    assert out["located"] is False and out["region"] is None and out["quality"] is None


def test_a_long_ruled_line_alone_is_not_a_signature():
    img = page()
    cv2.line(img, (700, 700), (1550, 700), (0, 0, 0), 3)
    assert region.assess(img, [])["located"] is False


def test_an_empty_page_and_a_tiny_image_are_not_located():
    assert region.assess(page(), [])["located"] is False
    assert region.assess(np.full((100, 100, 3), 255, np.uint8), [])["located"] is False


def test_a_blurred_or_tiny_crop_is_flagged_unusable_not_rejected():
    blurred = cv2.GaussianBlur(scribble(page(), 1100, 600, thickness=5), (0, 0), 7)
    q = region.assess(blurred, [])
    if q["located"]:
        assert "BLURRY" in q["quality"]["flags"] and q["quality"]["usable"] is False
    small = region.assess(scribble(page(), 1100, 600, width=60, height=20, thickness=2), [])
    if small["located"]:
        assert "CROP_TOO_SMALL" in small["quality"]["flags"] and small["quality"]["usable"] is False


# ---------------- endpoints ----------------
def test_integrity_endpoint_contract_and_auth():
    r = client.post("/ai/v1/fraud/integrity", files={"file": ("x.png", png(noise_page()), "image/png")}, headers=KEY)
    assert r.status_code == 200
    body = r.json()
    assert set(body) == {"applicable", "reasons", "facts", "indicators", "limitations", "pagesAnalysed"}
    assert client.post("/ai/v1/fraud/integrity", files={"file": ("x.png", png(noise_page()), "image/png")}).status_code == 401
    assert client.post("/ai/v1/fraud/integrity", files={"file": ("x.txt", b"not an image", "text/plain")}, headers=KEY).status_code == 415


def test_signature_endpoint_contract_boxes_and_no_comparison_route():
    img = png(scribble(page(), 1100, 600))
    r = client.post("/ai/v1/fraud/signature/assess", files={"file": ("x.png", img, "image/png")}, data={"boxes": "[]"}, headers=KEY)
    assert r.status_code == 200 and r.json()["located"] is True and r.json()["comparisonPerformed"] is False
    masked = client.post("/ai/v1/fraud/signature/assess", files={"file": ("x.png", img, "image/png")}, data={"boxes": '[{"page":1,"bbox":[1080,580,1420,720]}]'}, headers=KEY)
    assert masked.json()["located"] is False
    bad = client.post("/ai/v1/fraud/signature/assess", files={"file": ("x.png", img, "image/png")}, data={"boxes": "not json"}, headers=KEY)
    assert bad.status_code == 400
    paths = [getattr(r_, "path", "") for r_ in app.routes]
    assert not any("compare" in p or "similar" in p or "fingerprint" in p for p in paths)  # no comparison, no near-duplicate endpoint


def test_responses_carry_no_verdict_or_probability_fields():
    r = client.post("/ai/v1/fraud/integrity", files={"file": ("x.png", png(noise_page()), "image/png")}, headers=KEY).text.lower()
    for w in ("probability", "fraud", "forged", "decision", "approve", "reject", "accuracy"):
        assert w not in r
