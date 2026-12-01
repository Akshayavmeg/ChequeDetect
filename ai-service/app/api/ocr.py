import logging
import time

from fastapi import APIRouter, Depends, HTTPException, Request, UploadFile

from app.api.deps import require_internal_api_key
from app.config import settings
from app.ocr.documents import DocumentError
from app.ocr.extract import run_extraction
from app.ocr.schemas import OcrExtractionResponse

router = APIRouter()
log = logging.getLogger("app.ocr")


def get_engine(request: Request):
    engine = getattr(request.app.state, "ocr_engine", None)
    if engine is None:
        raise HTTPException(status_code=503, detail="OCR_ENGINE_UNAVAILABLE")
    return engine


@router.post("/ocr/extract", response_model=OcrExtractionResponse, dependencies=[Depends(require_internal_api_key)])
def extract(file: UploadFile, engine=Depends(get_engine)) -> OcrExtractionResponse:
    # sync def: FastAPI runs it in its thread pool, so a slow OCR call never blocks /health
    data = file.file.read(settings.ocr_max_file_bytes + 1)  # bounded read: an oversized body is never fully buffered
    t0 = time.perf_counter()
    try:
        result = run_extraction(engine, data)
    except DocumentError as e:
        log.info("ocr rejected code=%s bytes=%d", e.code, len(data))
        raise HTTPException(status_code=e.status, detail=e.code) from None
    except Exception as e:  # noqa: BLE001 - class name only: messages could echo content
        log.error("ocr failed type=%s", type(e).__name__)
        raise HTTPException(status_code=500, detail="OCR_FAILED") from None
    # metadata only: never field values or text
    log.info("ocr ok pages=%d regions=%d review=%s ms=%d", result.pageCount, len(result.regions), result.manualReview.recommended, int((time.perf_counter() - t0) * 1000))
    return result
