"""Detector port. The service only LOCATES fields (class, score, box in original pixels). It never reads text and never declares a field absent: a class with no detection is simply not in the list."""
from dataclasses import dataclass
from typing import Protocol

CLASSES = ["bank_name", "cheque_number", "date", "payee", "amount_figures", "amount_words", "ifsc", "account_number"]  # the 8 field classes; distractors are never returned, signature does not exist


@dataclass(frozen=True)
class Detection:
    cls: str
    score: float
    bbox: tuple[float, float, float, float]  # x0, y0, x1, y1 in ORIGINAL image pixels


@dataclass(frozen=True)
class ModelInfo:
    name: str
    sha256: str


class Detector(Protocol):
    info: ModelInfo
    source: str
    def detect(self, rgb, width: int, height: int) -> list[Detection]: ...


class FakeDetector:
    """TEST DOUBLE. Returns fixed, relative boxes so the integration path can be exercised. It looks at nothing in the image and proves NOTHING about detection ability; it is never loaded unless
    FIELD_DETECT_DETECTOR=fake AND FIELD_DETECT_ALLOW_FAKE=true, and every response says so."""
    info = ModelInfo("fake-test-detector", "0" * 64)
    source = "FAKE_TEST_DETECTOR"
    LAYOUT = {"date": (0.70, 0.05, 0.95, 0.12), "payee": (0.10, 0.28, 0.75, 0.38), "amount_figures": (0.72, 0.45, 0.95, 0.55), "ifsc": (0.05, 0.60, 0.30, 0.66), "account_number": (0.05, 0.68, 0.40, 0.76)}

    def __init__(self, omit: tuple[str, ...] = ()): self.omit = set(omit)

    def detect(self, rgb, width, height):
        return [Detection(c, 0.5, (x0 * width, y0 * height, x1 * width, y1 * height)) for c, (x0, y0, x1, y1) in self.LAYOUT.items() if c not in self.omit]
