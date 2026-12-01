import hashlib, io, logging, os, time
from contextlib import asynccontextmanager

from fastapi import Depends, FastAPI, Header, HTTPException, Request, UploadFile
from PIL import Image, UnidentifiedImageError

from field_detect.detector import CLASSES, FakeDetector

log = logging.getLogger("field_detect")
MAX_BYTES = int(os.environ.get("FIELD_DETECT_MAX_BYTES", 15 * 1024 * 1024))
NOTE = "Experimental field localisation. A field that is not listed was NOT detected; that is not proof it is absent."
Image.MAX_IMAGE_PIXELS = 60_000_000


def build_detector():
    """No real model exists yet, so by default NO detector is loaded and the service answers 503 FIELD_DETECT_MODEL_UNAVAILABLE. The fake is for tests only and needs two explicit settings."""
    if os.environ.get("FIELD_DETECT_DETECTOR") == "fake":
        if os.environ.get("FIELD_DETECT_ALLOW_FAKE", "false").lower() != "true": raise RuntimeError("the fake detector needs FIELD_DETECT_ALLOW_FAKE=true")
        return FakeDetector()
    if os.environ.get("FIELD_DETECT_MODEL_PATH"):  # a real, hash-pinned model (never present until one is trained, evaluated and approved)
        from field_detect.onnx_detector import OnnxDetector
        return OnnxDetector(os.environ["FIELD_DETECT_MODEL_PATH"], os.environ["FIELD_DETECT_MODEL_SHA256"], os.environ["FIELD_DETECT_CLASSES"].split(","))
    return None


@asynccontextmanager
async def lifespan(app: FastAPI):
    app.state.detector = build_detector()
    yield


app = FastAPI(title="field-detect (experimental)", lifespan=lifespan)


def key_ok(x_internal_api_key: str | None = Header(default=None)):
    expected = os.environ.get("INTERNAL_API_KEY", "")
    if not expected or x_internal_api_key != expected: raise HTTPException(status_code=401, detail="UNAUTHENTICATED")


@app.get("/health")
def health(request: Request):
    d = request.app.state.detector
    return {"status": "ok", "detectorLoaded": d is not None, "model": None if d is None else d.info.name, "experimental": True}


@app.post("/ai/v1/fields/detect", dependencies=[Depends(key_ok)])
def detect(file: UploadFile, request: Request):
    d = request.app.state.detector
    if d is None: raise HTTPException(status_code=503, detail="FIELD_DETECT_MODEL_UNAVAILABLE")
    data = file.file.read(MAX_BYTES + 1)
    if len(data) > MAX_BYTES: raise HTTPException(status_code=413, detail="FILE_TOO_LARGE")
    try:
        img = Image.open(io.BytesIO(data)); img.load(); img = img.convert("RGB")
    except (UnidentifiedImageError, OSError, Image.DecompressionBombError):
        raise HTTPException(status_code=415, detail="UNSUPPORTED_IMAGE") from None
    w, h = img.size; t = time.perf_counter()
    try: dets = d.detect(img, w, h)
    except Exception as e:  # noqa: BLE001 - class name only: never echo content
        log.error("detect failed type=%s", type(e).__name__); raise HTTPException(status_code=500, detail="FIELD_DETECT_FAILED") from None
    out = []
    for x in dets:
        if x.cls not in CLASSES: continue  # distractors / unknown classes are never exposed
        x0, y0, x1, y1 = max(0.0, x.bbox[0]), max(0.0, x.bbox[1]), min(float(w), x.bbox[2]), min(float(h), x.bbox[3])
        if x1 > x0 and y1 > y0 and 0.0 <= x.score <= 1.0: out.append({"class": x.cls, "score": round(float(x.score), 4), "bbox": [round(x0, 1), round(y0, 1), round(x1, 1), round(y1, 1)], "source": d.source})
    log.info("detect ok n=%d", len(out))  # counts only
    return {"schema": "FIELD_DETECT_V1", "imageSha256": hashlib.sha256(data).hexdigest(), "imageSize": {"width": w, "height": h}, "model": {"name": d.info.name, "sha256": d.info.sha256},
            "detections": out[:100], "processingMs": int((time.perf_counter() - t) * 1000), "note": NOTE}
