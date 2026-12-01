"""Response shapes for the M6 fraud-analysis endpoints (supersedes the unused M1 draft).

The AI service only measures. It returns facts, ordinal indicators with an explicit "comparedWith", quality measures and limitations.
It never returns a probability, a verdict, an approve/reject, and it never compares signatures (no reference data exists or is accepted).
"""
from typing import Literal

from pydantic import BaseModel

Strength = Literal["WEAK", "MODERATE", "STRONG"]


class Region(BaseModel):
    page: int
    bbox: list[int]  # [x0, y0, x1, y1] in pixels of the analysed page image


class Fact(BaseModel):
    code: str
    detail: dict[str, int | float | bool | str] = {}


class Indicator(BaseModel):
    code: str
    strength: Strength
    regions: list[Region]
    detail: dict[str, int | float | bool | str]


class IntegrityResponse(BaseModel):
    applicable: bool
    reasons: list[str]
    facts: list[Fact]
    indicators: list[Indicator]
    limitations: list[str]
    pagesAnalysed: int


class SignatureQuality(BaseModel):
    usable: bool
    flags: list[str]
    measures: dict[str, int | float]


class SignatureAssessResponse(BaseModel):
    located: bool
    region: Region | None
    locatorSupport: Literal["LOW", "MEDIUM", "HIGH"] | None
    quality: SignatureQuality | None
    comparisonPerformed: Literal[False] = False  # there is no comparison code path in M6
    limitations: list[str]
