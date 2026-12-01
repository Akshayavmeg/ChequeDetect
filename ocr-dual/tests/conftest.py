import os
import sys
from pathlib import Path

os.environ.setdefault("INTERNAL_API_KEY", "test-only-internal-api-key")
HERE = Path(__file__).resolve().parents[1]
# The same layout the Docker image builds: production extraction code from ai-service, hybrid_ocr from ocr-poc, then this package.
for p in (HERE.parent / "ocr-poc" / "scripts", HERE.parent / "ai-service", HERE):
    sys.path.insert(0, str(p))
