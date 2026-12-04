"""Signature image preprocessing for the Siamese network: a signature crop (BGR, any background colour) -> a fixed-size 'ink strength' image.

The coloured / guilloche background is suppressed by normalising against the local background, ink becomes high values on a zero background, and the strokes
are padded to a fixed aspect ratio (never stretched) and resized to H x W. Pure NumPy/OpenCV, deterministic.
"""
import cv2
import numpy as np

H, W = 48, 128


def ink_image(crop_bgr: np.ndarray) -> np.ndarray:
    gray = cv2.cvtColor(crop_bgr, cv2.COLOR_BGR2GRAY).astype(np.float32)
    k = max(15, (min(gray.shape) // 2) | 1)
    bg = cv2.medianBlur(np.clip(gray, 0, 255).astype(np.uint8), k if k % 2 else k + 1).astype(np.float32)  # local background estimate
    ink = np.clip(bg - gray, 0, None)  # darker than the local background = ink
    top = float(np.percentile(ink, 99.5))
    return np.clip(ink / top, 0.0, 1.0) if top > 1e-3 else np.zeros_like(ink)


def to_input(crop_bgr: np.ndarray) -> np.ndarray:
    """-> float32 array (1, H, W) in [0, 1], ink = high. Aspect ratio preserved (padded with background)."""
    ink = ink_image(crop_bgr)
    ys, xs = np.where(ink > 0.15)
    if len(xs) > 20:  # trim empty margins around the strokes
        ink = ink[ys.min(): ys.max() + 1, xs.min(): xs.max() + 1]
    h, w = ink.shape
    scale = min((H - 4) / h, (W - 8) / w)
    nh, nw = max(1, int(round(h * scale))), max(1, int(round(w * scale)))
    small = cv2.resize(ink, (nw, nh), interpolation=cv2.INTER_AREA)
    out = np.zeros((H, W), np.float32)
    y0, x0 = (H - nh) // 2, (W - nw) // 2
    out[y0: y0 + nh, x0: x0 + nw] = small
    return out[None]
