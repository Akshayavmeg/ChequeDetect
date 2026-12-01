"""EXPERIMENTAL enhancement module tests. Mock OCR outputs and invented generic strings only; images are plain numpy arrays (blank canvas, drawn rectangles/lines for geometry):
no cheque image and no ground truth are created or used."""
import hashlib
import io

import cv2
import numpy as np
import pytest
from fastapi.testclient import TestClient
from PIL import Image

from app.ocr.schemas import FieldResult, Fields
from dual_ocr.engine import DualEngine
from dual_ocr.enhance import payee, preprocess, ranking, tesseract
from dual_ocr.enhance.pipeline import run_enhance
from dual_ocr.main import app
from dual_ocr.schemas import ModelIdentity

KEY = {"X-Internal-Api-Key": "test-only-internal-api-key"}


def canvas(w=600, h=200, boxes=()):
    img = np.full((h, w, 3), 255, np.uint8)
    for x0, y0, x1, y1 in boxes:
        cv2.rectangle(img, (x0, y0), (x1, y1), (20, 20, 20), -1)
    return img


def line_img(deg, w=800, h=300):
    img = np.full((h, w, 3), 255, np.uint8)
    dy = int(np.tan(np.radians(deg)) * (w - 100))
    cv2.line(img, (50, 100), (w - 50, 100 + dy), (0, 0, 0), 3)
    cv2.line(img, (50, 180), (w - 50, 180 + dy), (0, 0, 0), 3)
    cv2.line(img, (50, 250), (w - 50, 250 + dy), (0, 0, 0), 3)
    return img


def sha(a): return hashlib.sha256(np.ascontiguousarray(a).tobytes()).hexdigest()


# ---------------- OpenCV variants: each one on its own ----------------
class TestPreprocess:
    def base(self): return canvas(boxes=[(20, 80, 70, 110), (90, 75, 380, 115), (400, 80, 520, 110)])

    @pytest.mark.parametrize("name", ["original", "deskew", "denoise", "contrast", "adaptive", "combined"])
    def test_every_variant_keeps_the_size_and_never_touches_the_original(self, name):
        img = self.base(); before = sha(img)
        v = preprocess.build_variants(img, [name])[-1]
        assert v.image.shape == img.shape and v.image.dtype == np.uint8
        assert sha(img) == before  # the input array is never written
        assert v.image is not img

    def test_denoise_changes_grain_but_not_geometry(self):
        img = self.base(); rng = np.random.default_rng(1)
        noisy = np.clip(img.astype(int) + rng.integers(-12, 12, img.shape), 0, 255).astype(np.uint8)
        d = preprocess.denoise(noisy)
        assert float(np.abs(d.astype(int) - img.astype(int)).mean()) < float(np.abs(noisy.astype(int) - img.astype(int)).mean())
        assert (cv2.cvtColor(d, cv2.COLOR_BGR2GRAY)[95, 200] < 60)  # the dark stroke is still dark

    def test_contrast_stretches_a_faint_image_without_changing_size(self):
        faint = np.clip(self.base().astype(float) * 0.2 + 190, 0, 255).astype(np.uint8)
        c = preprocess.contrast(faint)
        assert int(c.max() - c.min()) > int(faint.max() - faint.min())

    def test_adaptive_is_binary(self):
        a = preprocess.adaptive(self.base())
        assert set(np.unique(a)) <= {0, 255}

    @pytest.mark.parametrize("deg", [2.0, -3.0])
    def test_skew_is_estimated_and_corrected(self, deg):
        img = line_img(deg)
        assert abs(preprocess.estimate_skew(img) - deg) < 0.6
        v = preprocess.deskew(img)
        assert abs(preprocess.estimate_skew(v.image)) < 0.6 and v.image.shape == img.shape

    def test_no_skew_means_an_identity_variant(self):
        v = preprocess.deskew(line_img(0.0))
        assert np.allclose(v.forward, np.eye(2, 3)) and np.allclose(v.inverse, np.eye(2, 3))

    def test_a_large_angle_is_not_treated_as_skew(self):
        assert abs(preprocess.estimate_skew(line_img(25.0))) == 0.0  # outside the safe range: left alone, no 90-degree guessing

    def test_coordinates_map_back_to_the_original(self):
        v = preprocess.deskew(line_img(3.0))
        pts = np.array([[100.0, 100.0], [400.0, 150.0], [700.0, 80.0], [100.0, 250.0]], np.float32)
        in_variant = cv2.transform(pts.reshape(-1, 1, 2), v.forward).reshape(-1, 2)
        back = preprocess.map_polygon_to_original(in_variant, v.inverse)
        assert np.abs(back - pts).max() < 1e-3 and np.abs(in_variant - pts).max() > 1.0  # it did move, and it maps back exactly

    def test_combined_is_deskew_then_denoise_then_contrast_without_binarising(self):
        v = preprocess.build_variants(line_img(2.0), ["combined"])[-1]
        assert len(np.unique(v.image)) > 2 and not np.allclose(v.inverse, np.eye(2, 3))

    def test_a_variant_that_erases_the_strokes_is_rejected(self):
        img = self.base()
        v = preprocess.Variant("adaptive", np.full_like(img, 255))
        preprocess.ink_check(img, v)
        assert v.rejected and v.reject_reason == "STROKE_LOSS_RISK" and v.ink_retention < 0.1
        ok = preprocess.build_variants(img, ["contrast"])[-1]
        assert not ok.rejected and ok.ink_retention > 0.9

    def test_unknown_variant_is_refused_and_original_is_always_first(self):
        with pytest.raises(ValueError):
            preprocess.build_variants(self.base(), ["sharpen"])
        assert [v.name for v in preprocess.build_variants(self.base(), ["denoise"])] == ["original", "denoise"]


