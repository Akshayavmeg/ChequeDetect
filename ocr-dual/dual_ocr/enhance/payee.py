"""EXPERIMENTAL anchor-based payee candidate extraction. Pure functions over OCR lines: no I/O, no model calls, nothing is decided here.

Printed anchors ("Pay", "or Bearer", "or Order", and the Hindi labels seen on some banks' cheques) are located from the lines of the original image. The handwritten
payee region is derived from the anchor boxes and their spatial relation; lines inside it become candidates after printed labels, microprint, oversized (watermark-like) text,
amount words and digit lines are excluded (each exclusion is recorded with its reason). Absence of the English "Pay" label is a normal case, not an error.
Every candidate keeps its source (model, image variant), raw text, the model's own confidence, and its coordinates in ORIGINAL image pixels.
"""
import difflib
import re

from app.ocr.extract import _NUM_WORDS

# Labels are data, not logic: add a bank's label here. Hindi 'pay' appears on ICICI cheques (frozen DUALOCR-2 protocol section 2a); no other regional label is assumed.
PAY_EN = re.compile(r"^\s*pay\b[\s:.\-]*", re.I)
PAY_REGIONAL = ("अदा करें", "अदा करे", "अदा")
BEARER_EN = re.compile(r"\b(or\s*bearer|or\s*order|bearer|order)\b[\s.:]*$", re.I)
BEARER_REGIONAL = re.compile(r"(या\s*धारक(\s*को)?)[\s.:]*$")
PRINTED_LEXICON = frozenset("pay bearer order rupees only date payee valid months payable par bank limited ltd branch ifsc cheque authorised authorized signatory signature sign please above account rs".split())

MICRO_RATIO, OVERSIZE_RATIO = 0.45, 3.0     # line height relative to the reference (anchor) height
BAND_ABOVE, BAND_BELOW = 0.6, 2.0           # search band around an anchor, in anchor heights
NO_ANCHOR_BAND = (0.18, 0.62)               # fraction of page height searched when NO anchor exists (position is then unknown, and is penalised)


def letters(t: str) -> str:
    return re.sub(r"[^a-z]", "", t.lower())


def classify_label(text: str) -> dict:
    """-> {pay, bearer, remainder}: which printed anchor words the line starts/ends with, and the text left after removing them."""
    t, pay, bearer = text.strip(), False, False
    m = PAY_EN.match(t)
    if m:
        pay, t = True, t[m.end():]
    else:
        for lab in PAY_REGIONAL:
            if t.startswith(lab):
                pay, t = True, t[len(lab):].strip(" :.-")
                break
    m = BEARER_EN.search(t) or BEARER_REGIONAL.search(t)
    if m:
        bearer, t = True, t[:m.start()]
    else:  # OCR slips such as "0r Bearcr": only after an "or"-like word, so surnames such as "Beaver" or "Border" are never mistaken for the label
        toks = t.split()
        if len(toks) >= 2 and letters(toks[-2]) in ("or", "r") and difflib.SequenceMatcher(None, letters(toks[-1]), "bearer").ratio() >= 0.8 and len(letters(toks[-1])) >= 5:
            bearer, t = True, " ".join(toks[:-2])
    return dict(pay=pay, bearer=bearer, remainder=re.sub(r"\s+", " ", t).strip(" .:-_|"))


def _h(b): return max(1, b[3] - b[1])
def _cx(b): return (b[0] + b[2]) / 2
def _cy(b): return (b[1] + b[3]) / 2


def _inter(a, b):
    w, h = min(a[2], b[2]) - max(a[0], b[0]), min(a[3], b[3]) - max(a[1], b[1])
    return max(0, w) * max(0, h)


def containment(b, region) -> float:
    return _inter(b, region) / max(1, (b[2] - b[0]) * (b[3] - b[1]))


