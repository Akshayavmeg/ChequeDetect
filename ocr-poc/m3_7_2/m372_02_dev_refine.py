"""DEV-ONLY refinement of the candidate rule family: leftmost digit run (>=6 digits) in bottom band; standalone 6-run used as is, longer run -> its first 6 digits.
Checks confidence floors and breaks down the remaining failures by structure. Counts only."""
import collections, re
from m372_common import *
def cands(L, lo=0.8, floor=0.0):
    out = []
    for t, c, y, x in L:
        if y < lo or c < floor: continue
        for m in re.finditer(r"\d+", t):
            if len(m.group()) >= 6: out.append((x, m.start(), m.group()[:6], c, len(m.group())))
    return out
for impl in ("hybrid", "standard"):
    R = load(impl, DEV); print(f"\n== {impl} dev ==")
    for floor in (0.0, 0.5, 0.7, 0.8, 0.9):
        ok = pred = 0; ok_conf, bad_conf = [], []
        for f, L in R.items():
            c = cands(L, floor=floor)
            if not c: continue
            x, pos, v, conf, ln = min(c, key=lambda z: (z[0], z[1])); pred += 1
            (ok_conf if v == gt_cheque(f) else bad_conf).append(conf); ok += v == gt_cheque(f)
        print(f"floor {floor}: correct {ok}/82 predicted {pred}/82 | mean conf correct {sum(ok_conf)/max(1,len(ok_conf)):.3f} wrong {sum(bad_conf)/max(1,len(bad_conf)):.3f}")
    fails = collections.Counter(); sel_len = collections.Counter()
    for f, L in R.items():
        c = cands(L)
        if not c: fails["no_candidate_in_band"] += 1; continue
        x, pos, v, conf, ln = min(c, key=lambda z: (z[0], z[1])); sel_len[ln] += 1
        if v != gt_cheque(f):
            gt_present = any(gt_cheque(f) in m.group() for t, cc, y, xx in L for m in re.finditer(r"\d+", t))
            fails["wrong_selected__GT_present_elsewhere_in_OCR" if gt_present else "wrong_selected__GT_absent_from_OCR"] += 1
    print("failures:", dict(fails), "| length of selected digit run:", sorted(sel_len.items()))
