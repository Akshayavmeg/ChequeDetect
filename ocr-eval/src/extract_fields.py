"""Engine-independent, rule-based field extractor ("Track A" end-to-end evaluation).

The SAME rules are applied to every engine's text lines, so differences in results come from the OCR output,
not from engine-specific tuning. These rules are deliberately simple (Stage 0 yardstick), NOT the production
field parser (that is a later stage).
"""
from __future__ import annotations

import re
from decimal import Decimal

from common import MONTHS, parse_date

NUM_WORDS = set("zero one two three four five six seven eight nine ten eleven twelve thirteen fourteen fifteen sixteen seventeen eighteen nineteen twenty thirty forty fifty sixty seventy eighty ninety hundred thousand".split())
BANK_RE = re.compile(r"\b(bank|savings|trust|credit union|national|federal|loan)\b", re.I)


def aba_ok(r: str) -> bool:
    return len(r) == 9 and sum(int(d) * w for d, w in zip(r, [3, 7, 1] * 3)) % 10 == 0


def merge_lines(items: list[dict], img_h: int) -> list[dict]:
    """Merge text fragments that sit on the same visual line (same y-centre band, small horizontal gap)."""
    items = sorted(items, key=lambda t: (t["box"][1] + t["box"][3]) / 2)
    lines: list[list[dict]] = []
    for it in items:
        cy, hh = (it["box"][1] + it["box"][3]) / 2, it["box"][3] - it["box"][1]
        placed = False
        for ln in lines:
            ref = ln[-1]
            rcy, rh = (ref["box"][1] + ref["box"][3]) / 2, ref["box"][3] - ref["box"][1]
            if abs(cy - rcy) <= 0.45 * max(hh, rh, 1):
                ln.append(it)
                placed = True
                break
        if not placed:
            lines.append([it])
    out = []
    for ln in lines:
        ln.sort(key=lambda t: t["box"][0])
        merged: list[dict] = []
        for it in ln:
            if merged and it["box"][0] - merged[-1]["box"][2] <= 2.2 * max(it["box"][3] - it["box"][1], 12):
                m = merged[-1]
                m["text"] = f'{m["text"]} {it["text"]}'
                m["conf"] = min(m["conf"], it["conf"])
                m["box"] = [m["box"][0], min(m["box"][1], it["box"][1]), it["box"][2], max(m["box"][3], it["box"][3])]
            else:
                merged.append(dict(it))
        out.extend(merged)
    return out


def extract(items: list[dict], img_w: int, img_h: int) -> dict[str, tuple[str | None, float | None]]:
    lines = merge_lines([i for i in items if i["text"].strip()], img_h)
    res: dict[str, tuple[str | None, float | None]] = {}
    cy = lambda l: (l["box"][1] + l["box"][3]) / 2
    micr = [l for l in lines if cy(l) > 0.78 * img_h]
    body = [l for l in lines if cy(l) <= 0.78 * img_h]
    micr.sort(key=lambda l: l["box"][0])

    # --- MICR: routing / account / (fallback) cheque number
    runs: list[tuple[str, float]] = []
    for l in micr:
        for m in re.finditer(r"\d+", l["text"]):
            runs.append((m.group(), l["conf"]))
    routing = next(((r, c) for r, c in runs if len(r) == 9 and aba_ok(r)), None) or next(((r, c) for r, c in runs if len(r) == 9), None)
    res["routingNumber"] = routing if routing else (None, None)
    acct = next(((r, c) for r, c in runs if len(r) >= 8 and (not routing or r != routing[0])), None)
    res["accountNumber"] = acct if acct else (None, None)

    # --- cheque number: "No."-anchored in body, else MICR tail
    chq = None
    for l in sorted(body, key=lambda l: cy(l)):
        m = re.search(r"(?:cheque\s*)?(?:no|number|#)\s*[:.]?\s*(\d{3,7})\b", l["text"], re.I)
        if m:
            chq = (m.group(1), l["conf"])
            break
    if not chq and runs:
        tail = [r for r in runs if (not routing or r[0] != routing[0]) and (not acct or r[0] != acct[0]) and 3 <= len(r[0]) <= 7]
        chq = tail[-1] if tail else None
    res["chequeNumber"] = chq if chq else (None, None)

    # --- date
    d = None
    for l in body:
        iso = parse_date(l["text"])
        if iso:
            d = (iso, l["conf"])
            break
    res["chequeDate"] = d if d else (None, None)

    # --- amount (numeric): prefer a "$" line, e.g. "$ 4,500.00"
    cands = []
    for l in body:
        m = re.search(r"\$?\s*((?:\d{1,3}(?:,\d{3})+|\d+)\.\d{2})\b", l["text"])
        if m:
            cands.append((("$" in l["text"]), m.group(1).replace(",", ""), l["conf"]))
    cands.sort(key=lambda t: not t[0])
    res["amountNumeric"] = (cands[0][1], cands[0][2]) if cands else (None, None)

    # --- amount in words: line with the most number-words (or a NN/100 fragment)
    best, bscore = None, 0
    for l in body:
        toks = re.findall(r"[a-z]+", l["text"].lower())
        score = sum(t in NUM_WORDS for t in toks) + (2 if re.search(r"\d{2}\s*/\s*100", l["text"]) else 0)
        if score > bscore and score >= 2:
            best, bscore = l, score
    res["amountWords"] = (best["text"], best["conf"]) if best else (None, None)

    # --- payee: text after the "Pay ... order of" anchor on the same line, else the next line down
    payee = None
    for i, l in enumerate(sorted(body, key=lambda l: cy(l))):
        m = re.match(r"^\s*pay(?:\s+to)?(?:\s+the)?(?:\s+order)?(?:\s+of)?\s*:?\s*(.*)$", l["text"], re.I)
        if m and not re.match(r"^\s*payee", l["text"], re.I):
            rest = re.sub(r"^(to\s+the\s+order\s+of|the\s+order\s+of|order\s+of)\s*", "", m.group(1).strip(), flags=re.I)
            rest = re.sub(r"\s*\$.*$", "", rest).strip()
            if len(rest) >= 3:
                payee = (rest, l["conf"])
                break
    res["payeeName"] = payee if payee else (None, None)

    # --- bank name: line carrying a bank keyword, largest text height wins
    banks = [l for l in lines if BANK_RE.search(l["text"]) and "synthetic" not in l["text"].lower() and "specimen" not in l["text"].lower()]
    if banks:
        b = max(banks, key=lambda l: l["box"][3] - l["box"][1])
        txt = re.sub(r"\s*(cheque\s*)?no\.?\s*[:.]?\s*\d*\s*$", "", b["text"], flags=re.I).strip()
        res["bankName"] = (txt, b["conf"])
    else:
        res["bankName"] = (None, None)
    return res
