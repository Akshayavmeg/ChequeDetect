"""EXPERIMENTAL optional offline Tesseract fallback for PRINTED fields (cheque number, IFSC, bank). Its output is kept apart from PP-OCRv5 / PP-OCRv6 and is
never merged with them. It runs only when `fallback_reasons` finds a defined condition on the primary PaddleOCR result. No assumption is made that it is
better than PaddleOCR (and certainly not for handwriting): it is a second opinion for printed text, reported with its own engine name, version and scale."""
import re
import subprocess
import time

import cv2
import numpy as np

from app.config import settings
from app.ocr.extract import extract_fields

FALLBACK_FIELDS = ("chequeNumber", "ifsc", "bankName")
BOTTOM_BAND_Y = 0.78  # the printed cheque number sits in the bottom band (production rule band is y >= 0.80)


def fallback_reasons(f5, f6, min_conf: float | None = None) -> dict[str, list[str]]:
    """Defined fallback condition per field, from the two PaddleOCR results of the ORIGINAL image. Each model is compared with the fixed production
    threshold on its own scale; confidence values of different engines are never compared with each other."""
    th = settings.ocr_min_field_confidence if min_conf is None else min_conf
    out = {}
    for name in FALLBACK_FIELDS:
        a, b = getattr(f5, name), getattr(f6, name)
        det = [x for x in (a, b) if x.status == "DETECTED"]
        r = []
        if not det:
            r.append("NOT_FOUND_BY_BOTH_MODELS")
        else:
            if len(det) == 2 and a.value != b.value:
                r.append("MODELS_DISAGREE")
            confs = [x.confidence for x in det if x.confidence is not None]
            if confs and max(confs) < th:
                r.append("LOW_CONFIDENCE_IN_ALL_MODELS")
        if r:
            out[name] = r
    return out


def parse_tsv(tsv: str, x_off: int = 0, y_off: int = 0) -> list[dict]:
    """Tesseract TSV -> text lines {text, confidence (0-1, Tesseract's own word scale), bbox}. Word rows only (level 5) with a real confidence."""
    groups: dict[tuple, list] = {}
    for row in tsv.splitlines()[1:]:
        c = row.split("\t")
        if len(c) < 12 or c[0] != "5" or not c[11].strip():
            continue
        try:
            conf = float(c[10])
        except ValueError:
            continue
        if conf < 0:
            continue
        x, y, w, h = (int(c[i]) for i in (6, 7, 8, 9))
        groups.setdefault((c[2], c[3], c[4]), []).append((x + x_off, y + y_off, x + w + x_off, y + h + y_off, c[11].strip(), conf / 100.0))
    out = []
    for ws in groups.values():
        out.append(dict(text=" ".join(w[4] for w in ws), confidence=round(sum(w[5] for w in ws) / len(ws), 3),
                        bbox=[min(w[0] for w in ws), min(w[1] for w in ws), max(w[2] for w in ws), max(w[3] for w in ws)]))
    return sorted(out, key=lambda l: (l["bbox"][1], l["bbox"][0]))


class TesseractEngine:
    def __init__(self, binary: str = "tesseract", lang: str = "eng", timeout_s: int = 90, runner=None):
        self.binary, self.lang, self.timeout_s, self._runner = binary, lang, timeout_s, runner or self._run

    def _run(self, args: list[str], data: bytes) -> str:
        r = subprocess.run([self.binary, *args], input=data, capture_output=True, timeout=self.timeout_s, env={"OMP_THREAD_LIMIT": "1", "PATH": "/usr/bin:/usr/local/bin"})
        if r.returncode != 0:
            raise RuntimeError("TESSERACT_FAILED")
        return r.stdout.decode("utf-8", "replace")

    def version(self) -> str:
        try:
            r = subprocess.run([self.binary, "--version"], capture_output=True, timeout=10)
            return (r.stdout or r.stderr).decode("utf-8", "replace").splitlines()[0].strip()
        except Exception:  # noqa: BLE001
            raise RuntimeError("TESSERACT_UNAVAILABLE") from None

    def tsv(self, img: np.ndarray, psm: int) -> str:
        ok, png = cv2.imencode(".png", img)
        return self._runner(["stdin", "stdout", "-l", self.lang, "--psm", str(psm), "tsv"], png.tobytes())


def run_fallback(tess: TesseractEngine, img: np.ndarray, reasons: dict[str, list[str]]) -> dict:
    """Reads the page (sparse text) and the bottom band (cheque number), applies the SAME production field rules to those lines, and reports the
    fallback fields with Tesseract's own confidence scale. Raw TSV is returned for the audit trail."""
    t0 = time.perf_counter()
    h, w = img.shape[:2]
    y0 = int(h * BOTTOM_BAND_Y)
    page_tsv, band_tsv = tess.tsv(img, 11), tess.tsv(img[y0:], 6)
    lines = parse_tsv(page_tsv) + parse_tsv(band_tsv, y_off=y0)
    tuples = [(l["text"], l["confidence"], (l["bbox"][1] + l["bbox"][3]) / 2 / h, (l["bbox"][0] + l["bbox"][2]) / 2 / w) for l in lines]
    fields, _ = extract_fields(tuples)
    return dict(
        engine="tesseract", version=tess.version(), invoked=True, reasons=reasons,
        confidenceScale="Tesseract word confidence (0-1). Its own scale: not comparable with PP-OCRv5 or PP-OCRv6 confidence.",
        fields={n: getattr(fields, n).model_dump() for n in reasons}, lines=lines,
        raw=[dict(psm=11, region="page", tsv=page_tsv), dict(psm=6, region=f"bottom band y>={y0}", tsv=band_tsv)],
        processingMs=int((time.perf_counter() - t0) * 1000),
        note="Printed-field fallback only. Not assumed better than PaddleOCR; never used for handwriting; never merged with the PaddleOCR results.")
