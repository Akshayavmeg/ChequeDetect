from fastapi import APIRouter, Request
from pydantic import BaseModel

router = APIRouter()


class HealthResponse(BaseModel):
    status: str
    ocrEngine: str | None
    openCvVersion: str | None


@router.get("/health", response_model=HealthResponse)
async def health(request: Request) -> HealthResponse:
    # Truthful: engine/OpenCV are reported only when the engine is actually loaded in this process.
    engine = getattr(request.app.state, "ocr_engine", None)
    if engine is None:
        failed = getattr(request.app.state, "ocr_load_failed", False)
        return HealthResponse(status="degraded" if failed else "ok", ocrEngine=None, openCvVersion=None)
    import cv2

    return HealthResponse(status="ok", ocrEngine=engine.name, openCvVersion=cv2.__version__)
