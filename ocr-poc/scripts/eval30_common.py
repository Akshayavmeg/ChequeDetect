"""Shared helpers for the one-time sealed-test (30 cheques) evaluation. New file; does not touch any frozen M3.7 file."""
import sys, types, json, hashlib
from pathlib import Path

def stub_settings():
    """The AI service's config module needs pydantic_settings (not in this image). Provide the same values it would have, only to import the
    PRODUCTION extractor/document loader unchanged."""
    m = types.ModuleType("app.config")
    class S: ocr_models_dir = "/base"; ocr_cpu_threads = 2; ocr_min_field_confidence = 0.90; ocr_deadline_s = 100.0; ocr_max_pixels = 40_000_000; ocr_max_pdf_pages = 5; ocr_pdf_dpi = 300; ocr_max_file_bytes = 10 * 1024 * 1024; ocr_preload = False
    m.settings = S(); sys.modules["app.config"] = m
    sys.path.insert(0, "/svc")

sha = lambda p: hashlib.sha256(Path(p).read_bytes()).hexdigest()
BODY_Y = (0.03, 0.60)   # fixed geometric rule (pre-registered): band holding the bank header, Pay, Rupees, amount and date lines (excludes the signature area and the bottom MICR band)
SYSTEMS = ["prod", "en_mobile", "server", "trocr"]
