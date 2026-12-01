"""Extraction rules approved for M4.

select_cheque_number / strict_ifsc_candidates / select_ifsc are a VERBATIM copy of the M3.7-2 frozen rules
(ocr-poc/m3_7_2/m372_rules.py). Do NOT tune them; a test compares them with the frozen source when it is present.
Evaluated on IDRBT cheques only (Axis/Canara/ICICI/Syndicate layouts): see ocr-poc/results/idrbt/m3_7_2/M3.7-2_FINAL_REPORT.md.
"""
import re

# ---------------- frozen M3.7-2 rules (verbatim) ----------------
CFG = dict(band_y_min=0.80, min_run_digits=6, take_digits=6, use_confidence_for_selection=False)
def select_cheque_number(lines):
    """lines: (text, conf, y_frac, x_frac[, poly]). Candidates: every maximal digit run of >=6 digits in a line whose centre is in the bottom band (y>=0.80).
    A run longer than 6 digits contributes its FIRST 6 digits (literal prefix of the OCR text: nothing is reconstructed). Choose the leftmost candidate (smallest line-centre x;
    within a line, earliest in the text). No candidate -> (None, None, 0): an extraction failure. Confidence is returned for reporting only."""
    c = []
    for l in lines:
        t, conf, y, x = l[:4]
        if y < CFG["band_y_min"]: continue
        for m in re.finditer(r"\d+", t):
            if len(m.group()) >= CFG["min_run_digits"]: c.append((x, m.start(), m.group()[:CFG["take_digits"]], conf))
    if not c: return None, None, 0
    x, pos, v, conf = min(c, key=lambda z: (z[0], z[1])); return v, conf, len(c)
IFSC_RE = re.compile(r"[A-Z]{4}0[A-Z0-9]{6}")
def strict_ifsc_candidates(lines):
    """Strict format on upper-cased alphanumeric-normalised line text (identical to the original M3.7 strict rule; NO O->0 relaxation). -> [(value, conf, line_index)]"""
    out = []
    for i, l in enumerate(lines):
        t = re.sub(r"[^A-Za-z0-9]", "", l[0]).upper()
        out += [(m.group(), l[1], i) for m in IFSC_RE.finditer(t)]
    return out
def select_ifsc(lines):
    c = strict_ifsc_candidates(lines)
    return max(c, key=lambda z: z[1]) if c else None        # highest confidence, as in the original rule
# ---------------- end of frozen rules ----------------

# Bank mapping from M3.7 (keyword on the page text + strict IFSC prefix). Four banks only: anything else is UNKNOWN.
BANKS = {"AXIS BANK": ("axis", "UTIB"), "CANARA BANK": ("canara", "CNRB"), "ICICI BANK": ("icici", "ICIC"), "SYNDICATE BANK": ("syndicate", "SYNB")}
_norm = lambda s: re.sub(r"[^a-z0-9]", "", s.lower())


def predict_bank(texts, ifsc_value=None):
    """Score = keyword hit + IFSC prefix hit. Zero score or a tie -> None (unsupported/unknown bank)."""
    page = _norm(" ".join(texts))
    sc = {b: (kw in page) + bool(ifsc_value and ifsc_value[:4] == pref) for b, (kw, pref) in BANKS.items()}
    top = max(sc.values())
    winners = [b for b, s in sc.items() if s == top]
    return winners[0] if top and len(winners) == 1 else None
