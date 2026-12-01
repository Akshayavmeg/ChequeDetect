"""Module T Phase A: deterministic file-structure facts and ONE experimental pixel check (block-noise consistency).

Only OpenCV, NumPy, Pillow and the standard library. Everything here is UNCALIBRATED and UNEVALUATED: no tampered or genuine cheque
data was used to choose the thresholds, so strength is capped at WEAK and the backend keeps the whole module disabled by default.
A clean result is not evidence of authenticity; an indicator is not evidence of tampering.
"""
import io
import re

import cv2
import numpy as np
from PIL import Image

from app.ocr.documents import load_pages, sniff

BLOCK = 32
MIN_SIDE = 256            # smaller images give no usable block statistics
MIN_FLAT_BLOCKS = 30
FLAT_RATIO = 5.0          # block-mean contrast beyond this many noise-sized steps counts as structure (strokes, printed edges)
Z_THRESHOLD = 4.0         # robust z-score of a block's noise level against the page's own flat blocks
MIN_REGION_BLOCKS = 6     # connected outlier blocks needed to report a region
MAX_OUTLIER_SHARE = 0.20  # more than this means global inhomogeneity, not a localised region
MAX_PAGES = 3
EDITORS = ("photoshop", "gimp", "paint.net", "pixelmator", "affinity photo", "krita", "inkscape", "illustrator", "canva")

LIMITATIONS = [
    "UNCALIBRATED_THRESHOLDS",
    "NO_EVALUATION_DATA",
    "PRINTED_PATTERNS_CAN_TRIGGER_FALSE_INDICATORS",
    "FORMAT_CONVERSION_CAN_ERASE_TRACES",
    "CLEAN_RESULT_IS_NOT_EVIDENCE_OF_AUTHENTICITY",
]


def _editor(tag: str) -> str | None:
    t = tag.lower()
    return next((e for e in EDITORS if e in t), None)


def _software_facts(tag: str | None) -> list[dict]:
    """A software tag is a FACT about the file. Only a fixed-list family name is returned, never the raw string."""
    if not tag:
        return []
    facts = [{"code": "SOFTWARE_TAG_PRESENT", "detail": {"present": True}}]
    fam = _editor(tag)
    if fam:
        facts.append({"code": "EDITOR_SOFTWARE_TAG", "detail": {"editorFamily": fam}})
    return facts


def structure_facts(data: bytes, kind: str) -> list[dict]:
    if kind == "pdf":
        facts = []
        revisions = data.count(b"%%EOF")
        if revisions > 1:
            facts.append({"code": "PDF_MULTIPLE_REVISIONS", "detail": {"revisions": revisions}})
        m = re.search(rb"/(?:Producer|Creator)\s*\(([^)]{1,200})\)", data)
        if m:
            facts += _software_facts(m.group(1).decode("latin-1"))
        return facts
    try:
        im = Image.open(io.BytesIO(data))
        tag = im.info.get("Software") or im.getexif().get(305)
        return _software_facts(str(tag) if tag else None)
    except Exception:
        return []


def noise_inconsistency(img_bgr: np.ndarray, page: int) -> tuple[list[dict], list[str]]:
    """-> (indicators, inapplicable reasons). Flags localised groups of blocks whose noise level differs from the page's own flat blocks."""
    h, w = img_bgr.shape[:2]
    if min(h, w) < MIN_SIDE:
        return [], ["IMAGE_TOO_SMALL"]
    gray = cv2.cvtColor(img_bgr, cv2.COLOR_BGR2GRAY).astype(np.float32)
    if float(gray.std()) < 1.0:
        return [], ["IMAGE_HAS_NO_TEXTURE"]
    residual = gray - cv2.GaussianBlur(gray, (0, 0), 1.5)
    bh, bw = h // BLOCK, w // BLOCK
    r = residual[: bh * BLOCK, : bw * BLOCK].reshape(bh, BLOCK, bw, BLOCK)
    sigma = r.std(axis=(1, 3))
    # "structure" of a block = how far its MEAN brightness is from the median of its neighbours' means, measured in units of what pixel noise of that
    # block's own level would explain (sigma / BLOCK). Strokes and printed edges move block means far beyond that; noise does not, so a noisy
    # region is not mistaken for structure and excluded from the check.
    means = gray[: bh * BLOCK, : bw * BLOCK].reshape(bh, BLOCK, bw, BLOCK).mean(axis=(1, 3)).astype(np.float32)
    structure = np.abs(means - cv2.medianBlur(means, 3)) / (np.maximum(sigma, 1.0) / BLOCK)
    flat = structure <= FLAT_RATIO  # background-like blocks only
    if int(flat.sum()) < MIN_FLAT_BLOCKS:
        return [], ["TOO_FEW_FLAT_BLOCKS"]
    base = float(np.median(sigma[flat]))
    mad = float(np.median(np.abs(sigma[flat] - base))) * 1.4826
    mad = max(mad, 0.05 * base, 1e-3)
    z = np.where(flat, (sigma - base) / mad, 0.0)
    outlier = (np.abs(z) >= Z_THRESHOLD) & flat
    if outlier.sum() / flat.sum() > MAX_OUTLIER_SHARE:
        return [], ["NOISE_NOT_LOCALISED"]
    n, labels, stats, _ = cv2.connectedComponentsWithStats(outlier.astype(np.uint8), connectivity=8)
    out = []
    for i in range(1, n):
        x, y, bw_, bh_, area = stats[i]
        if area < MIN_REGION_BLOCKS:
            continue
        peak = float(np.abs(z[labels == i]).max())
        out.append({
            "code": "NOISE_LEVEL_INCONSISTENCY",
            "strength": "WEAK",  # hard cap while unevaluated
            "regions": [{"page": page, "bbox": [int(x * BLOCK), int(y * BLOCK), int((x + bw_) * BLOCK), int((y + bh_) * BLOCK)]}],
            "detail": {"comparedWith": "flat background blocks of the same page", "blocks": int(area), "peakRobustZ": round(peak, 1), "zThreshold": Z_THRESHOLD},
        })
    return out, []


def analyse(data: bytes) -> dict:
    """Raises app.ocr.documents.DocumentError for unreadable/unsupported files (same limits as OCR)."""
    kind = sniff(data) or "unknown"
    pages, _count = load_pages(data)
    facts = structure_facts(data, kind)
    indicators, reasons, analysed = [], [], 0
    for i, img in enumerate(pages[:MAX_PAGES], 1):
        ind, why = noise_inconsistency(img, i)
        indicators += ind
        reasons += [f"PAGE{i}_{r}" for r in why]
        analysed += 1
    applicable = bool(analysed) and len(reasons) < analysed
    return {
        "applicable": applicable,
        "reasons": reasons,
        "facts": facts,
        "indicators": indicators[:20],
        "limitations": LIMITATIONS,
        "pagesAnalysed": analysed,
    }