# ---------------- Tesseract fallback ----------------
def f(value, conf=0.95, status=None):
    return FieldResult(value=value, confidence=conf if value else None, status=status or ("DETECTED" if value else "NOT_FOUND"), verification="EVALUATED_RULE")


def fields(**kw):
    base = {n: f(None) for n in ("chequeNumber", "bankName", "ifsc", "accountNumber", "payeeName", "amountNumeric", "amountWords", "chequeDate")}
    base.update(kw)
    return Fields(**base)


class TestTesseractFallback:
    def test_no_condition_when_both_models_agree_with_high_confidence(self):
        a = fields(chequeNumber=f("123456"), ifsc=f("UTIB0001234"), bankName=f("AXIS BANK", None))
        assert tesseract.fallback_reasons(a, a) == {}

    def test_not_found_by_both_models(self):
        r = tesseract.fallback_reasons(fields(), fields())
        assert r == {"chequeNumber": ["NOT_FOUND_BY_BOTH_MODELS"], "ifsc": ["NOT_FOUND_BY_BOTH_MODELS"], "bankName": ["NOT_FOUND_BY_BOTH_MODELS"]}

    def test_one_model_finding_it_is_not_a_fallback_condition_if_confident(self):
        assert "chequeNumber" not in tesseract.fallback_reasons(fields(chequeNumber=f("123456")), fields())

    def test_models_disagree_and_low_confidence(self):
        r = tesseract.fallback_reasons(fields(chequeNumber=f("123456", 0.5)), fields(chequeNumber=f("123457", 0.6)))
        assert set(r["chequeNumber"]) == {"MODELS_DISAGREE", "LOW_CONFIDENCE_IN_ALL_MODELS"}

    def test_each_model_is_compared_with_the_fixed_threshold_not_with_the_other(self):
        r = tesseract.fallback_reasons(fields(ifsc=f("UTIB0001234", 0.50)), fields(ifsc=f("UTIB0001234", 0.99)))
        assert "ifsc" not in r  # one confident reading on its own scale is enough; values agree

    TSV = "level\tpage_num\tblock_num\tpar_num\tline_num\tword_num\tleft\ttop\twidth\theight\tconf\ttext\n" \
          "5\t1\t1\t1\t1\t1\t10\t20\t60\t12\t91.5\tUTIB0001234\n5\t1\t1\t1\t1\t2\t80\t20\t40\t12\t-1\t\n5\t1\t2\t1\t1\t1\t30\t170\t90\t14\t80\t123456\n"

    def test_tsv_parsing_keeps_only_real_words_with_the_engines_own_scale(self):
        ls = tesseract.parse_tsv(self.TSV)
        assert [(l["text"], l["confidence"]) for l in ls] == [("UTIB0001234", 0.915), ("123456", 0.8)]
        assert tesseract.parse_tsv(self.TSV, y_off=100)[0]["bbox"][1] == 120

    def test_fallback_runs_the_production_rules_and_keeps_raw_output_apart(self):
        calls = []
        HDR = self.TSV.splitlines()[0] + chr(10)
        def runner(args, data):
            calls.append(args)
            rows = self.TSV.splitlines()[1:]
            return HDR + chr(10).join(rows[:2] if '11' in args else rows[2:])  # page: the IFSC line; bottom band: the cheque number
        t = tesseract.TesseractEngine(runner=runner)
        t.version = lambda: "tesseract 5.3.0"
        out = tesseract.run_fallback(t, canvas(600, 200), {"ifsc": ["NOT_FOUND_BY_BOTH_MODELS"], "chequeNumber": ["NOT_FOUND_BY_BOTH_MODELS"]})
        assert out["invoked"] and out["engine"] == "tesseract" and out["version"] == "tesseract 5.3.0"
        assert out["fields"]["ifsc"]["value"] == "UTIB0001234" and out["fields"]["chequeNumber"]["value"] == "123456"
        assert len(out["raw"]) == 2 and "UTIB0001234" in out["raw"][0]["tsv"] and out["processingMs"] >= 0 and "not comparable" in out["confidenceScale"]
        assert len(calls) == 2


