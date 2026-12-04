"""Signature extraction from a cheque image with classical computer vision (OpenCV). No learned detector is used: none has been trained.

Strategy (a layout prior plus ink analysis, evaluated against hand-measured boxes in tests/test_signature_extract.py):
 1. deskew: estimate a small rotation from the long printed rules and correct it (perspective correction is NOT implemented: the supplied scans are flat);
 2. search window: the lower-right region where the drawer signs ("Please sign above");
 3. ink mask (Otsu); the barcode strip is removed as tall components touching the right edge; printed text lines (rows of many similar glyph-sized
    components, such as the printed name and "Please sign above") are removed;
 4. the largest cluster of remaining strokes (after joining nearby strokes) is the signature; its box gets a small margin;
 5. quality measures (size, ink ratio, sharpness, overlap with removed printed text) decide whether the crop is usable.
The original image array is never modified.
"""
from dataclasses import dataclass, field

import cv2
import numpy as np

SEARCH_X = (0.74, 0.999)
SEARCH_Y = (0.50, 0.93)
MARGIN = 10


@dataclass
class Extraction:
    status: str  # EXTRACTED | NOT_FOUND
    bbox: list[int] | None = None  # x0, y0, x1, y1 in the (deskewed) image
    crop_bgr: np.ndarray | None = None
    quality: dict = field(default_factory=dict)
    warnings: list[str] = field(default_factory=list)
    angle_deg: float = 0.0


