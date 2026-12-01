import logging
import os
from contextlib import asynccontextmanager

from fastapi import APIRouter, Depends, FastAPI, Form, HTTPException, Request, UploadFile

from app.api.deps import require_internal_api_key
from app.config import settings
from app.ocr.documents import DocumentError
from dual_ocr.engine import DualEngine, WeightsError
from dual_ocr.schemas import DualOcrResponse
from dual_ocr.enhance.pipeline import run_enhance
from dual_ocr.enhance.tesseract import TesseractEngine
from dual_ocr.service import run_dual

logging.basicConfig(level=logging.INFO, format="%(levelname)s %(name)s: %(message)s")
log = logging.getLogger("dual_ocr")
router = APIRouter()


@asynccontextmanager
async def lifespan(app: FastAPI):
    app.state.engine = None
    app.state.tess = TesseractEngine(os.environ.get("TESSERACT_BIN", "tesseract"))  # only invoked on request; availability is checked at use
    if os.environ.get("DUAL_OCR_PRELOAD", "false").lower() == "true":  # models load once here, never per request
        try:
            app.state.engine = DualEngine.load(os.environ.get("DUAL_OCR_V5_DIR", "/models/v5"), os.environ.get("DUAL_OCR_V6_DIR", "/models/v6"), settings.ocr_cpu_threads)
        except WeightsError as e:  # the folder/file name only: a refused or missing weight file leaves the service up but unavailable
            log.error("weights refused: %s", e)
        except Exception as e:  # noqa: BLE001
            log.error("dual engine failed to load: %s", type(e).__name__)
    yield


def get_engine(request: Request):
    if getattr(request.app.state, "engine", None) is None:
        raise HTTPException(status_code=503, detail="DUAL_OCR_ENGINE_UNAVAILABLE")
    return request.app.state.engine


@router.get("/health")
def health(request: Request):
    return {"status": "ok", "engineLoaded": getattr(request.app.state, "engine", None) is not None}


@router.post("/ocr/dual", response_model=DualOcrResponse, dependencies=[Depends(require_internal_api_key)])
def dual(file: UploadFile, engine=Depends(get_engine)) -> DualOcrResponse:
    data = file.file.read(settings.ocr_max_file_bytes + 1)
    try:
        r = run_dual(engine, data)
    except DocumentError as e:
        log.info("dual rejected code=%s", e.code)
        raise HTTPException(status_code=e.status, detail=e.code) from None
    except Exception as e:  # noqa: BLE001 - class name only: messages could echo content
        log.error("dual failed type=%s", type(e).__name__)
        raise HTTPException(status_code=500, detail="DUAL_OCR_FAILED") from None
    log.info("dual ok pages=%d regions=%d ms=%d", r.baseline.pageCount, len(r.baseline.regions), r.processingMs)  # metadata only
    return r


@router.post("/ocr/enhance", dependencies=[Depends(require_internal_api_key)])
def enhance(request: Request, file: UploadFile, variants: str = Form("original"), tesseract: str = Form("false"), engine=Depends(get_engine)) -> dict:
    """EXPERIMENTAL enhancement pipeline (see dual_ocr/enhance). Variants: comma list from original,deskew,denoise,contrast,adaptive,combined."""
    data = file.file.read(settings.ocr_max_file_bytes + 1)
    try:
        r = run_enhance(engine, request.app.state.tess, data, [v.strip() for v in variants.split(",") if v.strip()], tesseract.lower() == "true", os.environ.get("ENHANCE_VARIANT_DIR") or None)
    except DocumentError as e:
        log.info("enhance rejected code=%s", e.code)
        raise HTTPException(status_code=e.status, detail=e.code) from None
    except ValueError as e:  # INVALID_VARIANT
        raise HTTPException(status_code=400, detail=str(e)) from None
    except Exception as e:  # noqa: BLE001 - class name only: messages could echo content
        log.error("enhance failed type=%s", type(e).__name__)
        raise HTTPException(status_code=500, detail="ENHANCE_FAILED") from None
    log.info("enhance ok variants=%d candidates=%d decision=%s ms=%d", len(r["variants"]), len(r["payee"]["candidates"]), r["payee"]["decision"], r["processingMs"])  # metadata only
    return r


app = FastAPI(title="MassMutual experimental Dual-OCR", version="0.1.0", lifespan=lifespan)
app.include_router(router, prefix="/ai/v1")