# ---------------- anchors and payee candidates ----------------
def L(text, bbox, model="v5", variant="original", conf=0.9):
    x0, y0, x1, y1 = bbox
    return dict(variant=variant, model=model, text=text, confidence=conf, bbox=list(bbox), polygon=[[x0, y0], [x1, y0], [x1, y1], [x0, y1]])


class TestAnchors:
    @pytest.mark.parametrize("text,pay,bearer,rest", [
        ("Pay", True, False, ""), ("PAY:", True, False, ""), ("or Bearer", False, True, ""), ("OR BEARER", False, True, ""), ("0r Bearcr", False, True, ""),
        ("Pay Test Name or Bearer", True, True, "Test Name"), ("या धारक को", False, True, ""), ("अदा करें", True, False, ""), ("Test Name", False, False, "Test Name"),
        ("Payal Rao", False, False, "Payal Rao"), ("Mr Border", False, False, "Mr Border"), ("Mr Beaver", False, False, "Mr Beaver"), ("Test Name or Bearcr", False, True, "Test Name")])
    def test_label_classification(self, text, pay, bearer, rest):
        c = payee.classify_label(text)
        assert (c["pay"], c["bearer"], c["remainder"]) == (pay, bearer, rest)

    def lines(self, with_pay=True, with_bearer=True):
        ls = [L("Test Name", (110, 80, 380, 120))]
        if with_pay: ls.append(L("Pay", (20, 85, 100, 115)))
        if with_bearer: ls.append(L("or Bearer", (400, 85, 520, 115)))
        return ls

    def test_both_anchors_define_the_region_between_them_on_the_same_row(self):
        a = payee.find_anchors(self.lines(), (600, 200))
        assert a["state"] == "BOTH_ANCHORS" and a["region"][0] == 100 and a["region"][2] == 400

    def test_pay_only_bearer_only_and_none(self):
        assert payee.find_anchors(self.lines(True, False), (600, 200))["state"] == "PAY_ONLY"
        assert payee.find_anchors(self.lines(False, True), (600, 200))["state"] == "BEARER_ONLY"
        n = payee.find_anchors(self.lines(False, False), (600, 200))
        assert n["state"] == "NONE" and n["pay"] is None and n["region"][1] == int(200 * 0.18)  # the English label is not required to exist

    def test_a_merged_line_is_an_anchor_state_of_its_own(self):
        a = payee.find_anchors([L("Pay Test Name or Bearer", (20, 80, 520, 120))], (600, 200))
        assert a["state"] == "MERGED_LINE"

    def test_the_regional_label_is_recognised_as_a_pay_anchor(self):
        assert payee.find_anchors([L("अदा करें", (20, 85, 100, 115))], (600, 200))["state"] == "PAY_ONLY"

    def test_exclusions_remove_printed_micro_oversized_amount_and_digit_lines(self):
        ref = 30
        assert "PRINTED_ANCHOR_LABEL" in payee.screen_line("or Bearer", (0, 0, 100, 30), ref)[1]
        assert "PRINTED_LEXICON_ONLY" in payee.screen_line("Rupees Only", (0, 0, 100, 30), ref)[1]
        assert "AMOUNT_WORDS_NEIGHBOUR" in payee.screen_line("Fifty Thousand", (0, 0, 100, 30), ref)[1]
        assert "DIGIT_LINE" in payee.screen_line("123456789", (0, 0, 100, 30), ref)[1]
        assert "MICROPRINT_SUSPECT" in payee.screen_line("Test Name", (0, 0, 100, 8), ref)[1]
        assert "OVERSIZED_TEXT_SUSPECT" in payee.screen_line("Test Name", (0, 0, 300, 120), ref)[1]
        assert payee.screen_line("Test Name", (0, 0, 100, 30), ref)[1] == []

    def test_candidates_keep_model_variant_confidence_and_original_coordinates(self):
        ls = self.lines() + [L("Test Name", (112, 82, 382, 122), "v6", "original", 0.7), L("Fifty Thousand Rupees", (110, 118, 380, 140)), L("BANKNAME MICRO", (110, 90, 200, 96))]
        a = payee.find_anchors([l for l in ls if l["variant"] == "original"], (600, 200))
        cands, excluded = payee.extract_candidates(ls, a)
        names = [c for c in cands if c["text"] == "Test Name"]
        assert {c["model"] for c in names} == {"v5", "v6"} and all(c["variant"] == "original" for c in names)
        assert {c["confidence"] for c in names} == {0.9, 0.7} and {tuple(c["bbox"]) for c in names} == {(110, 80, 380, 120), (112, 82, 382, 122)}
        assert not any("Rupees" in c["text"] for c in cands)
        assert {tuple(e["reasons"]) for e in excluded} >= {("AMOUNT_WORDS_NEIGHBOUR",), ("MICROPRINT_SUSPECT",)}

    def test_a_label_merged_with_the_name_is_stripped_and_flagged(self):
        a = payee.find_anchors([L("Pay Test Name or Bearer", (20, 80, 520, 120))], (600, 200))
        c, _ = payee.extract_candidates([L("Pay Test Name or Bearer", (20, 80, 520, 120))], a)
        assert c[0]["text"] == "Test Name" and c[0]["anchorStripped"]

    def test_split_boxes_on_one_row_are_joined_left_to_right_and_missing_input_is_safe(self):
        ls = [L("Name", (250, 80, 380, 120)), L("Test", (110, 80, 240, 120))] + [L("Pay", (20, 85, 100, 115)), L("or Bearer", (400, 85, 520, 115))]
        a = payee.find_anchors(ls, (600, 200))
        assert payee.extract_candidates(ls, a)[0][0]["text"] == "Test Name"
        assert payee.extract_candidates([], payee.find_anchors([], (600, 200))) == ([], [])


