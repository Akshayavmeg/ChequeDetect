"""Standard PaddleOCR PP-OCRv5 mobile (the approved primary engine). CPU only, offline, loaded once per process.

Same configuration as the M3.7 'standard' run: detector oneDNN OFF (its nearest_interp ops crash Paddle's oneDNN path),
explicit cpu_threads. The hybrid pipeline is NOT used here (ocr-poc/scripts/hybrid_ocr.py is kept for later comparison).
"""
import logging
import threading
from dataclasses import dataclass
from typing import Protocol

import numpy as np

from app.config import settings

ENGINE_NAME = "paddleocr-ppocrv5-mobile-standard"
log = logging.getLogger("app.ocr.engine")


@dataclass
class RawLine:
    text: str
    conf: float
    poly: list[list[float]]


class OcrEngine(Protocol):
    name: str

    def recognise(self, image_bgr: np.ndarray) -> list[RawLine]: ...


class PaddleOcrEngine:
    name = ENGINE_NAME

    def __init__(self) -> None:
        from paddleocr import PaddleOCR  # heavy import, kept out of module import so tests/health never pay for it

        d = settings.ocr_models_dir
        self._ocr = PaddleOCR(
            text_detection_model_name="PP-OCRv5_mobile_det",
            text_recognition_model_name="PP-OCRv5_mobile_rec",
            text_detection_model_dir=f"{d}/PP-OCRv5_mobile_det",
            text_recognition_model_dir=f"{d}/PP-OCRv5_mobile_rec",
            use_doc_orientation_classify=False,
            use_doc_unwarping=False,
            use_textline_orientation=False,
            device="cpu",
            enable_mkldnn=False,
            cpu_threads=settings.ocr_cpu_threads,
        )
        self._lock = threading.Lock()  # one inference at a time: the model is not shared safely and the CPU is small
        self.recognise(np.full((64, 256, 3), 255, np.uint8))  # warm-up so the first real request is not slow

    def recognise(self, image_bgr: np.ndarray) -> list[RawLine]:
        with self._lock:
            r = self._ocr.predict(image_bgr)[0]
        return [
            RawLine(str(t), float(s), np.asarray(p).tolist())
            for t, s, p in zip(r["rec_texts"], r["rec_scores"], r["rec_polys"])
        ]


def load_engine() -> OcrEngine | None:
    """Load once at start-up. Logs only the exception class: failure leaves the service up but OCR unavailable (503)."""
    try:
        return PaddleOcrEngine()
    except Exception as e:  # noqa: BLE001
        log.error("OCR engine failed to load: %s", type(e).__name__)
        return None
