"""M3.8-1 scorer. Prints COUNTS only. The eval30 scoring functions (nt, dg, num, cer, best_cer, lines_of, yfrac, e2e, pres) are NOT re-typed: their source is
extracted by AST from the frozen eval30_score.py (hash-checked in FROZEN_HASHES.json) and executed here, so normalisation, production extractor use and best-window edit distance are the
same code. Field accuracy: only the 40 labelled DEV images; fields containing ? (or [none]/[?]) are excluded per field. Regression/diagnostics: the other DEV images.
usage: m38_score.py [--selftest]"""
import ast, csv, json, random, re, sys
from pathlib import Path
sys.path.insert(0, "/poc/scripts")
from m38_common import *
stub_settings()
from idrbt_text_lib import lev, wilson, mcnemar_exact_p
from app.ocr.extract import extract_fields
OUT, RAW = Path("/out"), Path("/raw"); selftest = "--selftest" in sys.argv
frozen = json.load(open(OUT / "FROZEN_HASHES.json")); assert all(sha(Path("/poc/scripts") / n) == h for n, h in frozen["scripts"].items()) and sha("/out/m38_config.json") == frozen["config"]["m38_config.json"]
src = Path("/poc/scripts/eval30_score.py").read_text(); assert sha("/poc/scripts/eval30_score.py") == frozen["eval30_reference_scripts"]["eval30_score.py"]
NS = dict(extract_fields=extract_fields, BODY_Y=BODY_Y, F=["chequeNumber", "amountNumeric", "amountWords", "chequeDate", "payeeName"], re=re, Decimal=__import__("decimal").Decimal, InvalidOperation=__import__("decimal").InvalidOperation)
WANT = {"nt", "dg", "num", "cer", "best_cer", "lines_of", "yfrac", "e2e", "pres"}
for node in ast.parse(src).body:
    names = [t.id for t in node.targets if isinstance(t, ast.Name)] if isinstance(node, ast.Assign) else ([node.name] if isinstance(node, ast.FunctionDef) else [])
    if WANT & set(names): exec(compile(ast.Module([node], []), "eval30_score.py", "exec"), NS)
assert WANT <= set(NS), "failed to extract eval30 functions"
nt, dg, num, cer, best_cer, e2e, pres = (NS[k] for k in ("nt", "dg", "num", "cer", "best_cer", "e2e", "pres"))
dev, test = load_split("/split/proposed_split.json")
FILEN = lambda n: n[7:13]
GT = {r["image_filename"]: r for r in csv.DictReader(open("/gt/dev40_ground_truth.csv", encoding="utf-8-sig", newline=""))}
assert set(GT) <= set(dev) and not set(GT) & test and len(GT) == 40
assert sha("/gt/dev40_ground_truth.csv") == frozen["data"]["dev40_ground_truth.csv"]
lab = list(GT)
COL = dict(date="date", amount="amount_in_figures", name="payee_name", words="amount_in_words")
def scorable(img, f): v = GT[img][COL[f]]; return "?" not in v and v not in ("[none]", "[?]")
def wilson_s(k, n): return dict(correct=k, n=n, ci95=wilson(k, n))
def boot(diffs, seed, B):
    if not diffs: return None
    rng = random.Random(seed); n = len(diffs); m = sorted(sum(diffs[rng.randrange(n)] for _ in range(n)) / n for _ in range(B)); return [round(m[int(.025 * B)], 4), round(m[int(.975 * B)], 4)]
# ---------- Arm A (crop level, 3 fields) ----------
def a_one(field, text, g):
    if field == "date": y, m, d = g.split("-"); gd = d + m + y; t = dg(text); return t == gd, lev(t, gd) / len(gd), gd in t
    if field == "amount": t = dg(text); return t == dg(g), lev(t, dg(g)) / max(1, len(dg(g))), dg(g) in t
    c = cer(nt(g), nt(text)); return nt(text) == nt(g), c, c == 0
def arm_a(recs):
    res = {}
    for f in ("date", "amount", "name"):
        rows = {n: a_one(f, recs[f"{FILEN(n)}_{f}.png"]["text"], GT[n][COL[f]]) for n in lab if scorable(n, f) and not recs[f"{FILEN(n)}_{f}.png"]["error"]}; res[f] = rows
    return res
def a_agg(res):
    o = {}
    for f, rows in res.items():
        n = len(rows); o[f] = dict(n_scorable=n, exact=wilson_s(sum(r[0] for r in rows.values()), n), present=wilson_s(sum(r[2] for r in rows.values()), n), mean_cer=round(sum(r[1] for r in rows.values()) / max(1, n), 3))
    return o