# ---------------- ranking ----------------
def cand(text, model="v5", variant="original", conf=0.9, bbox=(110, 80, 380, 120), lex=0, digits=0.0, stripped=False):
    return dict(variant=variant, model=model, text=text, confidence=conf, bbox=list(bbox), polygons=[], lexiconHits=lex, digitRatio=digits, anchorStripped=stripped, minLineHeight=40)


ANCH = dict(state="BOTH_ANCHORS", region=[100, 50, 400, 150], refHeight=30, pay=None, bearer=None, merged=[])


class TestRanking:
    def test_agreement_across_models_and_variants_gives_a_ranked_result(self):
        cs = [cand("Test Name", m, v) for m in ("v5", "v6") for v in ("original", "denoise")]
        r = ranking.rank(cs, ANCH, {"v5", "v6"}, ["original", "denoise"])
        assert r["decision"] == "RANKED" and r["reasons"] == [] and r["candidates"][0]["rank"] == 1
        c = r["candidates"][0]
        assert c["independentSupports"] == 4 and c["factors"]["modelAgreement"] == 1.0 and c["factors"]["variantConsistency"] == 1.0
        assert all(isinstance(x, str) for x in c["reasons"]) and "not a probability" in r["scoring"]["note"]

    def test_factors_that_cannot_be_assessed_are_named_and_weights_renormalised(self):
        r = ranking.rank([cand("Test Name", "v5")], ANCH, {"v5"}, ["original"])
        c = r["candidates"][0]
        assert set(c["factorsNotAssessed"]) == {"modelAgreement", "variantConsistency"} and 0 < c["rankingScore"] <= 1
        assert r["decision"] == "NEEDS_MANUAL_REVIEW" and "INSUFFICIENT_INDEPENDENT_SUPPORT" in r["reasons"]

    def test_confidence_is_only_a_within_model_rank_never_compared_across_engines(self):
        a = ranking.rank([cand("Aaa Bbb", "v5", conf=0.99), cand("Ccc Ddd", "v6", conf=0.10)], ANCH, {"v5", "v6"}, ["original"])
        b = ranking.rank([cand("Aaa Bbb", "v5", conf=0.99), cand("Ccc Ddd", "v6", conf=0.98)], ANCH, {"v5", "v6"}, ["original"])
        fa = {c["text"]: c["factors"]["modelConfidence"] for c in a["candidates"]}
        fb = {c["text"]: c["factors"]["modelConfidence"] for c in b["candidates"]}
        assert fa == fb == {"Aaa Bbb": 0.5, "Ccc Ddd": 0.5}  # one reading per model: neutral, whatever the raw numbers are

    def test_within_model_rank_orders_by_that_models_own_scores(self):
        r = ranking.rank([cand("Aaa Bbb", "v5", conf=0.4, bbox=(110, 80, 380, 120)), cand("Ccc Ddd", "v5", conf=0.9, bbox=(110, 82, 380, 122))], ANCH, {"v5"}, ["original"])
        f = {c["text"]: c["factors"]["modelConfidence"] for c in r["candidates"]}
        assert f["Ccc Ddd"] > f["Aaa Bbb"]

    def test_printed_text_contamination_is_penalised(self):
        clean = ranking.rank([cand("Test Name")], ANCH, {"v5"}, ["original"])["candidates"][0]
        dirty = ranking.rank([cand("Pay Test Name Bank", lex=2)], ANCH, {"v5"}, ["original"])["candidates"][0]
        assert dirty["rankingScore"] < clean["rankingScore"] and dirty["penalty"] >= 0.3 and any("contamination" in p for p in dirty["penalties"])

    def test_outside_the_region_is_an_invalid_region_penalty(self):
        r = ranking.rank([cand("Test Name", bbox=(500, 300, 590, 340))], ANCH, {"v5"}, ["original"])["candidates"][0]
        assert any("invalid region" in p for p in r["penalties"])

    def test_two_close_different_candidates_are_ambiguous(self):
        cs = [cand("Alpha Rao", m, v, bbox=(110, 80, 380, 120)) for m in ("v5", "v6") for v in ("original", "denoise")] + \
             [cand("Zeta Iyer", m, v, bbox=(110, 85, 380, 125)) for m in ("v5", "v6") for v in ("original", "denoise")]
        r = ranking.rank(cs, ANCH, {"v5", "v6"}, ["original", "denoise"])
        assert r["decision"] == "NEEDS_MANUAL_REVIEW" and "AMBIGUOUS_TOP_CANDIDATES" in r["reasons"] and len(r["candidates"]) == 2

    def test_no_candidates_no_anchor_and_below_threshold_need_manual_review(self):
        assert ranking.rank([], ANCH, {"v5", "v6"}, ["original"])["reasons"] == ["NO_CANDIDATES"]
        none = dict(ANCH, state="NONE")
        r = ranking.rank([cand("Test Name", m) for m in ("v5", "v6")], none, {"v5", "v6"}, ["original"])
        assert r["decision"] == "NEEDS_MANUAL_REVIEW" and "NO_ANCHOR_FOUND" in r["reasons"]
        low = ranking.rank([cand("x1", "v5", bbox=(500, 300, 520, 310), digits=0.5)], ANCH, {"v5"}, ["original"])
        assert "BELOW_EVIDENCE_THRESHOLD" in low["reasons"]

    def test_near_identical_texts_from_the_two_models_form_one_candidate_with_both_sources(self):
        r = ranking.rank([cand("Test Name", "v5"), cand("Test Nane", "v6")], ANCH, {"v5", "v6"}, ["original"])
        assert len(r["candidates"]) == 1 and r["candidates"][0]["factors"]["modelAgreement"] == 0.8
        assert {s["model"] for s in r["candidates"][0]["supports"]} == {"v5", "v6"} and {s["text"] for s in r["candidates"][0]["supports"]} == {"Test Name", "Test Nane"}


