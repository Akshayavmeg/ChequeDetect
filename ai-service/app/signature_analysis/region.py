"""Module S (approved scope): locate the signature REGION and assess its image quality. Nothing else.

There is no comparison function, no reference-signature input and no similarity output anywhere in this service. The heuristics here
are UNCALIBRATED and UNEVALUATED; quality flags only tell a person whether the crop could be inspected, never whether a signature is genuine.
"""
import cv2
import numpy as np

SEARCH_X = (0.45, 0.98)   # search window as fractions of the page (lower-right area)
SEARCH_Y = (0.45, 0.97)
MIN_INK_PIXELS = 150
LIMITATIONS = ["UNCALIBRATED_HEURISTICS", "NO_EVALUATION_DATA", "LOCATION_IS_A_LAYOUT_GUESS", "NO_SIGNATURE_COMPARISON_IN_THIS_RELEASE"]


def assess(img_bgr: np.ndarray, boxes: list[list[int]]) -> dict:
    """boxes: OCR text boxes [x0, y0, x1, y1] on this page (masked out so printed/handwritten text is not mistaken for a signature)."""
    h, w = img_bgr.shape[:2]
    gray = cv2.cvtColor(img_bgr, cv2.COLOR_BGR2GRAY)
    base = {"comparisonPerformed": False, "limitations": LIMITATIONS}
    if min(h, w) < 200:
        return {**base, "located": False, "region": None, "locatorSupport": None, "quality": None}
    t, _binary = cv2.threshold(cv2.GaussianBlur(gray, (3, 3), 0), 0, 255, cv2.THRESH_BINARY_INV + cv2.THRESH_OTSU)
    ink = (gray < t).astype(np.uint8)
    for x0, y0, x1, y1 in boxes:  # mask recognised text
        ink[max(0, y0 - 4): min(h, y1 + 4), max(0, x0 - 4): min(w, x1 + 4)] = 0
    lines = cv2.morphologyEx(ink, cv2.MORPH_OPEN, cv2.getStructuringElement(cv2.MORPH_RECT, (max(40, w // 12), 1)))
    lines |= cv2.morphologyEx(ink, cv2.MORPH_OPEN, cv2.getStructuringElement(cv2.MORPH_RECT, (1, max(40, h // 12))))
    lines = cv2.dilate(lines, np.ones((3, 3), np.uint8))
    ink_nolines = ink & (1 - lines)
    window = np.zeros_like(ink)
    wx0, wx1, wy0, wy1 = int(SEARCH_X[0] * w), int(SEARCH_X[1] * w), int(SEARCH_Y[0] * h), int(SEARCH_Y[1] * h)
    window[wy0:wy1, wx0:wx1] = 1
    cand = ink_nolines & window
    joined = cv2.dilate(cand, cv2.getStructuringElement(cv2.MORPH_ELLIPSE, (25, 9)))
    n, labels, _stats, _ = cv2.connectedComponentsWithStats(joined, connectivity=8)
    best, best_px = 0, 0
    for i in range(1, n):
        px = int(cand[labels == i].sum())
        if px > best_px:
            best, best_px = i, px
    if best_px < MIN_INK_PIXELS:
        return {**base, "located": False, "region": None, "locatorSupport": None, "quality": None}
    mask = (labels == best) & (cand > 0)
    ys, xs = np.where(mask)
    x0, x1, y0, y1 = int(xs.min()), int(xs.max()) + 1, int(ys.min()), int(ys.max()) + 1
    bw, bh = x1 - x0, y1 - y0
    ink_ratio = best_px / float(bw * bh)
    crop = gray[y0:y1, x0:x1]
    blur = float(cv2.Laplacian(crop, cv2.CV_64F).var())
    line_px = int((ink[y0:y1, x0:x1] & lines[y0:y1, x0:x1]).sum())
    line_share = line_px / max(1, int(ink[y0:y1, x0:x1].sum()))
    flags = []
    if bw < 80 or bh < 30: flags.append("CROP_TOO_SMALL")
    if ink_ratio < 0.02: flags.append("LOW_INK")
    if ink_ratio > 0.5: flags.append("HEAVY_INK")
    if blur < 15.0: flags.append("BLURRY")
    if line_share > 0.3: flags.append("LINE_OVERLAP")
    if x0 <= wx0 + 2 or x1 >= wx1 - 2 or y0 <= wy0 + 2 or y1 >= wy1 - 2: flags.append("TOUCHES_SEARCH_WINDOW_EDGE")
    blocking = {"CROP_TOO_SMALL", "LOW_INK", "BLURRY", "LINE_OVERLAP"}
    score = sum([bw >= 0.08 * w, 0.04 <= ink_ratio <= 0.4, line_share < 0.1])
    return {
        **base,
        "located": True,
        "region": {"page": 1, "bbox": [x0, y0, x1, y1]},
        "locatorSupport": ["LOW", "LOW", "MEDIUM", "HIGH"][score],
        "quality": {
            "usable": not (blocking & set(flags)),
            "flags": flags,
            "measures": {"widthPx": bw, "heightPx": bh, "inkRatio": round(ink_ratio, 3), "sharpness": round(blur, 1), "lineShare": round(line_share, 3)},
        },
    }
