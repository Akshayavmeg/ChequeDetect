"""EXPERIMENTAL transparent ranking of payee candidates. The result is an ORDERING AID for an operator: the score is a weighted sum of documented factors, it is NOT a
probability, NOT calibrated, and NOT a fraud signal. OCR confidences of different engines are never compared with each other: each model's confidence is only turned into a
rank WITHIN THAT SAME MODEL's own readings on this cheque. Factors that cannot be assessed (for example variant consistency when only the original ran) are left out and
the weights are re-normalised over what was assessed; the response says which. Nothing here selects, confirms or approves anything.
"""
import difflib
import re

from dual_ocr.enhance.payee import containment, letters

WEIGHTS = dict(anchorRelation=0.20, regionMembership=0.15, textQuality=0.15, modelConfidence=0.10, modelAgreement=0.20, variantConsistency=0.20)
MIN_SCORE, MIN_MARGIN, SAME_TEXT = 0.50, 0.10, 0.85
MIN_INDEPENDENT_SUPPORTS = 2  # distinct (model, variant) readings of the same text
SCORE_NOTE = "Ranking score 0-1 = weighted sum of the listed factors minus penalties. It orders candidates for a human; it is not a probability of being correct and not a fraud score."


def _key(t: str) -> str:
    return re.sub(r"[^a-z0-9]", "", t.lower())


def similar(a: str, b: str) -> float:
    return difflib.SequenceMatcher(None, _key(a), _key(b)).ratio()


def text_quality(t: str) -> tuple[float, list[str]]:
    why, n = [], len(t)
    ok = sum(c.isalpha() or c in " .'-" for c in t) / max(1, n)
    q = 0.6 * ok
    if ok < 0.9: why.append("non-name characters")
    ln = 0.0 if n < 3 else min(1.0, n / 6) if n <= 40 else max(0.5, 1 - (n - 40) / 80)
    q += 0.4 * ln
    if n < 3: why.append("very short")
    if re.search(r"(.)\1{3,}", t): q -= 0.3; why.append("repeated character run")
    if len(t.split()) > 6: q -= 0.1; why.append("many words")
    return max(0.0, min(1.0, q)), why


def _percentiles(cands: list[dict]) -> dict[int, float]:
    """Within-model percentile of each candidate row's confidence (never across models). A model with a single reading gets the neutral 0.5."""
    out = {}
    for m in {c["model"] for c in cands}:
        rows = sorted((c for c in cands if c["model"] == m), key=lambda c: c["confidence"])
        for i, c in enumerate(rows):
            out[id(c)] = 0.5 if len(rows) == 1 else i / (len(rows) - 1)
    return out


