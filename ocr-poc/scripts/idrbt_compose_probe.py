"""Composition probe: does the visible handwriting look like D alone, G alone, or a D/G combination? 28 cheques; OCR text in memory only; numbers only.
For each part (name text, amount words, amount numerals) several hypotheses are scored against the OCR text of the relevant region; each hypothesis is also scored
with G taken from a DIFFERENT cheque (control) so a longer hypothesis string gets no free advantage."""
import json, re, statistics as st, collections
from difflib import SequenceMatcher
from pathlib import Path
import numpy as np, cv2
exec(open("/poc/scripts/idrbt_ud_analysis.py").read().split("# ---------- Part 1")[0])   # reuse loaders: ann, meta, seg, norm, digs, files, num_of, F, D, OUT
from hybrid_ocr import HybridOCR
ocr = HybridOCR(cpu_threads=2); sample = files[::4]; T = {}
for fn in sample:
    img = cv2.imread(str(D / "300" / fn)); H, W = img.shape[:2]; o = ocr.predict(img); assert o.error is None
    boxes = {f: [int(round(float(ann[fn][f"{f}_{k}"]))) for k in ("xmin", "ymin", "xmax", "ymax")] for f in ("name", "amount")}; tx = {f: [] for f in boxes}
    for l in o.lines:
        m = np.zeros((H, W), np.uint8); cv2.fillPoly(m, [np.round(np.array(l.polygon)).astype(np.int32)], 1); a = m.sum()
        for f, (x0, y0, x1, y1) in boxes.items():
            if a and m[y0:y1, x0:x1].sum() / a >= 0.5: tx[f].append(l.text)
    yb = lambda lo, hi: " ".join(l.text for l in o.lines if lo <= np.mean(np.array(l.polygon)[:, 1]) / H < hi)
    T[fn] = dict(name=" ".join(tx["name"]), amount=" ".join(tx["amount"]), upper=yb(0.15, 0.45), page=" ".join(l.text for l in o.lines))
def parts(fn):
    d, g = seg(meta[num_of(fn)]["D"]), seg(meta[num_of(fn)]["G"]); get = lambda s, i: s[i][1] if len(s) > i else ""
    return dict(D=[get(d, 0), get(d, 1), get(d, 2)], G=[get(g, 0), get(g, 1), get(g, 2)])
def cont(a, b):
    if not a or not b: return 0.0
    return sum(m.size for m in SequenceMatcher(None, a, b, autojunk=False).get_matching_blocks()) / len(a)
def hyps(Dp, Gp, kind):
    if kind == "name":  a, b, f = norm(Dp[0]), norm(Gp[0]), norm
    elif kind == "words": a, b, f = norm(Dp[1]), norm(Gp[1]), norm
    else: a, b, f = digs(Dp[2]), digs(Gp[2]), digs
    return {"D_alone": a, "G_alone": b, "D_then_G": a + b, "G_then_D": b + a}, f
region = dict(name="name", words="upper", digits="amount")
res = {"n_cheques": len(sample)}
for kind in ("name", "words", "digits"):
    out = {h: dict(true=[], ctrl=[]) for h in ("D_alone", "G_alone", "D_then_G", "G_then_D")}; better = dict(true=collections.Counter(), ctrl=collections.Counter()); n = 0
    for k, fn in enumerate(sample):
        p = parts(fn)
        if kind == "digits" and not (digs(p["D"][2]) and digs(p["G"][2])): continue
        if kind == "words" and not (norm(p["D"][1]) and norm(p["G"][1])): continue
        if kind == "name" and not (norm(p["D"][0]) and norm(p["G"][0])): continue
        n += 1; txt = T[fn][region[kind]]
        for tag, Gp in (("true", p["G"]), ("ctrl", parts(sample[(k + 5) % len(sample)])["G"])):
            hs, f = hyps(p["D"], Gp, kind); sc = {h: cont(v, f(txt)) for h, v in hs.items()}
            for h, v in sc.items(): out[h][tag].append(v)
            for h in ("G_alone", "D_then_G", "G_then_D"): better[tag][h] += sc[h] >= sc["D_alone"] + 0.1
    res[kind] = dict(n=n, **{h: dict(true_mean=round(st.mean(v["true"]), 3), control_mean=round(st.mean(v["ctrl"]), 3)) for h, v in out.items() if v["true"]},
                     share_hyp_beats_D_alone_by_0_1_true={h: round(c / n, 2) for h, c in better["true"].items()}, share_hyp_beats_D_alone_by_0_1_control={h: round(c / n, 2) for h, c in better["ctrl"].items()})
print(json.dumps(res, indent=1)); (OUT / "gt_compose_probe.json").write_text(json.dumps(res, indent=1))
