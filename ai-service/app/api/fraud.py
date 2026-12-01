import json
import logging
import threading

from fastapi import APIRouter, Depends, Form, HTTPException, UploadFile

from app.api.deps import require_internal_api_key
from app.config import settings
from app.fraud_detection import integrity
from app.fraud_detection.schemas import IntegrityResponse, SignatureAssessResponse
from app.ocr.documents import DocumentError, load_pages
from app.signature_analysis import region

router = APIRouter()
log = logging.getLogger("app.fraud")
_cpu = threading.Semaphore(1)  # image analysis is CPU-bound: one at a time (same policy as OCR)


def _read(file: UploadFile) -> bytes:
    return file.file.read(settings.ocr_max_file_bytes + 1)  # bounded: an oversized body is never fully buffered


def _boxes(raw: str) -> list[list[int]]:
    try:
        data = json.loads(raw)
        out = [[int(v) for v in b["bbox"]] for b in data if int(b.get("page", 1)) == 1]
        if len(out) > 5000 or any(len(b) != 4 for b in out):
            raise ValueError
        return out
    except Exception:
        raise HTTPException(status_code=400, detail="VALIDATION_FAILED") from None


@router.post("/fraud/integrity", response_model=IntegrityResponse, dependencies=[Depends(require_internal_api_key)])
def fraud_integrity(file: UploadFile) -> IntegrityResponse:
    data = _read(file)
    try:
        with _cpu:
            result = integrity.analyse(data)
    except DocumentError as e:
        log.info("integrity rejected code=%s", e.code)
        raise HTTPException(status_code=e.status, detail=e.code) from None
    except Exception as e:  # noqa: BLE001 - class name only
        log.error("integrity failed type=%s", type(e).__name__)
        raise HTTPException(status_code=500, detail="FRAUD_ANALYSIS_FAILED") from None
    log.info("integrity ok pages=%d facts=%d indicators=%d", result["pagesAnalysed"], len(result["facts"]), len(result["indicators"]))
    return IntegrityResponse(**result)


@router.post("/fraud/signature/assess", response_model=SignatureAssessResponse, dependencies=[Depends(require_internal_api_key)])
def fraud_signature_assess(file: UploadFile, boxes: str = Form(default="[]")) -> SignatureAssessResponse:
    data = _read(file)
    text_boxes = _boxes(boxes)
    try:
        pages, _ = load_pages(data)
        with _cpu:
            result = region.assess(pages[0], text_boxes)
    except DocumentError as e:
        log.info("signature assess rejected code=%s", e.code)
        raise HTTPException(status_code=e.status, detail=e.code) from None
    except Exception as e:  # noqa: BLE001
        log.error("signature assess failed type=%s", type(e).__name__)
        raise HTTPException(status_code=500, detail="FRAUD_ANALYSIS_FAILED") from None
    log.info("signature assess ok located=%s", result["located"])
    return SignatureAssessResponse(**result)
