"""DEV-ONLY exploration for the cheque-number rule (82 images). Prints counts and structure only; no OCR text, no numbers from cheques."""
import collections, re, statistics as st
from m372_common import *
from idrbt_text_lib import lev, extract_cheque_number
for impl in ("hybrid", "standard"):
    R = load(impl, DEV); print(f"\n===== {impl} (dev n={len(R)}) =====")
    # 1. where does the GT number live, in OCR-output terms?
    cat = collections.Counter(); runlens = collections.Counter(); shapes = collections.Counter(); nb = []
    for f, L in R.items():
        gt = gt_cheque(f); band = [l for l in L if l[2] >= 0.75]; nb.append(len(band))
        runs_all = [(m.group(), l) for l in L for m in re.finditer(r"\d+", l[0])]
        for l in band:
            for m in re.finditer(r"\d+", l[0]): runlens[len(m.group())] += 1
            sh = re.sub(r"\d+", lambda m: f"9{{{len(m.group())}}}", re.sub(r"[A-Za-z]+", "A", l[0])); shapes[re.sub(r"[^9A{}0-9]", "S", sh)] += 1
        if any(r == gt and len(r) == 6 for r, _ in runs_all): cat["A_standalone_6run_present"] += 1
        elif any(gt in r for r, _ in runs_all): cat["B_inside_longer_digit_run"] += 1
        elif gt in re.sub(r"\D", "", " ".join(l[0] for l in band)): cat["C_only_across_separated_digit_groups"] += 1
        elif any(len(r) == 6 and lev(r, gt) == 1 for r, _ in runs_all): cat["D_one_digit_misread"] += 1
        else: cat["E_absent_from_OCR_output"] += 1
    print("GT presence categories:", dict(cat)); print("bottom-band (y>=0.75) lines per image: mean", round(st.mean(nb), 1), "| digit-run length hist:", sorted(runlens.items()))
    print("bottom-band line shapes (digits->9{len}, letters->A, other->S), top 8:", shapes.most_common(8))
    # 2. rule variants (all standalone/band logic, deterministic, no GT used in selection)
    def runs(L, lo, hi=1.01, prefix=False):
        out = []
        for t, c, y, x in L:
            if not (lo <= y < hi): continue
            for m in re.finditer(r"\d+", t):
                s = m.group()
                if len(s) == 6 and not re.search(r"\d", t[max(0, m.start() - 1):m.start()] + t[m.end():m.end() + 1]): out.append((s, c, y, x))
                elif prefix and len(s) > 6: out.append((s[:6], c, y, x))
        return out
    def evaluate(sel):
        ok = pred = 0
        for f, L in R.items():
            v = sel(L)
            if v is not None: pred += 1; ok += v == gt_cheque(f)
        return f"correct {ok}/82, predicted {pred}/82, precision {ok/pred:.2f}" if pred else "none predicted"
    pick_conf = lambda c: max(c, key=lambda z: z[1])[0] if c else None
    pick_left = lambda c: min(c, key=lambda z: z[3])[0] if c else None
    pick_low = lambda c: max(c, key=lambda z: z[2])[0] if c else None
    print("V0 frozen M3.7 (any position, max conf):", evaluate(lambda L: extract_cheque_number([(t, c, y) for t, c, y, x in L])[0]))
    for lo in (0.7, 0.8, 0.85, 0.9):
        print(f"band y>={lo}: max-conf [{evaluate(lambda L: pick_conf(runs(L, lo)))}] | leftmost [{evaluate(lambda L: pick_left(runs(L, lo)))}] | lowest-line [{evaluate(lambda L: pick_low(runs(L, lo)))}]")
    print("band y>=0.8 + prefix of longer runs: max-conf [", evaluate(lambda L: pick_conf(runs(L, .8, prefix=True))), "] | leftmost [", evaluate(lambda L: pick_left(runs(L, .8, prefix=True))), "]")
    print("candidates per image in band>=0.8 (standalone): hist", sorted(collections.Counter(len(runs(L, .8)) for L in R.values()).items()))