# ---------------- pipeline + API ----------------
IDS = {k: ModelIdentity(recogniser=r, recogniserSha256="a" * 64, detector="PP-OCRv5_mobile_det", detectorSha256="b" * 64, paddleocrVersion="3.7.0")
       for k, r in (("baseline", "PP-OCRv5_mobile_rec"), ("candidate", "PP-OCRv6_small_rec"))}


class FakeDet:
    def __init__(self, polys): self.polys, self.calls = polys, 0
    def predict(self, img, **kw): self.calls += 1; return iter([{"dt_polys": self.polys}])


class WidthRec:  # reads a crop by its width: 50 -> label, 290 -> name, 120 -> label
    def __init__(self, table): self.table = table
    def predict(self, crops): return [{"rec_text": self.table[min(self.table, key=lambda k: abs(k - c.shape[1]))], "rec_score": 0.9} for c in crops]


def box(x0, y0, x1, y1): return [[x0, y0], [x1, y0], [x1, y1], [x0, y1]]


def engine(v6_name="Test Nane"):
    polys = [box(20, 80, 70, 110), box(90, 75, 380, 115), box(400, 80, 520, 110)]
    return DualEngine(FakeDet(polys), WidthRec({50: "Pay", 290: "Test Name", 120: "or Bearer"}), WidthRec({50: "Pay", 290: v6_name, 120: "or Bearer"}), IDS)