def rank(cands: list[dict], anchors: dict, models_ran: set[str], valid_variants: list[str]) -> dict:
    pct = _percentiles(cands)
    clusters: list[list[dict]] = []
    for c in sorted(cands, key=lambda c: (c["variant"] != "original", c["model"] != "v5")):  # fixed order: no confidence decides the canonical text
        for cl in clusters:
            if similar(cl[0]["text"], c["text"]) >= SAME_TEXT:
                cl.append(c)
                break
        else:
            clusters.append([c])
    out = []
    for i, cl in enumerate(clusters, 1):
        f, reasons, assessed = {}, [], set(WEIGHTS)
        state = anchors["state"]
        rel = {"BOTH_ANCHORS": 1.0, "PAY_ONLY": 0.8, "BEARER_ONLY": 0.8, "MERGED_LINE": 0.6, "NONE": 0.25}[state]
        f["anchorRelation"] = rel
        reasons.append(f"anchor relation {rel:.2f}: anchors {state.replace('_', ' ').lower()}" + ("; position unknown without anchors" if state == "NONE" else ""))
        mem = sum(containment(c["bbox"], anchors["region"]) for c in cl) / len(cl)
        f["regionMembership"] = round(mem, 3)
        reasons.append(f"{mem:.0%} of the candidate lies inside the expected handwritten region")
        tq, why = text_quality(cl[0]["text"])
        f["textQuality"] = round(tq, 3)
        reasons.append(f"text quality {tq:.2f}" + (f" ({', '.join(why)})" if why else ""))
        f["modelConfidence"] = round(sum(pct[id(c)] for c in cl) / len(cl), 3)
        reasons.append("model confidence is used only as a within-model rank (never compared across engines)")
        models = {c["model"] for c in cl}
        if models_ran >= {"v5", "v6"}:
            exact = len({_key(c["text"]) for c in cl}) == 1
            f["modelAgreement"] = (1.0 if exact else 0.8) if models >= {"v5", "v6"} else 0.0
            reasons.append("PP-OCRv5 and PP-OCRv6 " + (("agree" + ("" if exact else " (near match)")) if models >= {"v5", "v6"} else "do not both read this text"))
        else:
            assessed.discard("modelAgreement"); reasons.append("model agreement not assessed (only one model produced output)")
        vs = {c["variant"] for c in cl}
        if len(valid_variants) >= 2:
            f["variantConsistency"] = round(len(vs & set(valid_variants)) / len(valid_variants), 3)
            reasons.append(f"seen in {len(vs)} of {len(valid_variants)} image variants")
        else:
            assessed.discard("variantConsistency"); reasons.append("variant consistency not assessed (only the original image was read)")
        pen, pen_why = 0.0, []
        hits = sum(c["lexiconHits"] for c in cl) / len(cl)
        if hits: pen += min(0.4, 0.15 * hits); pen_why.append(f"printed-text contamination: {hits:.0f} printed cheque word(s) in the text")
        if any(c["digitRatio"] > 0.2 for c in cl): pen += 0.15; pen_why.append("digits in the text")
        if any(c["anchorStripped"] for c in cl): pen += 0.05; pen_why.append("printed label was on the same line and was stripped")
        if mem < 0.5: pen += 0.3; pen_why.append("invalid region: mostly outside the expected handwritten region")
        base = sum(WEIGHTS[k] * f[k] for k in assessed) / sum(WEIGHTS[k] for k in assessed)
        score = round(max(0.0, min(1.0, base - pen)), 3)
        canon = cl[0]
        out.append(dict(
            text=canon["text"], rankingScore=score, penalty=round(pen, 3), penalties=pen_why, factors={k: f[k] for k in f if k in assessed},
            factorsNotAssessed=sorted(set(WEIGHTS) - assessed), reasons=reasons, independentSupports=len({(c["model"], c["variant"]) for c in cl}),
            bbox=canon["bbox"], supports=[dict(model=c["model"], variant=c["variant"], text=c["text"], modelConfidence=c["confidence"], bbox=c["bbox"], polygons=c["polygons"]) for c in cl]))
    out.sort(key=lambda c: -c["rankingScore"])
    for r, c in enumerate(out, 1):
        c["rank"] = r
    why = []
    if not out: why.append("NO_CANDIDATES")
    else:
        t = out[0]
        if t["rankingScore"] < MIN_SCORE: why.append("BELOW_EVIDENCE_THRESHOLD")
        if t["independentSupports"] < MIN_INDEPENDENT_SUPPORTS: why.append("INSUFFICIENT_INDEPENDENT_SUPPORT")
        if len(out) > 1 and t["rankingScore"] - out[1]["rankingScore"] < MIN_MARGIN: why.append("AMBIGUOUS_TOP_CANDIDATES")
        if t["penalty"] > 0.2: why.append("PRINTED_TEXT_OR_REGION_CONTAMINATION")
        if anchors["state"] == "NONE": why.append("NO_ANCHOR_FOUND")
    return dict(decision="NEEDS_MANUAL_REVIEW" if why else "RANKED", reasons=why, candidates=out,
                thresholds=dict(minScore=MIN_SCORE, minMargin=MIN_MARGIN, minIndependentSupports=MIN_INDEPENDENT_SUPPORTS, sameTextSimilarity=SAME_TEXT),
                scoring=dict(weights=WEIGHTS, note=SCORE_NOTE, formula="score = sum(weight_i * factor_i) / sum(weights assessed) - penalties, clamped to 0..1"))
