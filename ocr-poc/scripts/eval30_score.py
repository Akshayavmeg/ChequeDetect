"""Scores the one-time sealed-test run against the user's ground truth. Prints COUNTS only, never a recognised or ground-truth value.
Primary metrics (frozen before the run, see PROTOCOL.md):
 E2E  = the PRODUCTION extractor (ai-service/app/ocr/extract.py, imported unchanged) on each system's OCR lines; exact match after normalisation.
 PRES = extractor-independent text presence: digits fields found in any line; words/payee best consecutive-line window CER (exact / near<=0.2).
usage: eval30_score.py [--selftest]"""
import csv, json, re, sys
from decimal import Decimal, InvalidOperation
from pathlib import Path
sys.path.insert(0, "/poc/scripts")
from eval30_common import stub_settings, BODY_Y, sha
from idrbt_text_lib import lev, wilson, mcnemar_exact_p
stub_settings()
from app.ocr.extract import extract_fields
OUT = Path("/out"); selftest = "--selftest" in sys.argv
F = ["chequeNumber", "amountNumeric", "amountWords", "chequeDate", "payeeName"]
GTCOL = dict(chequeNumber="cheque_number", amountNumeric="amount_in_figures", amountWords="amount_in_words", chequeDate="date", payeeName="payee_name")
gt = {r["image_filename"]: r for r in csv.DictReader(open("/gt/test30_ground_truth.csv", encoding="utf-8-sig", newline=""))}
test = json.load(open("/split/proposed_split.json"))["test"]; assert list(gt) == test and len(gt) == 30
nt = lambda s: re.sub(r"\s+", " ", re.sub(r"[^a-z]+", " ", s.lower())).strip()
dg = lambda s: re.sub(r"\D", "", s)
def scorable(img, f): return "?" not in gt[img][GTCOL[f]] and gt[img][GTCOL[f]] not in ("[none]", "[?]")
def num(s):
    try: return Decimal(s.replace(",", ""))
    except InvalidOperation: return None
def cer(a, b):
    """Semi-global edit distance / len(ground truth): the GT may match anywhere inside b (printed labels such as 'Pay' or 'Or Bearer' around it are free)."""
    prev = [0] * (len(b) + 1)
    for i, ca in enumerate(a, 1):
        cur = [i]
        for j in range(1, len(b) + 1): cur.append(min(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + (ca != b[j - 1])))
        prev = cur
    return min(prev) / max(1, len(a))
def best_cer(g, texts, kmax):
    g = nt(g); best = 9.0
    for i in range(len(texts)):
        for k in range(1, kmax + 1):
            if i + k > len(texts): break
            best = min(best, cer(g, nt(" ".join(texts[i:i + k]))))
    return best if best < 9 else 1.0
def lines_of(rec): return [(l["text"], l["conf"], l["poly"]) for l in rec["lines"]]
def yfrac(rec, poly):
    import numpy as np; p = np.asarray(poly); return float(p[:, 1].mean()) / rec["height"], float(p[:, 0].mean()) / rec["width"]
def e2e(rec):
    L = [(t, c if c is not None else 1.0, *yfrac(rec, p)) for t, c, p in lines_of(rec)]
    f, _ = extract_fields(L); return {k: getattr(f, k) for k in F}
def pres(rec, band):
    L = [(t, p) for t, c, p in lines_of(rec)]
    if band: L = [(t, p) for t, p in L if BODY_Y[0] <= yfrac(rec, p)[0] <= BODY_Y[1]]
    return [t for t, _ in L]
def score_system(name, recs):
    res = {f: dict(e2e=[], pres_full=[], pres_band=[], cer_full=[], cer_band=[], scorable=[]) for f in F}
    for img in test:
        rec = recs[img]; fl = e2e(rec) if name != "trocr" else None
        tf, tb = pres(rec, False), pres(rec, True)
        for f in F:
            r = res[f]; ok = scorable(img, f) and not rec.get("error"); g = gt[img][GTCOL[f]]; r["scorable"].append(ok)
            def present(texts):
                if f == "chequeNumber": return any(g in dg(t) for t in texts)
                if f == "amountNumeric": return any(g in dg(t) for t in texts)
                if f == "chequeDate": y, m, d = g.split("-"); return any(d + m + y in dg(t) for t in texts)
                return None
            if f in ("amountWords", "payeeName"):
                kmax = 4 if f == "amountWords" else 3
                cf, cb = best_cer(g, tf, kmax), best_cer(g, tb, kmax)
                r["cer_full"].append(cf); r["cer_band"].append(cb); r["pres_full"].append(cf == 0); r["pres_band"].append(cb == 0)
            else:
                r["cer_full"].append(None); r["cer_band"].append(None); r["pres_full"].append(present(tf)); r["pres_band"].append(present(tb))
            if fl is None: r["e2e"].append(None); continue
            x = fl[f]; v = x.value if x.status == "DETECTED" else None
            if v is None: r["e2e"].append(False)
            elif f == "amountNumeric": r["e2e"].append(num(v) is not None and num(v) == num(g))
            elif f in ("amountWords", "payeeName"): r["e2e"].append(nt(v) == nt(g))
            else: r["e2e"].append(v == g)
    return res
