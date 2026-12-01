"""EXPERIMENTAL enhancement pipeline orchestrator (preprocess variants -> shared PP-OCRv5 detection per variant -> PP-OCRv5 and PP-OCRv6 recognition -> optional Tesseract fallback
on printed fields -> anchor-based payee candidates -> transparent ranking). It returns everything it read, separately by model and variant, with coordinates mapped back to the
ORIGINAL image. It never merges outputs, never selects a value, and never writes the original image."""
import datetime as dt
import hashlib
import math
import time
from pathlib import Path

import cv2
import numpy as np

from app.ocr.documents import load_pages
from app.ocr.engine import RawLine
from app.ocr.extract import _page_lines, extract_fields
from dual_ocr.enhance import payee, preprocess, ranking, tesseract

ARCHITECTURE = "ENHANCEMENT_V1"


def bbox_of(p: np.ndarray, w: int, h: int) -> list[int]:
    return [max(0, int(math.floor(p[:, 0].min()))), max(0, int(math.floor(p[:, 1].min()))), min(w, int(math.ceil(p[:, 0].max()))), min(h, int(math.ceil(p[:, 1].max())))]


def run_enhance(engine, tess, data: bytes, variants: list[str], use_tesseract: bool, variant_dir: str | None = None) -> dict:
    t0 = time.perf_counter()
    pages, count = load_pages(data)
    img = pages[0]  # page 1 only (multi-page PDFs are reported via pageCount)
    h, w = img.shape[:2]
    img_sha = hashlib.sha256(data).hexdigest()
    vs = preprocess.build_variants(img, variants)  # ValueError('INVALID_VARIANT') for an unknown name
    orig_sha = vs[0].sha256
    var_report, lines_by_source, valid = [], [], []
    with engine.lock:
        for v in vs:
            rep = dict(name=v.name, sha256=v.sha256, skewAngleDeg=round(v.skew_deg, 2), inkRetention=v.ink_retention, rejected=v.rejected, rejectReason=v.reject_reason,
                       used=False, note=None, storedAs=None, width=w, height=h)
            if v.rejected:
                rep["note"] = "excluded: the variant lost too much of the original's dark strokes (handwriting risk)"
            elif v.name != "original" and v.sha256 == orig_sha:
                rep["note"] = "no change from the original (nothing to correct): not read again"
            else:
                if variant_dir and v.name != "original":  # derived images only; the original is never written
                    p = Path(variant_dir) / f"{img_sha[:16]}_{v.name}.png"
                    if cv2.imwrite(str(p), v.image):
                        rep["storedAs"] = p.name
                polys, crops = engine.detect(v.image)
                polys_o = [preprocess.map_polygon_to_original(p, v.inverse) for p in polys]  # back to original pixel coordinates
                for model, rec in (("v5", engine.rec5), ("v6", engine.rec6)):
                    texts = engine.recognise(rec, crops)
                    lines_by_source.append(dict(variant=v.name, model=model, lines=[dict(variant=v.name, model=model, text=t, confidence=round(s, 3), bbox=bbox_of(p, w, h), polygon=p.round(1).tolist())
                                                                                  for p, (t, s) in zip(polys_o, texts)]))
                rep["used"] = True
                valid.append(v.name)
            var_report.append(rep)

    orig = {s["model"]: s["lines"] for s in lines_by_source if s["variant"] == "original"}
    fields = {}
    for m in ("v5", "v6"):
        raw = [RawLine(l["text"], l["confidence"], l["polygon"]) for l in orig.get(m, [])]
        fields[m], _ = extract_fields(_page_lines(raw, w, h))
    reasons = tesseract.fallback_reasons(fields["v5"], fields["v6"])
    if not use_tesseract:
        tess_out = dict(engine="tesseract", invoked=False, reasons=reasons, skipped="DISABLED_BY_REQUEST")
    elif not reasons:
        tess_out = dict(engine="tesseract", invoked=False, reasons={}, skipped="NO_FALLBACK_CONDITION_MET")
    else:
        try:
            tess_out = tesseract.run_fallback(tess, img, reasons)
        except Exception as e:  # noqa: BLE001 - class name / code only
            tess_out = dict(engine="tesseract", invoked=False, reasons=reasons, skipped="TESSERACT_UNAVAILABLE" if str(e) == "TESSERACT_UNAVAILABLE" else f"TESSERACT_ERROR:{type(e).__name__}")
    if tess_out.get("invoked"):  # agreement is reported, never used to pick a value
        for n, f in tess_out["fields"].items():
            f["agreesWith"] = [m for m in ("v5", "v6") if f["status"] == "DETECTED" and getattr(fields[m], n).value == f["value"]]

    all_lines = [l for s in lines_by_source for l in s["lines"]]
    anchors = payee.find_anchors([l for l in all_lines if l["variant"] == "original"], (w, h))
    cands, excluded = payee.extract_candidates(all_lines, anchors)
    ranked = ranking.rank(cands, anchors, {s["model"] for s in lines_by_source}, valid)
    return dict(
        architecture=ARCHITECTURE, imageSha256=img_sha, pageCount=count, processedPage=1, imageSize=dict(width=w, height=h),
        generatedAt=dt.datetime.now(dt.timezone.utc).isoformat(), options=dict(variants=[v.name for v in vs], tesseract=use_tesseract),
        variants=var_report,
        sources=[dict(variant=s["variant"], model=s["model"], lineCount=len(s["lines"]), lines=s["lines"]) for s in lines_by_source],
        paddleFields={m: fields[m].model_dump() for m in fields},
        tesseract=tess_out,
        payee=dict(**ranked, anchors=anchors, excludedLines=excluded),
        models=dict(baseline=engine.models["baseline"].model_dump(), candidate=engine.models["candidate"].model_dump()),
        processingMs=int((time.perf_counter() - t0) * 1000))