# ---------- Arms B / C (full page lines) ----------
def full_page(recs):
    out = {f: {} for f in ("name", "amount", "words", "date")}; out["chequeNumber"] = {}
    for n in dev:
        rec = recs[n]; fl = e2e(rec) if not rec.get("error") else None; tf, tb = pres(rec, False), pres(rec, True); truth = FILEN(n)
        if fl is not None:
            x = fl["chequeNumber"]; out["chequeNumber"][n] = dict(e2e=(x.status == "DETECTED" and x.value == truth), pres_full=any(truth in dg(t) for t in tf))
        else: out["chequeNumber"][n] = dict(e2e=False, pres_full=False)
        if n not in GT or rec.get("error"): continue
        for f, key, kmax in (("name", "payeeName", 3), ("words", "amountWords", 4), ("amount", "amountNumeric", 0), ("date", "chequeDate", 0)):
            if not scorable(n, f): continue
            g = GT[n][COL[f]]; r = {}
            if kmax: r["cer_full"], r["cer_band"] = best_cer(g, tf, kmax), best_cer(g, tb, kmax); r["pres_full"], r["pres_band"] = r["cer_full"] == 0, r["cer_band"] == 0
            elif f == "amount": r["pres_full"], r["pres_band"] = any(g in dg(t) for t in tf), any(g in dg(t) for t in tb)
            else: y, m, d = g.split("-"); r["pres_full"], r["pres_band"] = any(d + m + y in dg(t) for t in tf), any(d + m + y in dg(t) for t in tb)
            x = fl[key]; v = x.value if x.status == "DETECTED" else None
            r["e2e"] = False if v is None else (num(v) is not None and num(v) == num(g)) if f == "amount" else (nt(v) == nt(g)) if kmax else v == g
            out[f][n] = r
    return out
def fp_agg(res):
    o = {}
    for f, rows in res.items():
        if f == "chequeNumber":
            n = len(rows); o[f] = dict(n=n, e2e=wilson_s(sum(r["e2e"] for r in rows.values()), n), pres_full=wilson_s(sum(r["pres_full"] for r in rows.values()), n)); continue
        n = len(rows); d = dict(n_scorable=n)
        for k in ("e2e", "pres_full", "pres_band"): d[k] = wilson_s(sum(bool(r[k]) for r in rows.values()), n)
        if any("cer_band" in r for r in rows.values()):
            for k in ("cer_full", "cer_band"): v = [r[k] for r in rows.values()]; d["mean_" + k] = round(sum(v) / max(1, len(v)), 3); d["near_le_0.2_" + k] = sum(x <= 0.2 for x in v)
        o[f] = d
    return o
def pair_binary(base, cand, keys):
    o = {}
    for f in base:
        for k in keys:
            idx = [n for n in base[f] if n in cand[f] and k in base[f][n]]; b = sum(bool(base[f][n][k]) and not cand[f][n][k] for n in idx); c = sum(bool(cand[f][n][k]) and not base[f][n][k] for n in idx)
            o[f"{f}/{k}"] = dict(n=len(idx), only_baseline_right=b, only_candidate_right=c, mcnemar_p=mcnemar_exact_p(b, c))
    return o
def pair_cer(base, cand, key):
    o = {}
    for f in ("name", "words"):
        idx = [n for n in base[f] if n in cand[f]]; d = [cand[f][n][key] - base[f][n][key] for n in idx]
        o[f"{f}/{key}"] = dict(n=len(idx), mean_diff_candidate_minus_baseline=round(sum(d) / max(1, len(d)), 4), boot95=boot(d, CFG["seeds"]["bootstrap"], CFG["bootstrap_resamples"]))
    return o
# ---------- self-test: plumbing only, label-built synthetic lines/crops (no OCR) ----------
if selftest:
    recs = {}
    for n in dev:
        W, H = 2000, 1000; box = lambda y: [[100, y], [900, y], [900, y + 30], [100, y + 30]]; L = [(FILEN(n) + " 500210012", 900)]
        if n in GT:
            g = GT[n]; y, m, d = g["date"].split("-")
            if "?" not in g["date"]: L.append((f"{d}{m}{y}", 90))
            if "?" not in g["payee_name"]: L.append(("Pay " + g["payee_name"], 250))
            L.append((g["amount_in_words"], 330))
            if "?" not in g["amount_in_figures"]: L.append((f"₹ {g['amount_in_figures']}/-", 400))
        recs[n] = dict(filename=n, error=None, width=W, height=H, lines=[dict(text=t, conf=0.99, poly=box(yy)) for t, yy in L])
    r = full_page(recs); a = fp_agg(r)
    print("B/C selftest", {f: (v["e2e"]["correct"], v["e2e"]["n"]) if "e2e" in v else None for f, v in a.items()}, "chequeNumber pres", a["chequeNumber"]["pres_full"]["correct"], a["chequeNumber"]["pres_full"]["n"])
    ac = {f"{FILEN(n)}_{f}.png": dict(text=(GT[n][COL[f]] if n in GT and f == "name" else (GT[n]["amount_in_figures"] if n in GT and f == "amount" else (("".join(reversed(GT[n]["date"].split("-"))) if n in GT else "")))), error=None) for n in dev for f in ("date", "amount", "name")}
    print("A selftest", {f: (v["exact"]["correct"], v["exact"]["n"]) for f, v in a_agg(arm_a(ac)).items()}); sys.exit(0)
