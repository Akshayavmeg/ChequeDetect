"""Signature analysis pipeline: extract -> look up the reference(s) by account -> embed -> score -> verdict. Metadata only is logged; images never are."""
import base64
from datetime import datetime, timezone
from typing import TYPE_CHECKING

import cv2
import numpy as np

from app.signature_analysis.extract import Extraction, extract_signature, usable
from app.signature_analysis.preprocess import to_input
from app.signature_analysis.reference import ReferenceLibrary, normalise_number

if TYPE_CHECKING:  # torch is imported only where a model is actually loaded
    from app.signature_analysis.snn import Scorer

LIMITATIONS = [
    "The Signature Similarity Score is a model similarity score, not a probability that a signature is authentic.",
    "The reference is the signature of the same cheque (a record-level comparison), not an independent authorised specimen, so this does not verify the account holder's identity.",
    "The model was trained self-supervised on a small dataset and has not been evaluated on genuine/forged pairs. It is not production-ready.",
    "The result is a review flag only; it never approves or rejects a cheque and a mismatch is not proof of fraud.",
]


def _png_b64(img: np.ndarray, max_w: int = 600) -> str:
    h, w = img.shape[:2]
    if w > max_w:
        img = cv2.resize(img, (max_w, max(1, int(h * max_w / w))), interpolation=cv2.INTER_AREA)
    ok, buf = cv2.imencode(".png", img)
    return "data:image/png;base64," + base64.b64encode(buf.tobytes()).decode("ascii")


def analyze(image_bgr: np.ndarray, cheque_number: str | None, account_number: str | None, lib: ReferenceLibrary, scorer: "Scorer | None", extractor=extract_signature) -> dict:
    num = normalise_number(cheque_number)
    out: dict = {
        "analyzedAt": datetime.now(timezone.utc).isoformat(timespec="seconds"),
        "ocrChequeNumber": num, "ocrAccountNumber": normalise_number(account_number), "limitations": LIMITATIONS, "warnings": [],
        "model": {"name": "Siamese Neural Network", "version": scorer.card["version"] if scorer else None},
    }
    ext: Extraction = extractor(image_bgr)
    out["extraction"] = {"status": ext.status, "bbox": ext.bbox, "quality": ext.quality, "warnings": ext.warnings, "usable": usable(ext), "image": _png_b64(ext.crop_bgr) if ext.crop_bgr is not None else None}
    status, names = lib.lookup(cheque_number)
    rec = lib.records[names[0]] if status == "FOUND" else None
    out["reference"] = {"status": status, "chequeNumber": rec["chequeNumber"] if rec else None, "accountNumber": rec["accountNumber"] if rec else None, "count": len(names), "image": None, "specimen": None}
    out["comparison"] = {"status": "NOT_AVAILABLE", "similarityPercent": None, "similarity": None, "thresholds": None}
    ref = None
    if status == "FOUND":  # the reference is shown whether or not a trained model exists: a reviewer can still see both signatures
        ref = cv2.imread(str(lib.path(names[0])))
        if ref is None:
            out["reference"]["status"] = "NOT_FOUND"; out["warnings"].append("REFERENCE_UNREADABLE")
        else:
            out["reference"].update({"image": _png_b64(ref), "specimen": names[0]})
    if status != "FOUND":
        out["warnings"].append({"NOT_AVAILABLE": "NO_CHEQUE_NUMBER", "NOT_FOUND": "NO_REFERENCE_FOR_CHEQUE", "AMBIGUOUS": "AMBIGUOUS_REFERENCE"}[status])
    if scorer is None:
        out["warnings"].append("MODEL_UNAVAILABLE")
        return out
    out["comparison"]["thresholds"] = {"match": scorer.t_match, "mismatch": scorer.t_mismatch}
    if status != "FOUND":
        return out
    if ext.status != "EXTRACTED":
        out["warnings"].append("SIGNATURE_NOT_EXTRACTED")
        return out
    if ref is None:
        return out
    sim = scorer.similarity(scorer.embed(to_input(ext.crop_bgr)), scorer.embed(to_input(ref)))
    verdict = scorer.verdict(sim)
    if not usable(ext):
        verdict = "INCONCLUSIVE"; out["warnings"].append("POOR_QUALITY_SIGNATURE")
    if "OVERLAPS_PRINTED_TEXT_OR_BARCODE" in ext.warnings and verdict == "MATCH":
        verdict = "INCONCLUSIVE"; out["warnings"].append("CROP_OVERLAPS_PRINTED_TEXT")
    out["comparison"].update({"status": verdict, "similarity": round(sim, 4), "similarityPercent": round(scorer.percent(sim), 1)})
    return out
