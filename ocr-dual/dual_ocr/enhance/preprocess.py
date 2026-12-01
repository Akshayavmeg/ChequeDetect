"""EXPERIMENTAL OpenCV preprocessing variants. The original image is never modified: every variant is a new array of the SAME size.

Variants: original | deskew | denoise | contrast | adaptive | combined (= deskew -> denoise -> contrast). Only deskew moves pixels, and it returns the affine
matrix pair so detections on the variant are mapped back to ORIGINAL image coordinates. Every variant is judged by an ink-retention guard: a variant that
loses the original's dark strokes (handwriting) is marked rejected and is not used. Adaptive thresholding is therefore reported but kept out of `combined`.
"""
import hashlib
from dataclasses import dataclass, field

import cv2
import numpy as np

VARIANTS = ("original", "deskew", "denoise", "contrast", "adaptive", "combined")
MIN_SKEW_DEG, MAX_SKEW_DEG = 0.3, 10.0   # below: noise; above: probably a rotated page, not skew (no 90-degree rotation is attempted)
MIN_INK_RETENTION = 0.70                 # share of the original's dark strokes that must still be dark in the variant
MIN_INK_FRACTION_RATIO = 0.50            # the variant must not have erased half of the ink


@dataclass
class Variant:
    name: str
    image: np.ndarray
    forward: np.ndarray = field(default_factory=lambda: np.eye(2, 3))  # original -> variant
    inverse: np.ndarray = field(default_factory=lambda: np.eye(2, 3))  # variant -> original
    skew_deg: float = 0.0
    ink_retention: float = 1.0
    rejected: bool = False
    reject_reason: str | None = None

    @property
    def sha256(self) -> str:
        return hashlib.sha256(np.ascontiguousarray(self.image).tobytes()).hexdigest()


def estimate_skew(img: np.ndarray) -> float:
    """Median angle (degrees, image coordinates: positive = the line slopes down to the right) of the long near-horizontal lines; 0.0 when there is no evidence."""
    gray = cv2.cvtColor(img, cv2.COLOR_BGR2GRAY)
    h, w = gray.shape
    lines = cv2.HoughLinesP(cv2.Canny(gray, 50, 150), 1, np.pi / 720, threshold=80, minLineLength=int(0.25 * w), maxLineGap=12)
    if lines is None:
        return 0.0
    a = [np.degrees(np.arctan2(y2 - y1, x2 - x1)) for x1, y1, x2, y2 in lines.reshape(-1, 4)]
    a = [x for x in a if abs(x) <= MAX_SKEW_DEG]
    return float(np.median(a)) if len(a) >= 3 else 0.0


def deskew(img: np.ndarray) -> Variant:
    h, w = img.shape[:2]
    ang = estimate_skew(img)
    if not (MIN_SKEW_DEG <= abs(ang) <= MAX_SKEW_DEG):
        return Variant("deskew", img.copy(), skew_deg=ang)  # identity: nothing to correct (or not safely correctable)
    m = cv2.getRotationMatrix2D((w / 2, h / 2), ang, 1.0)   # positive angle = counter-clockwise, which undoes a downward-right slope
    out = cv2.warpAffine(img, m, (w, h), flags=cv2.INTER_CUBIC, borderMode=cv2.BORDER_REPLICATE)
    return Variant("deskew", out, m, cv2.invertAffineTransform(m), ang)


def denoise(img: np.ndarray) -> np.ndarray:
    return cv2.bilateralFilter(img, 5, 25, 5)  # mild and edge-preserving: smooths scan grain without blurring pen strokes


def contrast(img: np.ndarray) -> np.ndarray:
    lab = cv2.cvtColor(img, cv2.COLOR_BGR2LAB)
    l, a, b = cv2.split(lab)
    l = cv2.createCLAHE(clipLimit=2.0, tileGridSize=(8, 8)).apply(l)  # local contrast on lightness only: colours are untouched
    return cv2.cvtColor(cv2.merge((l, a, b)), cv2.COLOR_LAB2BGR)


def adaptive(img: np.ndarray) -> np.ndarray:
    gray = cv2.cvtColor(img, cv2.COLOR_BGR2GRAY)
    block = max(15, (min(gray.shape) // 20) | 1)  # odd, scales with the image
    return cv2.cvtColor(cv2.adaptiveThreshold(gray, 255, cv2.ADAPTIVE_THRESH_GAUSSIAN_C, cv2.THRESH_BINARY, block, 10), cv2.COLOR_GRAY2BGR)


def _ink(img: np.ndarray) -> np.ndarray:
    gray = cv2.cvtColor(img, cv2.COLOR_BGR2GRAY)
    return cv2.threshold(gray, 0, 255, cv2.THRESH_BINARY_INV + cv2.THRESH_OTSU)[1] > 0


def ink_check(original: np.ndarray, v: Variant) -> None:
    """Fills v.ink_retention / rejected. The variant is compared with the original in ORIGINAL coordinates."""
    h, w = original.shape[:2]
    back = v.image if np.allclose(v.inverse, np.eye(2, 3)) else cv2.warpAffine(v.image, v.inverse, (w, h), flags=cv2.INTER_LINEAR, borderMode=cv2.BORDER_REPLICATE)
    io, iv = _ink(original), _ink(back)
    so = max(1, int(io.sum()))
    v.ink_retention = round(float((io & iv).sum()) / so, 3)
    if v.ink_retention < MIN_INK_RETENTION or iv.sum() < MIN_INK_FRACTION_RATIO * io.sum():
        v.rejected, v.reject_reason = True, "STROKE_LOSS_RISK"


def build_variants(img: np.ndarray, names: list[str]) -> list[Variant]:
    """The requested variants in request order ('original' always first). The input array is never written to."""
    names = ["original"] + [n for n in names if n != "original"]
    unknown = [n for n in names if n not in VARIANTS]
    if unknown:
        raise ValueError("INVALID_VARIANT")
    ds = None
    out = []
    for n in dict.fromkeys(names):
        if n == "original":
            v = Variant("original", img.copy())
        elif n == "deskew":
            v = ds = deskew(img)
        elif n == "denoise":
            v = Variant("denoise", denoise(img))
        elif n == "contrast":
            v = Variant("contrast", contrast(img))
        elif n == "adaptive":
            v = Variant("adaptive", adaptive(img))
        else:  # combined: deskew -> denoise -> contrast (no binarisation: that is the stroke-loss-prone step)
            d = ds or deskew(img)
            v = Variant("combined", contrast(denoise(d.image)), d.forward, d.inverse, d.skew_deg)
        ink_check(img, v)
        out.append(v)
    return out


def map_polygon_to_original(poly, inverse: np.ndarray) -> np.ndarray:
    p = np.asarray(poly, dtype=np.float32).reshape(-1, 1, 2)
    return cv2.transform(p, inverse).reshape(-1, 2)