# ---------- real scoring (runs once, after all runs are finished) ----------
results = {}
mf = json.load(open(OUT / "crops_manifest.json"))["crops"]
for m in CFG["recognisers"]:
    p = RAW / f"A_{m}.jsonl"
    if p.exists(): recs = {r["id"]: r for r in map(json.loads, open(p))}; assert set(recs) == set(mf); results[f"A_{m}"] = dict(summary=a_agg(arm_a(recs)), raw=arm_a(recs))
    for arm in ("B", "C"):
        p = RAW / f"{arm}_{m}.jsonl"
        if arm == "C" and m == "en_mobile": continue
        if p.exists():
            recs = {r["filename"]: r for r in map(json.loads, open(p))}; assert list(recs) == dev; fp = full_page(recs); results[f"{arm}_{m}"] = dict(summary=fp_agg(fp), raw=fp)
paired = {}
if "A_en_mobile" in results:
    for m in ("v6_small", "v6_medium"):
        if f"A_{m}" in results:
            b, c = results["A_en_mobile"]["raw"], results[f"A_{m}"]["raw"]
            for f in b:
                idx = [n for n in b[f] if n in c[f]]; bb = sum(b[f][n][0] and not c[f][n][0] for n in idx); cc = sum(c[f][n][0] and not b[f][n][0] for n in idx); d = [c[f][n][1] - b[f][n][1] for n in idx]
                paired[f"A_{m}_vs_en_mobile/{f}"] = dict(n=len(idx), only_baseline_exact=bb, only_candidate_exact=cc, mcnemar_p=mcnemar_exact_p(bb, cc), mean_cer_diff=round(sum(d) / max(1, len(d)), 4), boot95=boot(d, CFG["seeds"]["bootstrap"], CFG["bootstrap_resamples"]))
if "B_en_mobile" in results:
    for arm, ms in (("B", ("v6_small", "v6_medium")), ("C", ("v6_small", "v6_medium"))):
        for m in ms:
            if f"{arm}_{m}" in results:
                b, c = results["B_en_mobile"]["raw"], results[f"{arm}_{m}"]["raw"]
                paired[f"{arm}_{m}_vs_B_en_mobile"] = dict(binary=pair_binary({k: v for k, v in b.items() if k != "chequeNumber"}, {k: v for k, v in c.items() if k != "chequeNumber"}, ("e2e", "pres_band")) | {"chequeNumber/e2e": pair_binary({"x": b["chequeNumber"]}, {"x": c["chequeNumber"]}, ("e2e",))["x/e2e"]}, cer=pair_cer(b, c, "cer_band"))
# diagnostic: agreement between systems on ALL 82 dev crops/pages (no labels used)
diag = {}
if "A_en_mobile" in results:
    base = {r["id"]: r["text"] for r in map(json.loads, open(RAW / "A_en_mobile.jsonl"))}
    for m in ("v6_small", "v6_medium"):
        p = RAW / f"A_{m}.jsonl"
        if p.exists():
            o = {r["id"]: r["text"] for r in map(json.loads, open(p))}; norm = lambda s: re.sub(r"\s+", " ", s.strip().lower())
            diag[f"A_{m}_vs_en_mobile"] = dict(n=len(o), identical=sum(norm(o[k]) == norm(base[k]) for k in o), mean_cer_between=round(sum(lev(norm(base[k]), norm(o[k])) / max(1, len(norm(base[k]))) for k in o) / len(o), 3))
meta = {p.stem[4:]: json.load(open(p)) for p in OUT.glob("run_*.json")}
(OUT / "m38_results.json").write_text(json.dumps(dict(protocol="M3.8-1", gt_sha256=sha("/gt/dev40_ground_truth.csv"), systems={k: dict(summary=v["summary"]) for k, v in results.items()}, paired=paired, diagnostics=diag, runs=meta,
    per_item_outcomes_no_text={k: {f: ({n: (list(r) if isinstance(r, tuple) else r) for n, r in rows.items()} if isinstance(rows, dict) else rows) for f, rows in v["raw"].items()} for k, v in results.items()}), indent=1, default=str))
for k, v in results.items():
    print("==", k)
    for f, d in v["summary"].items(): print(" ", f, json.dumps({a: (f"{b['correct']}/{b['n']}" if isinstance(b, dict) and "correct" in b else b) for a, b in d.items()}))
print("paired entries", len(paired), "| diagnostics", len(diag))
