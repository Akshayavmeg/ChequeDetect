"""Hybrid PaddleOCR pipeline (isolated PoC, not integrated anywhere).

  TextDetection   : enable_mkldnn=False  (the detector's nearest_interp ops crash Paddle 3.3.1's oneDNN path)
  TextRecognition : enable_mkldnn=True   (works, roughly 2x faster)

Mirrors the logic of PaddleOCR's own pipeline so outputs are comparable:
  detect -> sanitise polygons -> reading-order sort -> min-area-rect perspective crop (rot90 if h/w >= 1.5)
  -> recognise crops batched by aspect ratio -> map results back to the ORIGINAL detection polygons.

Never logs or raises recognised text. Errors are returned as an `error` code, not exceptions.
Limitations: upside-down (180 deg) text is not corrected (needs the textline-orientation model, not downloaded).
"""
from __future__ import annotations

import time
from dataclasses import dataclass, field

import cv2
import numpy as np

DET_MODEL, REC_MODEL = "PP-OCRv5_mobile_det", "PP-OCRv5_mobile_rec"
# Same values the standard PP-OCRv5 pipeline passes to the detector.
DET_PARAMS = dict(limit_side_len=64, limit_type="min", thresh=0.3, max_side_limit=4000, box_thresh=0.6, unclip_ratio=1.5)
MAX_PIXELS = 40_000_000  # refuse absurd inputs instead of exhausting memory


@dataclass
class Line:
    text: str
    score: float
    polygon: list[list[float]]  # original detector polygon, image pixel coordinates
    bbox: list[int]             # axis-aligned [x0, y0, x1, y1], clipped to the image


@dataclass
class OcrOutput:
    lines: list[Line] = field(default_factory=list)
    error: str | None = None            # machine-readable code only, never image content
    skipped: int = 0                    # detections dropped as invalid / unreadable crops
    timings_ms: dict = field(default_factory=dict)


def load_image(src) -> np.ndarray:
    """Path or ndarray -> BGR uint8 HxWx3. Raises ValueError with a code (no content) on bad input."""
    img = cv2.imread(str(src), cv2.IMREAD_COLOR) if isinstance(src, (str, bytes)) or hasattr(src, "__fspath__") else src
    if img is None or not isinstance(img, np.ndarray) or img.size == 0 or img.ndim not in (2, 3):
        raise ValueError("INVALID_IMAGE")
    if img.dtype != np.uint8:
        raise ValueError("UNSUPPORTED_DTYPE")
    if img.ndim == 2:
        img = cv2.cvtColor(img, cv2.COLOR_GRAY2BGR)
    elif img.shape[2] == 4:
        img = cv2.cvtColor(img, cv2.COLOR_BGRA2BGR)
    elif img.shape[2] != 3:
        raise ValueError("UNSUPPORTED_CHANNELS")
    if img.shape[0] < 2 or img.shape[1] < 2:
        raise ValueError("IMAGE_TOO_SMALL")
    if img.shape[0] * img.shape[1] > MAX_PIXELS:
        raise ValueError("IMAGE_TOO_LARGE")
    return np.ascontiguousarray(img)


def valid_polygon(poly, w: int, h: int) -> np.ndarray | None:
    """Return the polygon as float32 Nx2 if usable, else None. Does not alter coordinates."""
    try:
        p = np.asarray(poly, dtype=np.float64).reshape(-1, 2)
    except (ValueError, TypeError):
        return None
    if len(p) < 4 or not np.isfinite(p).all():
        return None
    # must overlap the image and have non-zero area
    if p[:, 0].max() < 0 or p[:, 1].max() < 0 or p[:, 0].min() > w or p[:, 1].min() > h:
        return None
    if cv2.contourArea(p.astype(np.float32)) < 1.0:
        return None
    return p.astype(np.float32)


def sort_reading_order(polys: list[np.ndarray], y_thresh: float = 10) -> list[int]:
    """Indices in reading order: group by vertical centre (within y_thresh px), then left to right.
    Same grouping rule as PaddleOCR's sort_boxes."""
    centres = [p.mean(axis=0) for p in polys]
    order = sorted(range(len(polys)), key=lambda i: centres[i][1])
    lines, cur, last_y = [], [], None
    for i in order:
        if last_y is None or abs(centres[i][1] - last_y) < y_thresh:
            cur.append(i)
        else:
            lines.append(cur); cur = [i]
        last_y = centres[i][1]
    if cur:
        lines.append(cur)
    return [i for ln in lines for i in sorted(ln, key=lambda j: centres[j][0])]