def png(img):
    b = io.BytesIO(); Image.fromarray(cv2.cvtColor(img, cv2.COLOR_BGR2RGB)).save(b, "PNG"); return b.getvalue()


BASE = np.clip(canvas(boxes=[(20, 80, 70, 110), (90, 75, 380, 115), (400, 80, 520, 110)]).astype(int) + np.random.default_rng(3).integers(-6, 6, (200, 600, 3)), 0, 255).astype(np.uint8)  # mild scan grain


class FakeTess(tesseract.TesseractEngine):
    def __init__(self): super().__init__(runner=lambda a, d: "level\tpage_num\tblock_num\tpar_num\tline_num\tword_num\tleft\ttop\twidth\theight\tconf\ttext\n"); self.n = 0
    def version(self): return "tesseract 5.3.0"
    def tsv(self, img, psm): self.n += 1; return super().tsv(img, psm)


class TestPipeline:
    def test_original_only_is_the_default_and_ranks_the_name_between_the_anchors(self):
        e = engine(); t = FakeTess()
        r = run_enhance(e, t, png(BASE), ["original"], False)
        assert r["architecture"] == "ENHANCEMENT_V1" and [v["name"] for v in r["variants"]] == ["original"] and e.det.calls == 1  # one shared detection serves both recognisers
        p = r["payee"]
        assert p["anchors"]["state"] == "BOTH_ANCHORS" and p["candidates"][0]["text"] == "Test Name" and p["candidates"][0]["factors"]["modelAgreement"] >= 0.8
        assert {s["model"] for s in p["candidates"][0]["supports"]} == {"v5", "v6"}
        assert r["tesseract"] == dict(engine="tesseract", invoked=False, reasons=r["tesseract"]["reasons"], skipped="DISABLED_BY_REQUEST") and t.n == 0

    def test_raw_output_is_kept_per_model_and_variant_with_original_coordinates(self):
        r = run_enhance(engine(), FakeTess(), png(BASE), ["original"], False)
        src = {(s["variant"], s["model"]): s for s in r["sources"]}
        assert set(src) == {("original", "v5"), ("original", "v6")} and src[("original", "v5")]["lines"][1]["text"] == "Test Name" and src[("original", "v6")]["lines"][1]["text"] == "Test Nane"
        assert src[("original", "v5")]["lines"][1]["bbox"] == [90, 75, 380, 115]

    def test_variants_are_read_separately_and_an_unchanged_one_is_not_read_again(self):
        r = run_enhance(engine(), FakeTess(), png(BASE), ["original", "deskew", "denoise", "contrast"], False)
        names = {v["name"]: v for v in r["variants"]}
        assert names["deskew"]["used"] is False and "no change" in names["deskew"]["note"]
        assert names["denoise"]["used"] and names["contrast"]["used"]
        assert {(s["variant"], s["model"]) for s in r["sources"]} == {(v, m) for v in ("original", "denoise", "contrast") for m in ("v5", "v6")}
        assert r["payee"]["candidates"][0]["factors"]["variantConsistency"] == 1.0

    def test_a_stroke_destroying_variant_is_reported_but_not_read(self, monkeypatch):
        monkeypatch.setattr(preprocess, "adaptive", lambda img: np.full_like(img, 255))
        r = run_enhance(engine(), FakeTess(), png(BASE), ["adaptive"], False)
        v = {x["name"]: x for x in r["variants"]}["adaptive"]
        assert v["rejected"] and v["rejectReason"] == "STROKE_LOSS_RISK" and not v["used"] and all(s["variant"] == "original" for s in r["sources"])

    def test_tesseract_runs_only_on_a_fallback_condition_and_stays_separate(self):
        t = FakeTess()
        r = run_enhance(engine(), t, png(BASE), ["original"], True)  # the fake models read no cheque number / IFSC / bank: the condition is met
        tt = r["tesseract"]
        assert tt["invoked"] and tt["version"] == "tesseract 5.3.0" and set(tt["reasons"]) == {"chequeNumber", "ifsc", "bankName"} and t.n == 2
        assert "paddleFields" in r and "tesseract" not in r["paddleFields"]  # never merged into the PaddleOCR fields

    def test_tesseract_missing_is_reported_not_fatal(self):
        class Missing(FakeTess):
            def version(self): raise RuntimeError("TESSERACT_UNAVAILABLE")
        r = run_enhance(engine(), Missing(), png(BASE), ["original"], True)
        assert r["tesseract"]["invoked"] is False and r["tesseract"]["skipped"] == "TESSERACT_UNAVAILABLE" and r["payee"]["candidates"]

    def test_without_anchors_it_asks_for_manual_review_instead_of_guessing(self):
        e = engine(); e.det.polys = [box(90, 75, 380, 115)]
        r = run_enhance(e, FakeTess(), png(BASE), ["original"], False)
        assert r["payee"]["anchors"]["state"] == "NONE" and r["payee"]["decision"] == "NEEDS_MANUAL_REVIEW" and "NO_ANCHOR_FOUND" in r["payee"]["reasons"]

    def test_stored_variants_are_derived_files_and_the_original_is_never_written(self, tmp_path):
        r = run_enhance(engine(), FakeTess(), png(BASE), ["original", "denoise"], False, str(tmp_path))
        files = sorted(p.name for p in tmp_path.iterdir())
        assert files == [f"{r['imageSha256'][:16]}_denoise.png"] and {v["name"]: v["storedAs"] for v in r["variants"]}["original"] is None


class TestApi:
    def client(self, eng):
        app.state.engine = eng; app.state.tess = FakeTess()
        return TestClient(app)

    def test_requires_the_key_and_an_engine(self):
        assert self.client(engine()).post("/ai/v1/ocr/enhance", files={"file": ("x", png(BASE))}).status_code == 401
        assert self.client(None).post("/ai/v1/ocr/enhance", files={"file": ("x", png(BASE))}, headers=KEY).status_code == 503

    def test_ok_unknown_variant_and_bad_file(self):
        c = self.client(engine())
        r = c.post("/ai/v1/ocr/enhance", files={"file": ("x", png(BASE))}, data={"variants": "original,denoise", "tesseract": "false"}, headers=KEY)
        assert r.status_code == 200 and r.json()["payee"]["decision"] in ("RANKED", "NEEDS_MANUAL_REVIEW") and not any(k in r.json() for k in ("approve", "decision", "recommendation"))
        assert c.post("/ai/v1/ocr/enhance", files={"file": ("x", png(BASE))}, data={"variants": "sharpen"}, headers=KEY).status_code == 400
        assert c.post("/ai/v1/ocr/enhance", files={"file": ("x", b"junk")}, headers=KEY).status_code == 415