def find_anchors(lines: list[dict], size: tuple[int, int]) -> dict:
    """lines: original-image lines of both models {model, text, bbox}. -> {state, pay, bearer, region, refHeight, merged}."""
    w, h = size
    pay = [l for l in lines if (c := classify_label(l["text"]))["pay"] and len(letters(c["remainder"])) < 3]
    bear = [l for l in lines if (c := classify_label(l["text"]))["bearer"] and len(letters(c["remainder"])) < 3]
    merged = [l for l in lines if (c := classify_label(l["text"]))["pay"] or c["bearer"] if len(letters(c["remainder"])) >= 3]

    def pick(cands):  # supported by the most distinct models, then the highest on the page
        if not cands:
            return None
        key = lambda l: (-len({m["model"] for m in cands if _inter(m["bbox"], l["bbox"]) > 0.5 * (l["bbox"][2] - l["bbox"][0]) * _h(l["bbox"])}), l["bbox"][1])
        return min(cands, key=key)

    p, b = pick(pay), pick(bear)
    ref = float(sorted(_h(x["bbox"]) for x in (pay + bear) if x)[len((pay + bear)) // 2]) if (pay or bear) else None
    out = dict(pay=p and dict(bbox=p["bbox"], text=p["text"]), bearer=b and dict(bbox=b["bbox"], text=b["text"]), refHeight=ref, merged=[m["bbox"] for m in merged])
    if p and b:
        same = abs(_cy(p["bbox"]) - _cy(b["bbox"])) < 1.0 * (ref or _h(p["bbox"]))
        x0, x1 = (p["bbox"][2], b["bbox"][0]) if same else (p["bbox"][0], int(w * 0.98))
        y0 = min(p["bbox"][1], b["bbox"][1]) - BAND_ABOVE * ref
        y1 = max(p["bbox"][3], b["bbox"][3]) + (BAND_ABOVE if same else BAND_BELOW) * ref
        out.update(state="BOTH_ANCHORS", region=[x0, int(y0), max(x1, x0 + 1), int(y1)])
    elif p:
        out.update(state="PAY_ONLY", region=[p["bbox"][2], int(p["bbox"][1] - BAND_ABOVE * ref), int(w * 0.98), int(p["bbox"][3] + BAND_BELOW * ref)])
    elif b:
        out.update(state="BEARER_ONLY", region=[int(w * 0.02), int(b["bbox"][1] - BAND_ABOVE * ref), b["bbox"][0], int(b["bbox"][3] + BAND_BELOW * ref)])
    elif merged:
        out.update(state="MERGED_LINE", region=[min(m["bbox"][0] for m in merged), min(m["bbox"][1] for m in merged), max(m["bbox"][2] for m in merged), max(m["bbox"][3] for m in merged)])
    else:
        out.update(state="NONE", region=[0, int(h * NO_ANCHOR_BAND[0]), w, int(h * NO_ANCHOR_BAND[1])])
    out["region"] = [max(0, int(v)) for v in out["region"]]
    return out


def screen_line(text: str, bbox, ref_h: float | None) -> tuple[str, list[str], dict]:
    """-> (cleaned text, exclusion reasons, contamination info). Exclusions remove the line; contamination only lowers the ranking later."""
    c = classify_label(text)
    clean = c["remainder"] if (c["pay"] or c["bearer"]) else re.sub(r"\s+", " ", text).strip(" .:-_|")
    reasons = []
    low = letters(clean)
    if (c["pay"] or c["bearer"]) and len(low) < 3:
        reasons.append("PRINTED_ANCHOR_LABEL")
    words = re.findall(r"[a-z]+", clean.lower())
    if len(low) < 3 and "PRINTED_ANCHOR_LABEL" not in reasons:
        reasons.append("TOO_SHORT")
    if words and all(w in PRINTED_LEXICON for w in words):
        reasons.append("PRINTED_LEXICON_ONLY")
    if sum(w in _NUM_WORDS for w in words) >= 2 and not re.search(r"\d", clean):
        reasons.append("AMOUNT_WORDS_NEIGHBOUR")
    digits = sum(ch.isdigit() for ch in clean)
    if clean and digits / len(clean) > 0.5:
        reasons.append("DIGIT_LINE")
    if ref_h:
        if _h(bbox) < MICRO_RATIO * ref_h:
            reasons.append("MICROPRINT_SUSPECT")
        if _h(bbox) > OVERSIZE_RATIO * ref_h:
            reasons.append("OVERSIZED_TEXT_SUSPECT")  # watermark / large printed text
    info = dict(lexiconHits=sum(w in PRINTED_LEXICON for w in words), digitRatio=round(digits / max(1, len(clean)), 3), anchorStripped=bool(c["pay"] or c["bearer"]) and len(low) >= 3)
    return clean, reasons, info


def extract_candidates(source_lines: list[dict], anchors: dict) -> tuple[list[dict], list[dict]]:
    """source_lines: [{variant, model, text, confidence, bbox, polygon}] of every source. -> (candidates, excluded). One candidate per text row per source."""
    region, ref = anchors["region"], anchors["refHeight"]
    sources: dict[tuple, list] = {}
    excluded = []
    for l in source_lines:
        b = l["bbox"]
        inside = containment(b, region) >= 0.5 or region[0] <= _cx(b) <= region[2] and region[1] <= _cy(b) <= region[3]
        if not inside:
            continue
        clean, reasons, info = screen_line(l["text"], b, ref)
        if reasons:
            excluded.append(dict(variant=l["variant"], model=l["model"], bbox=b, reasons=reasons))
            continue
        sources.setdefault((l["variant"], l["model"]), []).append(dict(l, clean=clean, info=info))
    cands = []
    for (variant, model), ls in sources.items():
        rows: list[list] = []
        for l in sorted(ls, key=lambda x: (_cy(x["bbox"]), x["bbox"][0])):
            if rows and abs(_cy(rows[-1][0]["bbox"]) - _cy(l["bbox"])) < 0.6 * max(_h(rows[-1][0]["bbox"]), _h(l["bbox"])):
                rows[-1].append(l)
            else:
                rows.append([l])
        for row in rows:
            row.sort(key=lambda x: x["bbox"][0])
            bb = [min(x["bbox"][0] for x in row), min(x["bbox"][1] for x in row), max(x["bbox"][2] for x in row), max(x["bbox"][3] for x in row)]
            cands.append(dict(variant=variant, model=model, text=" ".join(x["clean"] for x in row), confidence=round(sum(x["confidence"] for x in row) / len(row), 3), bbox=bb,
                              polygons=[x["polygon"] for x in row], lexiconHits=sum(x["info"]["lexiconHits"] for x in row), digitRatio=max(x["info"]["digitRatio"] for x in row),
                              anchorStripped=any(x["info"]["anchorStripped"] for x in row), minLineHeight=min(_h(x["bbox"]) for x in row)))
    return cands, excluded
