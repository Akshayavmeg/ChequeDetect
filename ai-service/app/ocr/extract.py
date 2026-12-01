"""OCR lines -> structured fields. Pure functions over (text, conf, poly) lines: no I/O, never logs text."""
import hashlib
import re
import time
from datetime import date

import numpy as np

from app.config import settings
from app.ocr import rules
from app.ocr.documents import DocumentError, load_pages
from app.ocr.engine import OcrEngine, RawLine
from app.ocr.schemas import FieldResult, Fields, ManualReview, OcrExtractionResponse, Region

_EV, _PX, _HE = "EVALUATED_RULE", "PROXY_CONSISTENCY", "UNVERIFIED_HEURISTIC"


def _missing(v, status="NOT_FOUND"):
    return FieldResult(value=None, confidence=None, status=status, verification=v)


def _found(value, conf, v):
    return FieldResult(value=value, confidence=None if conf is None else round(float(conf), 3), status="DETECTED", verification=v)


def _distinct_unique(cands):
    """cands: [(value, conf)] -> the single distinct value (highest confidence), or None when absent or ambiguous."""
    if len({c[0] for c in cands}) != 1:
        return None
    return max(cands, key=lambda c: c[1])


# ---- unverified heuristics: conservative on purpose (ambiguity -> NOT_FOUND). No ground truth exists for these fields. ----
def _date(lines):
    c = []
    for t, conf, y, _x in lines:
        d = re.sub(r"\D", "", t)
        if y < 0.5 and len(d) == 8:
            dd, mm, yy = int(d[:2]), int(d[2:4]), int(d[4:])
            try:
                date(yy, mm, dd)
            except ValueError:
                continue
            if 2000 <= yy <= 2100:
                c.append((f"{yy:04d}-{mm:02d}-{dd:02d}", conf))
    return _distinct_unique(c)


def _account(lines):
    c = [(m.group(), conf) for t, conf, y, _x in lines if y < 0.8 for m in re.finditer(r"\d{9,18}", re.sub(r"[ -]", "", t))]
    return _distinct_unique(c)


def _amount_numeric(lines):
    c = []
    for t, conf, y, _x in lines:
        if y >= 0.8:
            continue
        for m in re.finditer(r"(?:[₹]\s*)?(\d[\d,]*(?:\.\d{1,2})?)\s*(?:/-|/=)|[₹]\s*(\d[\d,]*(?:\.\d{1,2})?)", t):
            v = (m.group(1) or m.group(2)).replace(",", "")
            c.append((v, conf))
    return _distinct_unique(c)


_NUM_WORDS = set("one two three four five six seven eight nine ten eleven twelve thirteen fourteen fifteen sixteen seventeen eighteen nineteen twenty thirty forty fifty sixty seventy eighty ninety hundred thousand lakh lakhs crore".split())


def _amount_words(lines):
    parts = [(t.strip(), conf) for t, conf, y, _x in lines if y < 0.8 and sum(w in _NUM_WORDS for w in re.findall(r"[a-z]+", t.lower())) >= 1 and not re.search(r"\d", t)]
    if sum(w in _NUM_WORDS for t, _ in parts for w in re.findall(r"[a-z]+", t.lower())) < 2:
        return None
    return " ".join(t for t, _ in parts), min(c for _, c in parts)


def _payee(lines):
    for t, conf, y, x in lines:
        m = re.match(r"\s*pay\b[\s:.]*(.*)$", t, re.I)
        if not m:
            continue
        rest = re.sub(r"\b(or\s+bearer|or\s+order|bearer|order)\b", "", m.group(1), flags=re.I).strip(" .:-")
        if len(rest) >= 3:
            return rest, conf
        near = [l for l in lines if l[3] > x and abs(l[2] - y) < 0.04 and len(re.sub(r"\b(or\s+bearer|or\s+order)\b", "", l[0], flags=re.I).strip()) >= 3]
        if near:
            n = min(near, key=lambda l: l[3])
            return re.sub(r"\b(or\s+bearer|or\s+order)\b", "", n[0], flags=re.I).strip(" .:-"), n[1]
    return None