def crop_polygon(img: np.ndarray, poly: np.ndarray) -> np.ndarray | None:
    """Min-area-rect perspective crop (handles tilted text); tall crops are turned 90 deg like PaddleOCR does."""
    rect = cv2.minAreaRect(poly.astype(np.int32))
    pts = sorted(cv2.boxPoints(rect), key=lambda q: q[0])
    a, d = (0, 1) if pts[1][1] > pts[0][1] else (1, 0)
    b, c = (2, 3) if pts[3][1] > pts[2][1] else (3, 2)
    box = np.array([pts[a], pts[b], pts[c], pts[d]], dtype=np.float32)
    cw = int(max(np.linalg.norm(box[0] - box[1]), np.linalg.norm(box[2] - box[3])))
    ch = int(max(np.linalg.norm(box[0] - box[3]), np.linalg.norm(box[1] - box[2])))
    if cw < 2 or ch < 2:
        return None
    dst = np.float32([[0, 0], [cw, 0], [cw, ch], [0, ch]])
    out = cv2.warpPerspective(img, cv2.getPerspectiveTransform(box, dst), (cw, ch), borderMode=cv2.BORDER_REPLICATE, flags=cv2.INTER_CUBIC)
    if out.shape[0] / out.shape[1] >= 1.5:
        out = np.rot90(out)
    return np.ascontiguousarray(out) if out.size else None


class HybridOCR:
    def __init__(self, cpu_threads: int = 2, det_mkldnn: bool = False, rec_mkldnn: bool = True, min_score: float = 0.0):
        from paddleocr import TextDetection, TextRecognition  # imported lazily: heavy
        kw = {"cpu_threads": cpu_threads} if cpu_threads else {}
        self.det = TextDetection(model_name=DET_MODEL, device="cpu", enable_mkldnn=det_mkldnn, **kw)
        self.rec = TextRecognition(model_name=REC_MODEL, device="cpu", enable_mkldnn=rec_mkldnn, **kw)
        self.min_score = min_score

    def predict(self, src) -> OcrOutput:
        out, t = OcrOutput(), {}
        try:
            t0 = time.perf_counter(); img = load_image(src); h, w = img.shape[:2]
            t["load"] = time.perf_counter() - t0

            t0 = time.perf_counter()
            det = next(iter(self.det.predict(img, **DET_PARAMS)))
            t["det"] = time.perf_counter() - t0

            t0 = time.perf_counter()
            raw = list(det.get("dt_polys", []))
            polys = [p for p in (valid_polygon(q, w, h) for q in raw) if p is not None]
            out.skipped = len(raw) - len(polys)
            order = sort_reading_order(polys) if polys else []
            polys = [polys[i] for i in order]
            crops, kept = [], []
            for p in polys:
                try:
                    c = crop_polygon(img, p)
                except cv2.error:
                    c = None
                if c is None:
                    out.skipped += 1
                else:
                    crops.append(c); kept.append(p)
            t["crop"] = time.perf_counter() - t0
            if not crops:
                out.timings_ms = {k: round(v * 1000, 1) for k, v in t.items()}
                return out

            t0 = time.perf_counter()
            by_ratio = sorted(range(len(crops)), key=lambda i: crops[i].shape[1] / crops[i].shape[0])  # same batching order as PaddleOCR
            recs = {}
            for idx, r in zip(by_ratio, self.rec.predict([crops[i] for i in by_ratio])):
                recs[idx] = (str(r["rec_text"]), float(r["rec_score"]))
            t["rec"] = time.perf_counter() - t0

            for i, p in enumerate(kept):  # reading order preserved
                text, score = recs.get(i, ("", 0.0))
                if score < self.min_score:
                    continue
                x0, y0 = np.floor(p.min(0)).clip(0).astype(int); x1, y1 = np.ceil(p.max(0)).astype(int)
                out.lines.append(Line(text, score, p.tolist(), [int(x0), int(y0), int(min(x1, w)), int(min(y1, h))]))
        except ValueError as e:      # bad input: code only
            out.error = str(e)
        except Exception as e:       # inference failure: class name only, never content
            out.error = f"INFERENCE_ERROR:{type(e).__name__}"
        out.timings_ms = {k: round(v * 1000, 1) for k, v in t.items()}
        return out