def _deskew(img: np.ndarray) -> tuple[np.ndarray, float]:
    gray = cv2.cvtColor(img, cv2.COLOR_BGR2GRAY)
    edges = cv2.Canny(gray, 50, 150)
    lines = cv2.HoughLinesP(edges, 1, np.pi / 720, threshold=200, minLineLength=img.shape[1] // 3, maxLineGap=20)
    if lines is None:
        return img, 0.0
    segs = np.asarray(lines).reshape(-1, 4)  # shape differs between OpenCV versions
    angles = [a for a in (float(np.degrees(np.arctan2(y2 - y1, x2 - x1))) for x1, y1, x2, y2 in segs) if abs(a) < 5]
    if not angles:
        return img, 0.0
    a = float(np.median(angles))
    if abs(a) < 0.3:
        return img, 0.0
    h, w = img.shape[:2]
    m = cv2.getRotationMatrix2D((w / 2, h / 2), a, 1.0)
    return cv2.warpAffine(img, m, (w, h), flags=cv2.INTER_CUBIC, borderMode=cv2.BORDER_REPLICATE), a


def _printed_text_mask(ink: np.ndarray) -> np.ndarray:
    """Mask rows that look like printed text: >= 6 glyph-sized components of similar height on one baseline."""
    n, _lab, stats, cent = cv2.connectedComponentsWithStats(ink, connectivity=8)
    comps = [(i, stats[i], cent[i]) for i in range(1, n) if 12 <= stats[i][cv2.CC_STAT_HEIGHT] <= 48 and 3 <= stats[i][cv2.CC_STAT_WIDTH] <= 60 and stats[i][cv2.CC_STAT_AREA] >= 20]
    mask = np.zeros_like(ink)
    used = set()
    for i, s, c in sorted(comps, key=lambda t: t[2][1]):
        if i in used:
            continue
        row = [(j, sj, cj) for j, sj, cj in comps if abs(cj[1] - c[1]) <= 7 and j not in used]
        if len(row) < 6:
            continue
        hs = np.array([sj[cv2.CC_STAT_HEIGHT] for _, sj, _ in row], dtype=float)
        if hs.std() / max(1.0, hs.mean()) > 0.45:
            continue
        x0 = min(sj[cv2.CC_STAT_LEFT] for _, sj, _ in row); x1 = max(sj[cv2.CC_STAT_LEFT] + sj[cv2.CC_STAT_WIDTH] for _, sj, _ in row)
        y0 = min(sj[cv2.CC_STAT_TOP] for _, sj, _ in row); y1 = max(sj[cv2.CC_STAT_TOP] + sj[cv2.CC_STAT_HEIGHT] for _, sj, _ in row)
        mask[max(0, y0 - 3): y1 + 3, max(0, x0 - 3): x1 + 3] = 1
        used.update(j for j, _, _ in row)
    return mask


def extract_signature(img_bgr: np.ndarray) -> Extraction:
    h0, w0 = img_bgr.shape[:2]
    if min(h0, w0) < 200:
        return Extraction("NOT_FOUND", warnings=["IMAGE_TOO_SMALL"])
    img, angle = _deskew(img_bgr.copy())
    h, w = img.shape[:2]
    gray = cv2.cvtColor(img, cv2.COLOR_BGR2GRAY)
    x0w, x1w, y0w, y1w = int(SEARCH_X[0] * w), int(SEARCH_X[1] * w), int(SEARCH_Y[0] * h), int(SEARCH_Y[1] * h)
    win = gray[y0w:y1w, x0w:x1w]
    t, _ = cv2.threshold(cv2.GaussianBlur(win, (3, 3), 0), 0, 255, cv2.THRESH_BINARY_INV + cv2.THRESH_OTSU)
    blur = cv2.GaussianBlur(win, (3, 3), 0)
    thr = min(t * 0.9, float(np.median(win)) - 45.0)  # stricter than Otsu: faint guilloche / coloured backgrounds stay out
    ink = (blur < thr).astype(np.uint8)
    # barcode: a stack of short horizontal bars near the right edge. Columns that stay inked over a tall vertical extent form the barcode band and are removed.
    removed = np.zeros_like(ink)
    strip0 = int(ink.shape[1] * 0.80)
    merged = cv2.morphologyEx(ink[:, strip0:], cv2.MORPH_CLOSE, cv2.getStructuringElement(cv2.MORPH_RECT, (1, 25)))
    dense = merged.sum(axis=0) >= 0.13 * h
    if dense.any():
        cols = np.where(dense)[0]
        if cols.max() >= merged.shape[1] - 4 - int(0.03 * w) and (cols.max() - cols.min() + 1) <= 0.09 * w:
            removed[:, strip0 + max(0, cols.min() - 4): strip0 + cols.max() + 5] = 1
    # long thin rules (amount-box borders, underlines): thin runs of length >= w/10
    hl = cv2.morphologyEx(ink, cv2.MORPH_OPEN, cv2.getStructuringElement(cv2.MORPH_RECT, (max(60, w // 10), 1)))
    vl = cv2.morphologyEx(ink, cv2.MORPH_OPEN, cv2.getStructuringElement(cv2.MORPH_RECT, (1, max(60, h // 10))))
    removed |= cv2.dilate(hl | vl, np.ones((5, 5), np.uint8))
    text = _printed_text_mask(ink)
    removed |= cv2.dilate(text, np.ones((3, 3), np.uint8))
    removed = cv2.dilate(removed, np.ones((5, 5), np.uint8)) if removed.any() else removed
    cand = ink & (1 - removed)
    cand = cv2.morphologyEx(cand, cv2.MORPH_OPEN, np.ones((2, 2), np.uint8))
    joined = cv2.dilate(cand, cv2.getStructuringElement(cv2.MORPH_ELLIPSE, (31, 15)))
    n, lab, st, _c = cv2.connectedComponentsWithStats(joined, connectivity=8)
    best, best_px = 0, 0
    for i in range(1, n):
        px = int((cand[lab == i]).sum())
        if px > best_px:
            best, best_px = i, px
    if best_px < 200:
        return Extraction("NOT_FOUND", warnings=["NO_HANDWRITTEN_INK_FOUND"], angle_deg=angle)
    ys, xs = np.where((lab == best) & (cand > 0))
    bx0, bx1, by0, by1 = int(xs.min()) + x0w, int(xs.max()) + 1 + x0w, int(ys.min()) + y0w, int(ys.max()) + 1 + y0w
    x0, y0, x1, y1 = max(0, bx0 - MARGIN), max(0, by0 - MARGIN), min(w, bx1 + MARGIN), min(h, by1 + MARGIN)
    crop = img[y0:y1, x0:x1].copy()
    bw, bh = x1 - x0, y1 - y0
    ink_ratio = best_px / float(max(1, (bx1 - bx0) * (by1 - by0)))
    sharp = float(cv2.Laplacian(cv2.cvtColor(crop, cv2.COLOR_BGR2GRAY), cv2.CV_64F).var())
    removed_overlap = float(removed[max(0, by0 - y0w): by1 - y0w, max(0, bx0 - x0w): bx1 - x0w].mean()) if removed.size else 0.0
    warnings = []
    if bw < 90 or bh < 40: warnings.append("CROP_TOO_SMALL")
    if ink_ratio < 0.03: warnings.append("LOW_INK")
    if sharp < 20.0: warnings.append("BLURRY")
    if removed_overlap > 0.15: warnings.append("OVERLAPS_PRINTED_TEXT_OR_BARCODE")
    if bx0 <= x0w + 3 or by1 >= y1w - 3: warnings.append("TOUCHES_SEARCH_WINDOW_EDGE")
    if angle: warnings.append("DESKEWED")
    return Extraction("EXTRACTED", [x0, y0, x1, y1], crop, {"widthPx": bw, "heightPx": bh, "inkRatio": round(ink_ratio, 3), "sharpness": round(sharp, 1), "overlapShare": round(removed_overlap, 3)}, warnings, angle)


UNUSABLE = {"CROP_TOO_SMALL", "LOW_INK", "BLURRY"}


def usable(e: Extraction) -> bool:
    return e.status == "EXTRACTED" and not (UNUSABLE & set(e.warnings))
