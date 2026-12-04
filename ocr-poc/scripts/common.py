import hashlib, os, time
from pathlib import Path
from PIL import Image, ImageDraw, ImageFont

DET, REC = "PP-OCRv5_mobile_det", "PP-OCRv5_mobile_rec"

def make_engine():
    from paddleocr import PaddleOCR
    return PaddleOCR(text_detection_model_name=DET, text_recognition_model_name=REC,
                     use_doc_orientation_classify=False, use_doc_unwarping=False,
                     use_textline_orientation=False, device="cpu", enable_mkldnn=False)

def generic_image(path: str):
    """Plain non-cheque test page: a generic sentence and digits. No cheque layout or data."""
    img = Image.new("RGB", (900, 220), "white")
    d = ImageDraw.Draw(img)
    f = ImageFont.load_default(size=40)
    d.text((30, 40), "The quick brown fox jumps over", font=f, fill="black")
    d.text((30, 120), "the lazy dog 0123456789", font=f, fill="black")
    img.save(path)

def sha256(p: Path) -> str:
    h = hashlib.sha256()
    with open(p, "rb") as f:
        for b in iter(lambda: f.read(1 << 20), b""):
            h.update(b)
    return h.hexdigest()

def manifest(root: Path):
    return [(str(p.relative_to(root)), p.stat().st_size, sha256(p)) for p in sorted(root.rglob("*")) if p.is_file()]
