import logging
import time
from pathlib import Path

import cv2
import numpy as np
from fastapi import APIRouter, Depends, Form, HTTPException, Request, UploadFile

from app.api.deps import require_internal_api_key
from app.config import settings
from app.signature_analysis.analyze import analyze
from app.signature_analysis.reference import ReferenceLibrary

router = APIRouter()
log = logging.getLogger("app.signature")
_HERE = Path(__file__).resolve().parents[1] / "signature_analysis"


def _state(request: Request):
    st = request.app.state
    if getattr(st, "sig_lib", None) is None:
        d = Path(settings.signature_dataset_dir)
        if not (d / "signatures").is_dir():
            raise HTTPException(status_code=503, detail="SIGNATURE_DATASET_UNAVAILABLE")
        st.sig_lib = ReferenceLibrary(d, _HERE / "data" / "reference_index.json")
        try:
            from app.signature_analysis.snn import Scorer  # lazy: torch loads only when the model is first needed
            st.sig_scorer = Scorer(_HERE / "models")
        except Exception as e:  # noqa: BLE001 - weights missing: the analysis still extracts and retrieves, but returns no score
            log.warning("signature model unavailable type=%s", type(e).__name__)
            st.sig_scorer = None
    return st.sig_lib, st.sig_scorer


@router.post("/signature/analyze", dependencies=[Depends(require_internal_api_key)])
def signature_analyze(request: Request, file: UploadFile, chequeNumber: str | None = Form(default=None), accountNumber: str | None = Form(default=None)) -> dict:
    lib, scorer = _state(request)
    data = file.file.read(settings.ocr_max_file_bytes + 1)
    if len(data) > settings.ocr_max_file_bytes:
        raise HTTPException(status_code=413, detail="FILE_TOO_LARGE")
    img = cv2.imdecode(np.frombuffer(data, np.uint8), cv2.IMREAD_COLOR)
    if img is None:
        raise HTTPException(status_code=422, detail="UNREADABLE_IMAGE")
    t0 = time.perf_counter()
    out = analyze(img, chequeNumber, accountNumber, lib, scorer)
    log.info("signature ok extraction=%s reference=%s comparison=%s ms=%d", out["extraction"]["status"], out["reference"]["status"], out["comparison"]["status"], int((time.perf_counter() - t0) * 1000))
    return out
