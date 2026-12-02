import logging
from contextlib import asynccontextmanager

from fastapi import FastAPI

from app.api import fraud, health, ocr, signature
from app.config import settings
from app.utils.errors import register_exception_handlers


logging.basicConfig(level=logging.INFO, format="%(levelname)s %(name)s: %(message)s")  # metadata-only log lines (see app/api/ocr.py)


@asynccontextmanager
async def lifespan(app: FastAPI):
    app.state.ocr_engine = None
    app.state.ocr_load_failed = False
    if settings.ocr_preload:  # models load once here, never per request
        from app.ocr.engine import load_engine

        app.state.ocr_engine = load_engine()
        app.state.ocr_load_failed = app.state.ocr_engine is None
    yield


app = FastAPI(title="MassMutual Cheque AI Service", version="0.3.0", lifespan=lifespan)

register_exception_handlers(app)

app.include_router(health.router, prefix="/ai/v1")
app.include_router(ocr.router, prefix="/ai/v1")
app.include_router(fraud.router, prefix="/ai/v1")
app.include_router(signature.router, prefix="/ai/v1")
