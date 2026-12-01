"""Response of POST /ai/v1/ocr/extract (docs/api-design.md §3.1).

OCR confidence is a text-recognition score only. It is NOT a fraud probability and is never combined with one here.
The service never approves or rejects: `manualReview` is a recommendation for the backend, which owns every decision.
"""
from typing import Literal

from pydantic import BaseModel

FieldStatus = Literal["DETECTED", "NOT_FOUND", "UNSUPPORTED"]
# EVALUATED_RULE: frozen, measured rule (cheque number, strict IFSC). PROXY_CONSISTENCY: bank from keyword + IFSC prefix.
# UNVERIFIED_HEURISTIC: simple pattern with NO ground truth or accuracy measurement - always needs a human check.
Verification = Literal["EVALUATED_RULE", "PROXY_CONSISTENCY", "UNVERIFIED_HEURISTIC"]


class FieldResult(BaseModel):
    value: str | None  # None whenever status != DETECTED; values are never invented
    confidence: float | None
    status: FieldStatus
    verification: Verification


class Fields(BaseModel):
    chequeNumber: FieldResult
    bankName: FieldResult
    ifsc: FieldResult
    accountNumber: FieldResult
    payeeName: FieldResult
    amountNumeric: FieldResult
    amountWords: FieldResult
    chequeDate: FieldResult


class Region(BaseModel):
    page: int
    text: str
    confidence: float
    bbox: list[int]  # [x0, y0, x1, y1] in pixels of the processed page image


class ManualReview(BaseModel):
    recommended: bool
    reasons: list[str]


class OcrExtractionResponse(BaseModel):
    engineUsed: str
    imageSha256: str  # of the received bytes; the backend checks it against what it stored
    pageCount: int
    selectedPage: int  # 1-based page the fields come from
    fields: Fields
    ocrConfidence: float | None  # mean line confidence on the selected page (None if no text)
    regions: list[Region]
    manualReview: ManualReview
    processingMs: int
