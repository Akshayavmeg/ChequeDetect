"""Input validation + page rendering. Trusts file bytes only (never the client's name or content type)."""
import io

import cv2
import numpy as np
from PIL import Image

from app.config import settings


class DocumentError(Exception):
    """Machine-readable code + HTTP status. Never carries file content."""

    def __init__(self, code: str, status: int):
        super().__init__(code)
        self.code, self.status = code, status


def sniff(data: bytes) -> str | None:
    if data[:3] == b"\xff\xd8\xff":
        return "jpeg"
    if data[:8] == b"\x89PNG\r\n\x1a\n":
        return "png"
    if data[:5] == b"%PDF-":
        return "pdf"
    return None


def _decode_image(data: bytes) -> np.ndarray:
    try:  # dimensions first (lazy header read) so a decompression bomb is refused before it is decoded
        w, h = Image.open(io.BytesIO(data)).size
    except Exception:
        raise DocumentError("UNREADABLE_FILE", 422) from None
    if w * h > settings.ocr_max_pixels or w < 16 or h < 16:
        raise DocumentError("UNACCEPTABLE_IMAGE_SIZE", 422)
    img = cv2.imdecode(np.frombuffer(data, np.uint8), cv2.IMREAD_COLOR)
    if img is None:
        raise DocumentError("UNREADABLE_FILE", 422)
    return img


def _render_pdf(data: bytes) -> tuple[list[np.ndarray], int]:
    import pypdfium2 as pdfium

    try:
        pdf = pdfium.PdfDocument(data)
        n = len(pdf)
    except Exception:
        raise DocumentError("UNREADABLE_FILE", 422) from None
    if n == 0:
        raise DocumentError("UNREADABLE_FILE", 422)
    if n > settings.ocr_max_pdf_pages:
        raise DocumentError("TOO_MANY_PAGES", 422)
    pages = []
    try:
        for i in range(n):
            page = pdf[i]
            w, h = page.get_size()  # points
            scale = settings.ocr_pdf_dpi / 72
            if w * h * scale * scale > settings.ocr_max_pixels:
                scale = (settings.ocr_max_pixels / (w * h)) ** 0.5
            rgb = np.array(page.render(scale=scale).to_pil().convert("RGB"))
            pages.append(np.ascontiguousarray(rgb[:, :, ::-1]))  # RGB -> BGR like cv2.imread
    except DocumentError:
        raise
    except Exception:
        raise DocumentError("UNREADABLE_FILE", 422) from None
    finally:
        pdf.close()
    return pages, n


def load_pages(data: bytes) -> tuple[list[np.ndarray], int]:
    """-> (BGR page images, page count)."""
    if not data:
        raise DocumentError("INVALID_FILE", 400)
    if len(data) > settings.ocr_max_file_bytes:
        raise DocumentError("FILE_TOO_LARGE", 413)
    kind = sniff(data)
    if kind is None:
        raise DocumentError("UNSUPPORTED_FILE_TYPE", 415)
    return _render_pdf(data) if kind == "pdf" else ([_decode_image(data)], 1)