def extract_fields(lines):
    """lines: [(text, conf, y_frac, x_frac)] of ONE page -> (Fields, internal flags for the review rules)."""
    cn, cn_conf, n_cand = rules.select_cheque_number(lines)
    ifsc = rules.select_ifsc(lines)
    ifsc_distinct = len({c[0] for c in rules.strict_ifsc_candidates(lines)})
    bank = rules.predict_bank([l[0] for l in lines], ifsc[0] if ifsc else None)
    # bank is a proxy (keyword + IFSC prefix), so it carries no confidence number
    date_, acct = _date(lines), _account(lines)
    amt, words, payee = _amount_numeric(lines), _amount_words(lines), _payee(lines)
    f = Fields(
        chequeNumber=_found(cn, cn_conf, _EV) if cn else _missing(_EV),
        bankName=_found(bank, None, _PX) if bank else _missing(_PX, "UNSUPPORTED"),
        ifsc=_found(ifsc[0], ifsc[1], _EV) if ifsc else _missing(_EV),
        accountNumber=_found(*acct, _HE) if acct else _missing(_HE),
        payeeName=_found(*payee, _HE) if payee else _missing(_HE),
        amountNumeric=_found(*amt, _HE) if amt else _missing(_HE),
        amountWords=_found(*words, _HE) if words else _missing(_HE),
        chequeDate=_found(*date_, _HE) if date_ else _missing(_HE),
    )
    # the selected number is a 6-digit prefix of a longer digit run (never reconstructed, but worth a human look)
    k = rules.CFG["take_digits"]
    longer_run = bool(cn) and any(l[2] >= rules.CFG["band_y_min"] and any(m.group()[:k] == cn and len(m.group()) > k for m in re.finditer(r"\d+", l[0])) for l in lines)
    return f, dict(ifsc_distinct=ifsc_distinct, longer_run=longer_run)


def review_reasons(f: Fields, flags: dict, n_lines: int, page_count: int) -> list[str]:
    r, th = [], settings.ocr_min_field_confidence
    if n_lines == 0:
        return ["NO_TEXT_DETECTED"]
    if f.chequeNumber.status != "DETECTED":
        r.append("CHEQUE_NUMBER_NOT_FOUND")
    elif f.chequeNumber.confidence < th:
        r.append("CHEQUE_NUMBER_LOW_CONFIDENCE")
    if flags["longer_run"]:
        r.append("CHEQUE_NUMBER_FROM_LONGER_DIGIT_RUN")
    if f.ifsc.status != "DETECTED":
        r.append("IFSC_NOT_FOUND")
    elif f.ifsc.confidence < th:
        r.append("IFSC_LOW_CONFIDENCE")
    if flags["ifsc_distinct"] > 1:
        r.append("IFSC_MULTIPLE_CANDIDATES")
    if f.bankName.status != "DETECTED":
        r.append("BANK_UNKNOWN_OR_UNSUPPORTED")  # the cheque-number rule was only evaluated on the four supported layouts
    elif f.bankName.value == "CANARA BANK":
        r.append("CANARA_CHEQUE_NUMBER_UNRELIABLE")  # measured 4/10 on IDRBT Canara cheques (number often absent from OCR output)
    for name, code in (("payeeName", "PAYEE_NOT_DETECTED"), ("amountNumeric", "AMOUNT_NOT_DETECTED"), ("amountWords", "AMOUNT_WORDS_NOT_DETECTED"), ("chequeDate", "DATE_NOT_DETECTED")):
        if getattr(f, name).status != "DETECTED":
            r.append(code)
    if page_count > 1:
        r.append("MULTI_PAGE_DOCUMENT")
    return r


def _page_lines(raw: list[RawLine], w: int, h: int):
    out = []
    for l in raw:
        p = np.asarray(l.poly, dtype=float).reshape(-1, 2)
        out.append((l.text, l.conf, float(p[:, 1].mean()) / h, float(p[:, 0].mean()) / w))
    return out


def run_extraction(engine: OcrEngine, data: bytes) -> OcrExtractionResponse:
    t0 = time.perf_counter()
    pages, count = load_pages(data)
    done = []  # (page_no, raw lines, w, h, fields, flags)
    for i, img in enumerate(pages, 1):
        if done and time.perf_counter() - t0 > settings.ocr_deadline_s:
            raise DocumentError("OCR_TIMEOUT", 504)
        raw = engine.recognise(img)
        h, w = img.shape[:2]
        f, flags = extract_fields(_page_lines(raw, w, h))
        done.append((i, raw, w, h, f, flags))
    # selected page: first with a cheque number, else first with an IFSC, else the first page
    sel = next((d for d in done if d[4].chequeNumber.status == "DETECTED"), None) or next((d for d in done if d[4].ifsc.status == "DETECTED"), None) or done[0]
    page_no, raw, w, h, f, flags = sel
    reasons = review_reasons(f, flags, len(raw), count)
    regions = []
    for l in raw:
        p = np.asarray(l.poly, dtype=float).reshape(-1, 2)
        x0, y0 = p.min(0).clip(0); x1, y1 = p.max(0)
        regions.append(Region(page=page_no, text=l.text, confidence=round(l.conf, 3), bbox=[int(x0), int(y0), int(min(x1, w)), int(min(y1, h))]))
    return OcrExtractionResponse(
        engineUsed=engine.name,
        imageSha256=hashlib.sha256(data).hexdigest(),
        pageCount=count,
        selectedPage=page_no,
        fields=f,
        ocrConfidence=round(float(np.mean([l.conf for l in raw])), 3) if raw else None,
        regions=regions,
        manualReview=ManualReview(recommended=bool(reasons), reasons=reasons),
        processingMs=int((time.perf_counter() - t0) * 1000),
    )
