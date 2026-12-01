"""Experimental dual recogniser engine: ONE PP-OCRv5 detection, TWO independent recognisers (R-B architecture of DUALOCR-2).

The detection and crop code is `hybrid_ocr.py` from ocr-poc (copied verbatim at image build; it is the code the evaluation used). The extraction rules are the
production modules `app.ocr.extract` / `app.ocr.rules` (copied unchanged). Weights are mounted read-only and must match the hashes pinned from the DUALOCR-2 manifest.
Nothing is downloaded, and the production PP-OCRv5 pipeline is not touched. The PP-OCRv6 detector is deliberately not used.
"""
import hashlib
import json
import threading
import time
from importlib import metadata
from pathlib import Path

import hybrid_ocr as H
import numpy as np

from app.ocr.engine import RawLine
from dual_ocr.schemas import ModelIdentity

PINNED = Path(__file__).with_name("pinned_models.json")
DET, REC5, REC6 = "PP-OCRv5_mobile_det", "PP-OCRv5_mobile_rec", "PP-OCRv6_small_rec"
BASELINE_NAME, CANDIDATE_NAME = "ppocrv5-mobile-rec-shared-detection", "ppocrv6-small-rec-shared-detection"


class WeightsError(Exception):
    """A weights folder is missing a file or differs from the pinned hash. Carries no content."""


def _sha(p: Path) -> str:
    h = hashlib.sha256()
    with open(p, "rb") as f:
        for b in iter(lambda: f.read(1 << 20), b""):
            h.update(b)
    return h.hexdigest()


def verify_weights(folder: Path, pinned: dict) -> str:
    """Check every pinned file of one model folder; -> combined hash (sha256 over 'file:hash' lines)."""
    lines = []
    for name, want in sorted(pinned.items()):
        p = folder / name
        if not p.is_file() or _sha(p) != want:
            raise WeightsError(f"{folder.name}/{name}")
        lines.append(f"{name}:{want}")
    return hashlib.sha256("\n".join(lines).encode()).hexdigest()


class DualEngine:
    def __init__(self, det, rec5, rec6, models: dict[str, ModelIdentity]):
        self.det, self.rec5, self.rec6, self.models = det, rec5, rec6, models
        self.lock = threading.Lock()  # one inference at a time: small CPU, and the Paddle objects are not shared safely

    @classmethod
    def load(cls, v5_dir: str, v6_dir: str, threads: int = 2, pinned_path: Path = PINNED) -> "DualEngine":
        pin = json.loads(pinned_path.read_text(encoding="utf-8"))
        det_h = verify_weights(Path(v5_dir) / DET, pin[DET])
        r5_h = verify_weights(Path(v5_dir) / REC5, pin[REC5])
        r6_h = verify_weights(Path(v6_dir) / REC6, pin[REC6])
        from paddleocr import TextDetection, TextRecognition  # heavy: imported only when loading real weights

        kw = dict(device="cpu", enable_mkldnn=False, cpu_threads=threads)  # as in the evaluation: oneDNN off, 2 threads
        det = TextDetection(model_name=DET, model_dir=str(Path(v5_dir) / DET), **kw)
        rec5 = TextRecognition(model_name=REC5, model_dir=str(Path(v5_dir) / REC5), **kw)
        rec6 = TextRecognition(model_name=REC6, model_dir=str(Path(v6_dir) / REC6), **kw)
        ver = metadata.version("paddleocr")
        models = {
            "baseline": ModelIdentity(recogniser=REC5, recogniserSha256=r5_h, detector=DET, detectorSha256=det_h, paddleocrVersion=ver),
            "candidate": ModelIdentity(recogniser=REC6, recogniserSha256=r6_h, detector=DET, detectorSha256=det_h, paddleocrVersion=ver,
                                       note=f"upstream commit {pin['PP-OCRv6_small_rec_commit']}; recogniser only, v5 detections"),
        }
        eng = cls(det, rec5, rec6, models)
        eng.detect(np.full((64, 256, 3), 255, np.uint8))  # warm-up so the first real request is not slow
        return eng

    def detect(self, img: np.ndarray):
        """The shared detection: -> (polygons in reading order, perspective crops). Same steps as HybridOCR.predict, up to the crops."""
        h, w = img.shape[:2]
        det = next(iter(self.det.predict(img, **H.DET_PARAMS)))
        polys = [p for p in (H.valid_polygon(q, w, h) for q in det.get("dt_polys", [])) if p is not None]
        polys = [polys[i] for i in (H.sort_reading_order(polys) if polys else [])]
        kept, crops = [], []
        for p in polys:
            try:
                c = H.crop_polygon(img, p)
            except Exception:  # noqa: BLE001 - cv2.error: the region is skipped, exactly as in the evaluation
                c = None
            if c is not None:
                kept.append(p)
                crops.append(c)
        return kept, crops

    @staticmethod
    def recognise(rec, crops) -> list[tuple[str, float]]:
        """Same batching order as the evaluation (by aspect ratio); results are returned in the crops' reading order."""
        order = sorted(range(len(crops)), key=lambda i: crops[i].shape[1] / crops[i].shape[0])
        out = {}
        for idx, r in zip(order, rec.predict([crops[i] for i in order]) if crops else []):
            out[idx] = (str(r["rec_text"]), float(r["rec_score"]))
        return [out.get(i, ("", 0.0)) for i in range(len(crops))]


class SharedDetections:
    """Detects each page image once; both recognisers read the same result (keyed by the pixel hash)."""

    def __init__(self, engine: DualEngine):
        self.engine, self._cache, self.pages, self.detection_s = engine, {}, [], 0.0

    def get(self, img: np.ndarray):
        key = hashlib.sha256(np.ascontiguousarray(img).tobytes()).digest()
        if key not in self._cache:
            t0 = time.perf_counter()
            self._cache[key] = self.engine.detect(img)
            self.detection_s += time.perf_counter() - t0
            self.pages.append(self._cache[key][0])
        return self._cache[key]


class RecogniserView:
    """Adapts one recogniser to the production `OcrEngine` protocol so app.ocr.extract.run_extraction runs unchanged on it."""

    def __init__(self, shared: SharedDetections, which: str):
        self.shared, self.which = shared, which
        self.name = BASELINE_NAME if which == "baseline" else CANDIDATE_NAME

    def recognise(self, image_bgr: np.ndarray) -> list[RawLine]:
        polys, crops = self.shared.get(image_bgr)
        e = self.shared.engine
        texts = e.recognise(e.rec5 if self.which == "baseline" else e.rec6, crops)
        return [RawLine(t, s, p.tolist()) for p, (t, s) in zip(polys, texts)]
