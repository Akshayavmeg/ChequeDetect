"""M3.7 pure functions: end-to-end extraction rules and scoring helpers. Frozen before the run (see text_eval_config.json + FROZEN_HASHES.json).
Extractors see ONLY OCR lines (text, confidence, vertical position). They never see the filename, DATA.xlsx or ground truth.
A 'line' is a tuple (text, conf, y_frac)."""
import math, re
from difflib import SequenceMatcher

BANKS = {"AXIS BANK": ("axis", "UTIB"), "CANARA BANK": ("canara", "CNRB"), "ICICI BANK": ("icici", "ICIC"), "SYNDICATE BANK": ("syndicate", "SYNB")}
IFSC_RE = re.compile(r"[A-Z]{4}0[A-Z0-9]{6}")
norm = lambda s: re.sub(r"[^a-z0-9]", "", s.lower())
digs = lambda s: re.sub(r"\D", "", s)

def wilson(k, n, z=1.96):
    if n == 0: return (None, None)
    p = k / n; d = 1 + z * z / n; c = p + z * z / (2 * n); m = z * math.sqrt(p * (1 - p) / n + z * z / (4 * n * n))
    return (round((c - m) / d, 3), round((c + m) / d, 3))

def mcnemar_exact_p(b, c):
    """Two-sided exact McNemar on discordant pairs b (only A right) and c (only B right)."""
    n = b + c
    if n == 0: return 1.0
    k = min(b, c); p = sum(math.comb(n, i) for i in range(0, k + 1)) / 2 ** n
    return round(min(1.0, 2 * p), 4)

def lev(a, b):
    if a == b: return 0
    prev = list(range(len(b) + 1))
    for i, ca in enumerate(a, 1):
        cur = [i]
        for j, cb in enumerate(b, 1): cur.append(min(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + (ca != cb)))
        prev = cur
    return prev[-1]

def cer(ref, hyp): return lev(ref, hyp) / max(1, len(ref))

def contain(seg, text):
    """Fraction of seg's characters matched, in order, inside text (tolerant diagnostic similarity, 0..1)."""
    if not seg or not text: return 0.0
    return sum(m.size for m in SequenceMatcher(None, seg, text, autojunk=False).get_matching_blocks()) / len(seg)

# ---------------- end-to-end extractors (rules frozen) ----------------
def extract_cheque_number(lines):
    """Strict: maximal digit runs of exactly 6 digits in a line. Choose highest confidence (ties: lowest line position).
    Returns (value|None, n_candidates, confidence|None)."""
    c = [(conf, -y, m.group()) for text, conf, y in lines for m in re.finditer(r"(?<!\d)\d{6}(?!\d)", text)]
    if not c: return None, 0, None
    best = max(c); return best[2], len(c), best[0]

def ifsc_candidates(lines, relaxed=False):
    """Candidates [(value, conf)] from alphanumeric-normalised lines. relaxed: the 5th char 'O' is read as '0' (only that fixed confusion)."""
    out = []
    for text, conf, _ in lines:
        t = re.sub(r"[^A-Za-z0-9]", "", text).upper()
        if relaxed and len(t) >= 5:
            for i in range(0, len(t) - 10):
                w = t[i:i + 11]
                if len(w) == 11 and w[4] == "O" and IFSC_RE.fullmatch(w[:4] + "0" + w[5:]): out.append((w[:4] + "0" + w[5:], conf))
        out += [(m.group(), conf) for m in IFSC_RE.finditer(t)]
    return out

def extract_ifsc(lines, relaxed=False):
    c = ifsc_candidates(lines, relaxed)
    if not c: return None, None
    v, conf = max(c, key=lambda x: x[1]); return v, conf

def predict_bank(lines, ifsc_value=None, use_keywords=True, use_prefix=True):
    """Score = keyword hit (1) + IFSC prefix hit (1). Zero or tied top score -> 'UNKNOWN'."""
    page = norm(" ".join(t for t, _, _ in lines)); sc = {}
    for bank, (kw, pref) in BANKS.items():
        sc[bank] = (use_keywords and kw in page) + (use_prefix and bool(ifsc_value) and ifsc_value[:4] == pref)
    top = max(sc.values())
    if top == 0: return "UNKNOWN"
    w = [b for b, s in sc.items() if s == top]
    return w[0] if len(w) == 1 else "UNKNOWN"

def box_hits(polys_masks_areas, box):
    """Indices of detections with >=50% of their own area inside box (same rule as the localisation evaluation)."""
    x0, y0, x1, y1 = box
    return [i for i, (m, a) in enumerate(polys_masks_areas) if a and m[y0:y1, x0:x1].sum() / a >= 0.5]
