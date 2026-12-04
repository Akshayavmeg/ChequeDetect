"""Shared helpers: field normalisation, comparison, CER, Wilson interval. Engine-independent."""
from __future__ import annotations

import math
import re
from datetime import date

FIELDS = ["chequeNumber", "accountNumber", "routingNumber", "bankName", "payeeName", "amountNumeric", "amountWords", "chequeDate"]
DIGIT_FIELDS = {"chequeNumber", "accountNumber", "routingNumber"}
MONTHS = ["january", "february", "march", "april", "may", "june", "july", "august", "september", "october", "november", "december"]


def parse_date(s: str | None) -> str | None:
    """Parse MM/DD/YYYY or 'Month D, YYYY' (the two conventions in the dataset) to ISO, else None."""
    if not s:
        return None
    t = s.strip().lower()
    iso = re.fullmatch(r"(\d{4})-(\d{2})-(\d{2})", t)  # ground-truth form
    if iso:
        try:
            return date(int(iso.group(1)), int(iso.group(2)), int(iso.group(3))).isoformat()
        except ValueError:
            return None
    m = re.search(r"(\d{1,2})\s*[/\-.]\s*(\d{1,2})\s*[/\-.]\s*(\d{4})", t)
    try:
        if m:
            return date(int(m.group(3)), int(m.group(1)), int(m.group(2))).isoformat()
        m = re.search(r"([a-z]{3,9})\.?\s+(\d{1,2})\s*,?\s*(\d{4})", t)
        if m:
            for i, name in enumerate(MONTHS):
                if name.startswith(m.group(1)[:3]) and (len(m.group(1)) >= 3):
                    return date(int(m.group(3)), i + 1, int(m.group(2))).isoformat()
    except ValueError:
        return None
    return None


def norm_text(s: str) -> str:
    s = s.casefold().replace("-", " ").replace("&", " and ")
    s = re.sub(r"[^a-z0-9/ ]", "", s)
    return re.sub(r"\s+", " ", s).strip()


def norm_words(s: str) -> str:
    n = norm_text(s)
    return re.sub(r"\s*dollars?$", "", n).strip()


def normalise(field: str, value: str | None) -> str | None:
    """Canonical comparison form of a (truth or predicted) field value; None = no usable value."""
    if value is None or str(value).strip() == "":
        return None
    v = str(value)
    if field in DIGIT_FIELDS:
        d = re.sub(r"\D", "", v)
        return d or None
    if field == "amountNumeric":
        t = v.replace("$", "").replace(",", "").replace(" ", "")
        return t if re.fullmatch(r"\d+\.\d{2}", t) else None
    if field == "chequeDate":
        return parse_date(v)
    if field == "amountWords":
        return norm_words(v) or None
    return norm_text(v) or None


def levenshtein(a: str, b: str) -> int:
    if a == b:
        return 0
    prev = list(range(len(b) + 1))
    for i, ca in enumerate(a, 1):
        cur = [i]
        for j, cb in enumerate(b, 1):
            cur.append(min(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + (ca != cb)))
        prev = cur
    return prev[-1]


def cer(truth_norm: str, pred_text_norm: str) -> float:
    """Character error rate against the normalised truth. Predictions that could not be normalised count as 100%."""
    return min(1.0, levenshtein(truth_norm, pred_text_norm) / max(1, len(truth_norm)))


def raw_norm(field: str, value: str | None) -> str:
    """Looser normalisation used only for CER of values that failed strict parsing (keeps partial credit honest)."""
    if not value:
        return ""
    if field in DIGIT_FIELDS:
        return re.sub(r"\D", "", value)
    if field == "amountNumeric":
        return value.replace("$", "").replace(",", "").replace(" ", "")
    if field == "amountWords":
        return norm_words(value)
    if field == "chequeDate":
        return parse_date(value) or re.sub(r"\s+", "", value)
    return norm_text(value)


def wilson(k: int, n: int, z: float = 1.96) -> tuple[float, float]:
    if n == 0:
        return (0.0, 0.0)
    p = k / n
    d = 1 + z * z / n
    c = (p + z * z / (2 * n)) / d
    h = z * math.sqrt(p * (1 - p) / n + z * z / (4 * n * n)) / d
    return (max(0.0, c - h), min(1.0, c + h))


def percentile(xs: list[float], q: float) -> float:
    if not xs:
        return 0.0
    s = sorted(xs)
    k = (len(s) - 1) * q
    f, c = math.floor(k), math.ceil(k)
    return s[int(k)] if f == c else s[f] + (s[c] - s[f]) * (k - f)
