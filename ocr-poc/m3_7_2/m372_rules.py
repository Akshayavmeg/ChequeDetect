"""M3.7-2 FROZEN rules. Pure functions; never see filenames, xlsx or ground truth.
Cheque number: designed on the 82 DEV images only. IFSC: the strict rule of the original M3.7 protocol (no tuning)."""
import re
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
