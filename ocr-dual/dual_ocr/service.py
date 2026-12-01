import time

from app.ocr.extract import run_extraction
from dual_ocr.engine import DualEngine, RecogniserView, SharedDetections
import hybrid_ocr as H
from dual_ocr.schemas import DualOcrResponse, PageDetection, SharedDetection

ARCHITECTURE = "SHARED_V5_DETECTION"


def run_dual(engine: DualEngine, data: bytes) -> DualOcrResponse:
    """One detection per page, two independent extractions. The results are returned side by side and never merged or ranked."""
    t0 = time.perf_counter()
    with engine.lock:
        shared = SharedDetections(engine)
        baseline = run_extraction(RecogniserView(shared, "baseline"), data)
        candidate = run_extraction(RecogniserView(shared, "candidate"), data)
    assert baseline.imageSha256 == candidate.imageSha256 and baseline.pageCount == candidate.pageCount
    return DualOcrResponse(
        architecture=ARCHITECTURE,
        baseline=baseline,
        candidate=candidate,
        sharedDetection=SharedDetection(
            detector=engine.models["baseline"].detector, params=dict(H.DET_PARAMS),
            pages=[PageDetection(page=i, polygons=[p.tolist() for p in polys]) for i, polys in enumerate(shared.pages, 1)],
            detectionMs=int(shared.detection_s * 1000)),
        models=engine.models,
        processingMs=int((time.perf_counter() - t0) * 1000),
    )
