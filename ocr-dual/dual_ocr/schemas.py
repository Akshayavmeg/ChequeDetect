"""Response of POST /ai/v1/ocr/dual. The two results are independent full extractions (the same shape as /ai/v1/ocr/extract); nothing is merged.

Both come from the SAME PP-OCRv5 detections (the R-B architecture of DUALOCR-2): only the recogniser differs. Confidence values are per-model text-recognition
scores: they are not comparable to each other, not a probability of being correct, and never a fraud signal. The service never decides anything.
"""
from pydantic import BaseModel

from app.ocr.schemas import OcrExtractionResponse


class ModelIdentity(BaseModel):
    recogniser: str            # e.g. PP-OCRv5_mobile_rec
    recogniserSha256: str      # combined hash of the verified weight files
    detector: str
    detectorSha256: str
    paddleocrVersion: str
    note: str | None = None    # e.g. the pinned upstream commit


class PageDetection(BaseModel):
    page: int
    polygons: list[list[list[float]]]  # detector polygons in image pixels, in reading order; region i of both results is polygon i


class SharedDetection(BaseModel):
    detector: str
    params: dict
    pages: list[PageDetection]
    detectionMs: int           # time spent detecting (paid once, shared by both recognisers)


class DualOcrResponse(BaseModel):
    architecture: str          # SHARED_V5_DETECTION
    baseline: OcrExtractionResponse
    candidate: OcrExtractionResponse
    sharedDetection: SharedDetection
    models: dict[str, ModelIdentity]  # keys: baseline, candidate
    processingMs: int