def agg(res):
    o = {}
    for f in F:
        r = res[f]; idx = [i for i, s in enumerate(r["scorable"]) if s]; n = len(idx); d = dict(n_scorable=n)
        for key in ("e2e", "pres_full", "pres_band"):
            if r[key][0] is None and key == "e2e": continue
            k = sum(bool(r[key][i]) for i in idx); d[key] = dict(correct=k, n=n, ci95=wilson(k, n))
        for key in ("cer_full", "cer_band"):
            v = [r[key][i] for i in idx if r[key][i] is not None]
            if v: d["mean_" + key] = round(sum(v) / len(v), 3); d["near_le_0.2_" + key] = sum(x <= 0.2 for x in v)
        o[f] = d
    return o
if selftest:   # plumbing check ONLY: perfect synthetic lines built from the labels, no OCR, nothing written to /raw
    recs = {}
    for img in test:
        g = gt[img]; W, H = 2000, 1000; box = lambda y: [[100, y], [900, y], [900, y + 30], [100, y + 30]]
        y, m, d = g["date"].split("-"); L = []
        if "?" not in g["date"]: L.append((f"{d}{m}{y}", 90))
        if "?" not in g["payee_name"]: L.append(("Pay " + g["payee_name"], 250))
        L.append((g["amount_in_words"], 330))
        if "?" not in g["amount_in_figures"]: L.append((f"₹ {g['amount_in_figures']}/-", 400))
        L.append((g["cheque_number"] + " 500210012", 900))
        recs[img] = dict(filename=img, error=None, width=W, height=H, lines=[dict(text=t, conf=0.99, poly=box(yy)) for t, yy in L])
    a = agg(score_system("selftest", recs))
    for f in F: print(f, {k: (v["correct"], v["n"]) if isinstance(v, dict) and "correct" in v else v for k, v in a[f].items() if k in ("n_scorable", "e2e", "pres_full", "pres_band")})
    sys.exit(0)
results, meta = {}, {}
for name in ("prod", "en_mobile", "server", "trocr"):
    p = Path("/raw") / f"{name}.jsonl"
    if not p.exists(): continue
    recs = {r["filename"]: r for r in map(json.loads, open(p))}; assert list(recs) == test
    sc = score_system(name, recs); results[name] = dict(summary=agg(sc), raw_outcomes=sc); meta[name] = json.load(open(OUT / f"run_{name}.json"))
# paired comparisons against the production recogniser (discordant counts + exact McNemar p; descriptive, no multiplicity adjustment, no thresholds)
paired = {}
for name in ("en_mobile", "server", "trocr"):
    if name not in results or "prod" not in results: continue
    for f in F:
        for key in ("e2e", "pres_band"):
            a, b = results["prod"]["raw_outcomes"][f][key], results[name]["raw_outcomes"][f][key]
            if a[0] is None or b[0] is None: continue
            idx = [i for i, s in enumerate(results["prod"]["raw_outcomes"][f]["scorable"]) if s]
            only_prod = sum(bool(a[i]) and not b[i] for i in idx); only_other = sum(bool(b[i]) and not a[i] for i in idx)
            paired[f"{name}_vs_prod/{f}/{key}"] = dict(only_prod_right=only_prod, only_candidate_right=only_other, mcnemar_p=mcnemar_exact_p(only_prod, only_other))
per_image = {n: {f: dict(scorable=r["raw_outcomes"][f]["scorable"], e2e=r["raw_outcomes"][f]["e2e"], pres_band=r["raw_outcomes"][f]["pres_band"], cer_band=r["raw_outcomes"][f]["cer_band"]) for f in F} for n, r in results.items()}
out = dict(protocol="eval30-1", gt_sha256=sha("/gt/test30_ground_truth.csv"), images=30, systems={n: dict(summary=r["summary"], run=meta[n]) for n, r in results.items()}, paired_vs_prod=paired, per_image_outcomes_no_text=per_image)
(OUT / "eval30_results.json").write_text(json.dumps(out, indent=1))
for n, r in results.items():
    print("==", n)
    for f in F: print(" ", f, json.dumps({k: (f"{v['correct']}/{v['n']}" if isinstance(v, dict) else v) for k, v in r["summary"][f].items()}))
print("paired:", len(paired))
