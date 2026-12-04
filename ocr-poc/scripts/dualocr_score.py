"""DUALOCR-2 scorer (frozen protocol: ocr-poc/results/dual_ocr_v2/PROTOCOL.md). Prints COUNTS ONLY, never a recognised or ground-truth value.
Frozen scoring code is NOT re-typed: the eval30 functions (nt, dg, num, cer, best_cer, lines_of, yfrac, e2e, pres) and the M3.8 functions (scorable, wilson_s, boot, a_one,
arm_a, full_page, fp_agg, pair_binary, pair_cer, FILEN, COL) are extracted by AST from the hash-pinned eval30_score.py and m38_score.py. The production extractor is imported unchanged.
Modes:  selftest (label-free, invented generic fixtures)  |  preflight (GT hash + eligible counts only, no scoring)  |  score (once, after all runs; NOT used in this stage)"""
import ast, csv, hashlib, json, random, re, sys
from decimal import Decimal, InvalidOperation
from pathlib import Path

SC = dict(raw=Path("/raw"), out=Path("/out"), v2=Path("/v2"), gt=Path("/gt"), scripts=Path("/poc/scripts"), svc=Path("/svc/app"), m38=Path("/m38"), split=Path("/split"),
          stage=Path("/stage/staging_manifest.json"), cropsman=Path("/m38res/crops_manifest.json"))
SEED, RESAMPLES = 20261202, 10000
EXPECTED_N = dict(name=35, amount=38, words=32, date=40)
FIELD_LABEL = dict(name="payee", amount="amount figures", words="amount words", date="date")
EXPERIMENT_SYSTEMS = dict(RA=("S0", "S1", "S2"), RB=("S0", "S1", "S2"), F=("S0", "S1", "S3"))
sha = lambda p: hashlib.sha256(Path(p).read_bytes()).hexdigest()


def fail(msg):
    raise SystemExit("ABORT: " + msg)


def frozen_namespace(man: dict):
    """Verify the pinned scripts, then exec the frozen functions into a namespace (no labels yet)."""
    for rel in ("ocr-poc/scripts/eval30_score.py", "ocr-poc/scripts/m38_score.py", "ocr-poc/scripts/idrbt_text_lib.py", "ocr-poc/scripts/eval30_common.py", "ai-service/app/ocr/extract.py", "ai-service/app/ocr/rules.py"):
        p = SC["svc"] / rel.split("ai-service/app/", 1)[1] if rel.startswith("ai-service") else SC["scripts"] / rel.rsplit("/", 1)[1]
        if sha(p) != man["scripts_pinned"][rel]:
            fail(f"pinned script differs: {rel}")
    sys.path.insert(0, str(SC["scripts"]))
    from eval30_common import stub_settings, BODY_Y
    stub_settings()
    from idrbt_text_lib import lev, wilson, mcnemar_exact_p
    from app.ocr.extract import extract_fields
    ns = dict(extract_fields=extract_fields, BODY_Y=BODY_Y, F=["chequeNumber", "amountNumeric", "amountWords", "chequeDate", "payeeName"], re=re, random=random, Decimal=Decimal,
              InvalidOperation=InvalidOperation, lev=lev, wilson=wilson, mcnemar_exact_p=mcnemar_exact_p, CFG={"seeds": {"bootstrap": SEED}, "bootstrap_resamples": RESAMPLES})
    wanted = {"eval30_score.py": ({"nt", "dg", "num", "cer", "best_cer", "lines_of", "yfrac", "e2e", "pres"}, "eval30_score.py"),
              "m38_score.py": ({"FILEN", "COL", "scorable", "wilson_s", "boot", "a_one", "arm_a", "full_page", "fp_agg", "pair_binary", "pair_cer"}, "m38_score.py")}
    for fname, (names, label) in wanted.items():
        for node in ast.parse((SC["scripts"] / fname).read_text(encoding="utf-8")).body:
            tgt = [t.id for t in node.targets if isinstance(t, ast.Name)] if isinstance(node, ast.Assign) else ([node.name] if isinstance(node, ast.FunctionDef) else [])
            if names & set(tgt):
                exec(compile(ast.Module([node], []), label, "exec"), ns)
    missing = [n for n in sorted(wanted["eval30_score.py"][0] | wanted["m38_score.py"][0]) if n not in ns]
    if missing:
        fail(f"frozen functions not found: {missing}")
    return ns


def bind_labels(ns, GT: dict, dev: list, labelled: list):
    ns["GT"], ns["dev"], ns["lab"] = GT, dev, labelled
    return ns


# ---- diagnostics (counting definitions of protocol section 2a, applied to recognised text) ----------------------------------------------------
def begins_with_pay(text, nt):
    return nt(text).startswith("pay")


def has_bearer_or_order(text, nt):
    t = nt(text)
    return "bearer" in t or "order" in t.split()


def merged_line(text, nt):
    t = nt(text)
    return t.startswith("pay ") and len(t) > 8


def lone_pay(text, nt):
    return nt(text) == "pay"


# ---- aggregation (new orchestration only; every per-item decision is the frozen code) --------------------------------------------------------
def ra_summary(ns, recs: dict) -> dict:
    rows = ns["arm_a"](recs); ws = ns["wilson_s"]
    out = {}
    for f in ("date", "amount"):
        r = rows[f]; n = len(r)
        out[f] = dict(n_scorable=n, exact=ws(sum(x[0] for x in r.values()), n), present=ws(sum(x[2] for x in r.values()), n), mean_cer=round(sum(x[1] for x in r.values()) / max(1, n), 3))
    r = rows["name"]; n = len(r)   # payee: exact match is deliberately NOT reported (protocol section 4)
    out["name"] = dict(n_scorable=n, present=ws(sum(x[2] for x in r.values()), n), mean_cer=round(sum(x[1] for x in r.values()) / max(1, n), 3))
    names = [i for i in recs if i.endswith("_name.png")]
    out["payee_reads_beginning_with_pay"] = dict(count=sum(begins_with_pay(recs[i]["text"], ns["nt"]) for i in names), of=len(names),
                                                 contain_bearer_or_order=sum(has_bearer_or_order(recs[i]["text"], ns["nt"]) for i in names))
    out["empty_reads"] = sum(1 for r_ in recs.values() if not r_["text"].strip()); out["failures"] = sum(1 for r_ in recs.values() if r_.get("error"))
    return out, rows


def full_summary(ns, recs: dict) -> dict:
    fp = ns["full_page"](recs); agg = ns["fp_agg"](fp); nt = ns["nt"]
    ok = [r for r in recs.values() if not r.get("error")]
    diag = dict(regions_found=sum(len(r["lines"]) for r in ok), images_with_no_text=sum(1 for r in ok if not r["lines"]), failures=len(recs) - len(ok),
                images_with_merged_pay_line=sum(1 for r in ok if any(merged_line(l["text"], nt) for l in r["lines"])),
                images_with_lone_pay_line=sum(1 for r in ok if any(lone_pay(l["text"], nt) for l in r["lines"])),
                images_with_bearer_or_order_line=sum(1 for r in ok if any(("bearer" in nt(l["text"]) or nt(l["text"]) == "or order") for l in r["lines"])))
    return dict(summary=agg, diagnostics=diag), fp


def contrast(ns, base_fp, cand_fp, fields=("name", "amount", "words", "date")) -> dict:
    b = {k: base_fp[k] for k in fields}; c = {k: cand_fp[k] for k in fields}
    out = dict(binary=ns["pair_binary"](b, c, ("e2e", "pres_band")), cer={k: v for k, v in ns["pair_cer"](b, c, "cer_band").items()})
    out["chequeNumber/e2e"] = ns["pair_binary"]({"x": base_fp["chequeNumber"]}, {"x": cand_fp["chequeNumber"]}, ("e2e",))["x/e2e"]
    return out


def ra_contrast(ns, base_rows, cand_rows) -> dict:
    out = {}
    for f in ("date", "amount", "name"):
        idx = [n for n in base_rows[f] if n in cand_rows[f]]; d = [cand_rows[f][n][1] - base_rows[f][n][1] for n in idx]
        row = dict(n=len(idx), mean_cer_diff=round(sum(d) / max(1, len(d)), 4), boot95=ns["boot"](d, SEED, RESAMPLES))
        if f != "name":   # payee exact is not part of the evaluation
            bb = sum(base_rows[f][n][0] and not cand_rows[f][n][0] for n in idx); cc = sum(cand_rows[f][n][0] and not base_rows[f][n][0] for n in idx)
            row.update(only_baseline_exact=bb, only_candidate_exact=cc, mcnemar_p=ns["mcnemar_exact_p"](bb, cc))
        out[f] = row
    return out


def normalise_text(s):
    return re.sub(r"\s+", " ", s.strip().lower())


def determinism(ref: dict, new: dict, kind: str) -> dict:
    """Compare normalised outputs with the preserved M3.8 raw outputs (identical-count only; no text is kept)."""
    if kind == "RA":
        same = sum(normalise_text(new[i]["text"]) == normalise_text(ref[i]["text"]) for i in ref if i in new)
        return dict(items=len(ref), compared=sum(1 for i in ref if i in new), identical=same)
    same = sum([normalise_text(l["text"]) for l in new[n]["lines"]] == [normalise_text(l["text"]) for l in ref[n]["lines"]] for n in ref if n in new)
    return dict(items=len(ref), compared=sum(1 for n in ref if n in new), identical=same)


def eligible_counts(ns, GT: dict, labelled: list) -> dict:
    return {f: sum(1 for n in labelled if ns["scorable"](n, f)) for f in EXPECTED_N}


def load_raw(path: Path, key: str) -> dict:
    return {r[key]: r for r in map(json.loads, open(path, encoding="utf-8"))}


# ---- markdown (numbers only, follows RESULTS_TEMPLATE.md) -------------------------------------------------------------------------------------
def cell(d):
    return f"{d['correct']}/{d['n']}" if isinstance(d, dict) and "correct" in d else str(d)


def render_md(res: dict) -> str:
    L = ["# DUALOCR-2 results (numbers only)", "Exploratory comparison on development data whose labels were already used for model selection. No independent-improvement or 95% claim.", ""]
    L.append("## 3. Resources"); L.append("| Run | Load (s) | Mean wall (s) | p95 wall | Max wall | Mean CPU (s) | Peak RSS (MB) | cgroup peak (MB) | Failures |"); L.append("|---|---|---|---|---|---|---|---|---|")
    for tag, m in sorted(res["runs"].items()):
        L.append(f"| {tag} | {m['load_s']} | {m['wall_s'].get('mean')} | {m['wall_s'].get('p95')} | {m['wall_s'].get('max')} | {m['cpu_s'].get('mean')} | {m['peak_rss_mb']} | {m['cgroup_peak_mb']} | {len(m['failures'])} |")
    L += ["", "## 4. R-A (payee exact match is not reported)", "| System | Date exact | Amount exact | Amount present | Payee present | Payee CER | Mean CER date / amount | Payee reads beginning with the printed label |", "|---|---|---|---|---|---|---|---|"]
    for S, s in res["RA"].items():
        L.append(f"| {S} | {cell(s['date']['exact'])} | {cell(s['amount']['exact'])} | {cell(s['amount']['present'])} | {cell(s['name']['present'])} | {s['name']['mean_cer']} | {s['date']['mean_cer']} / {s['amount']['mean_cer']} | {s['payee_reads_beginning_with_pay']['count']}/{s['payee_reads_beginning_with_pay']['of']} |")
    for kind, title in (("RB", "## 5. R-B"), ("F", "## 6. F")):
        L += ["", title, "| System | Payee E2E / present | Figures E2E / present | Words E2E / present | Date E2E | Cheque number | Regions | Merged pay lines (images) |", "|---|---|---|---|---|---|---|---|"]
        for S, s in res[kind].items():
            a = s["summary"]; d = s["diagnostics"]
            L.append(f"| {S} | {cell(a['name']['e2e'])} / {cell(a['name']['pres_band'])} | {cell(a['amount']['e2e'])} / {cell(a['amount']['pres_band'])} | {cell(a['words']['e2e'])} / {cell(a['words']['pres_band'])} | {cell(a['date']['e2e'])} | {cell(a['chequeNumber']['e2e'])} | {d['regions_found']} | {d['images_with_merged_pay_line']} |")
    L += ["", "## 7. Paired comparisons (only baseline right / only candidate right; McNemar p)", "| Contrast | Field | n | Only baseline | Only candidate | p |", "|---|---|---|---|---|---|"]
    for cid, c in res["contrasts"].items():
        for k, v in c["binary"].items():
            if k.endswith("/e2e"):
                L.append(f"| {cid} | {k.split('/')[0]} | {v['n']} | {v['only_baseline_right']} | {v['only_candidate_right']} | {round(v['mcnemar_p'], 4)} |")
        v = c["chequeNumber/e2e"]; L.append(f"| {cid} | chequeNumber | {v['n']} | {v['only_baseline_right']} | {v['only_candidate_right']} | {round(v['mcnemar_p'], 4)} |")
    L += ["", "## 8. Determinism check against the preserved M3.8 outputs", json.dumps(res.get("determinism", {})), "", "Counts only. No cheque text or label value appears in this file."]
    return "\n".join(L) + "\n"


# ---- real scoring (NOT run in this stage) ---------------------------------------------------------------------------------------------------
def cross_check_staging(smf: dict, dsm: dict, split: dict, man: dict) -> dict:
    """Every staged development image is verified INDIVIDUALLY against the frozen dataset manifest, and the staging manifest must hold exactly the frozen development list and no sealed name."""
    dev, test = split["dev"], set(split["test"])
    if len(dev) != 82 or smf["dev"] != dev:
        fail("the staged development list differs from the frozen split")
    if set(smf["dev"]) & test or set(smf["images"]) & test:
        fail("a sealed image name appears in the staging manifest")
    bad = [n for n in dev if smf["images"][n] != dsm[n]["sha256"]]
    if bad:
        fail(f"{len(bad)} staged image hashes differ from the frozen dataset manifest")
    d = man["data"]
    if any(smf["images"][n] != h for n, h in d["labelled_dev_images"].items()) or smf["images"][d["warmup_image"]["file"]] != d["warmup_image"]["sha256"]:
        fail("labelled or warm-up hashes differ from the frozen manifest")
    if smf["split_sha256"] != d["split_file"]["sha256"] or smf["dataset_manifest_sha256"] != d["dataset_manifest"]["sha256"]:
        fail("staging manifest is not bound to the frozen split and dataset manifest")
    if smf["crops_manifest_sha256"] != d["m38_crops_manifest"]["sha256"] or smf["polygons_sha256"] != d["m38_b0_polygons"]["sha256"]:
        fail("staged crops manifest or polygons differ from the frozen manifest")
    return dict(dev_images_verified_individually=len(dev), mismatches=0, sealed_names_in_staging=0)


def verify_staging_inputs(man: dict) -> dict:
    """Scorer-side verification of the hardened inputs (the scorer sees the manifests only, never an image)."""
    hf = json.loads((SC["v2"] / "HARNESS_FREEZE.json").read_text(encoding="utf-8"))
    for n, h in hf["files"].items():
        if sha(SC["scripts"] / n) != h:
            fail(f"harness file changed after freezing: {n}")
    if sha(SC["stage"]) != hf["inputs"]["staging_manifest.json"]:
        fail("staging manifest differs from the harness freeze")
    d = man["data"]
    for p, h, what in ((SC["split"] / "proposed_split.json", d["split_file"]["sha256"], "split"), (SC["split"] / "dataset_manifest.json", d["dataset_manifest"]["sha256"], "dataset manifest"),
                       (SC["cropsman"], d["m38_crops_manifest"]["sha256"], "crops manifest")):
        if sha(p) != h:
            fail(f"{what} differs from the frozen manifest")
    for name, h in d["m38_reference_outputs_for_determinism_check"].items():
        if sha(SC["m38"] / name) != h:
            fail(f"M3.8 reference output differs: {name}")
    smf = json.loads(SC["stage"].read_text(encoding="utf-8"))
    return cross_check_staging(smf, json.loads((SC["split"] / "dataset_manifest.json").read_text(encoding="utf-8")), json.loads((SC["split"] / "proposed_split.json").read_text(encoding="utf-8")), man)


def load_real(man):
    import csv as _csv
    gp = SC["gt"] / "dev40_ground_truth.csv"
    if sha(gp) != man["data"]["ground_truth"]["sha256"]:
        fail("ground truth hash differs")
    GT = {r["image_filename"]: r for r in _csv.DictReader(open(gp, encoding="utf-8-sig", newline=""))}
    split = json.loads((SC["split"] / "proposed_split.json").read_text(encoding="utf-8")); dev, test = split["dev"], set(split["test"])
    labelled = list(man["data"]["labelled_dev_images"])
    if list(GT) != labelled or not set(labelled) <= set(dev) or set(labelled) & test:
        fail("labelled images must equal the manifest list and be development images")
    return GT, dev, labelled


def preflight(man):
    ns = frozen_namespace(man); GT, dev, labelled = load_real(man); bind_labels(ns, GT, dev, labelled)
    counts = eligible_counts(ns, GT, labelled)
    if counts != {f: EXPECTED_N[f] for f in EXPECTED_N}:
        fail(f"eligible counts differ from the protocol: {counts}")
    staging = verify_staging_inputs(man)
    print(json.dumps(dict(ground_truth_hash_ok=True, labelled=len(labelled), eligible_counts=counts, expected=EXPECTED_N, frozen_functions="extracted and hash-checked", staging_cross_check=staging), indent=1))
    return counts


def score(man):
    verify_staging_inputs(man)
    ns = frozen_namespace(man); GT, dev, labelled = load_real(man); bind_labels(ns, GT, dev, labelled)
    if eligible_counts(ns, GT, labelled) != EXPECTED_N:
        fail("eligible counts differ from the protocol")
    res = dict(runs={p.stem[4:]: json.loads(p.read_text()) for p in SC["out"].glob("run_*.json")}, RA={}, RB={}, F={}, contrasts={}, determinism={})
    ra_rows, fps = {}, {}
    for S in EXPERIMENT_SYSTEMS["RA"]:
        res["RA"][S], ra_rows[S] = ra_summary(ns, load_raw(SC["raw"] / f"RA_{S}.jsonl", "id"))
    for kind in ("RB", "F"):
        for S in EXPERIMENT_SYSTEMS[kind]:
            res[kind][S], fps[(kind, S)] = full_summary(ns, load_raw(SC["raw"] / f"{kind}_{S}.jsonl", "filename"))
    primary = {"P1-P4 S2 vs S0 (R-B)": (("RB", "S0"), ("RB", "S2")), "P5-P8 S3 vs S0 (F)": (("F", "S0"), ("F", "S3"))}
    secondary = {"S1 vs S0 (R-B) [secondary]": (("RB", "S0"), ("RB", "S1")), "S1 vs S0 (F) [secondary]": (("F", "S0"), ("F", "S1")), "S3 vs S2 [secondary]": (("RB", "S2"), ("F", "S3"))}
    for cid, (b, c) in {**primary, **secondary}.items():
        res["contrasts"][cid] = contrast(ns, fps[b], fps[c])
    res["contrasts_RA_secondary"] = {"S2 vs S0": ra_contrast(ns, ra_rows["S0"], ra_rows["S2"]), "S1 vs S0": ra_contrast(ns, ra_rows["S0"], ra_rows["S1"])}
    ref = dict(RA_S1="A_en_mobile.jsonl", RA_S2="A_v6_small.jsonl", RB_S1="B_en_mobile.jsonl", RB_S2="B_v6_small.jsonl")
    for k, name in ref.items():
        kind, S = k.split("_"); key = "id" if kind == "RA" else "filename"
        res["determinism"][k] = determinism(load_raw(SC["m38"] / name, key), load_raw(SC["raw"] / f"{kind}_{S}.jsonl", key), kind)
    (SC["out"] / "dualocr_results.json").write_text(json.dumps(res, indent=1, default=str))
    (SC["out"] / "RESULTS.md").write_text(render_md(res), encoding="utf-8")
    print("scored once: dualocr_results.json and RESULTS.md written (numbers only)")


# ---- label-free self-test -------------------------------------------------------------------------------------------------------------------------
def selftest():
    """Invented generic fixtures only (names such as 'Test Payee Alpha'): no real label, no cheque image, no OCR. Verifies plumbing, not accuracy."""
    man = json.loads((SC["v2"] / "MANIFEST.json").read_text(encoding="utf-8"))
    ns = frozen_namespace(man)
    ok = []
    def check(name, cond):
        ok.append(bool(cond)); print(("PASS " if cond else "FAIL ") + name)
    check("frozen functions extracted from the hash-pinned scripts", ns["full_page"].__code__.co_filename == "m38_score.py" and ns["e2e"].__code__.co_filename == "eval30_score.py")
    dev = [f"Cheque 9000{i:02d}.tif" for i in range(1, 7)]; labelled = dev[:4]
    GT = {n: dict(image_filename=n, payee_name=p, amount_in_figures=a, amount_in_words=w, date=d, reviewer_notes="") for n, (p, a, w, d) in zip(labelled, [
        ("Test Payee Alpha", "12500", "Twelve thousand five hundred", "2016-02-27"), ("Sample Name Beta", "7000", "Seven thousand", "2015-12-10"),
        ("Demo Person Gamma ?", "310?00", "Three lakh ten thousand", "2016-01-20"), ("[none]", "45000", "[?]", "2016-05-07")])}
    bind_labels(ns, GT, dev, labelled)
    check("eligibility excludes ?, [none] and [?] field by field", eligible_counts(ns, GT, labelled) == dict(name=2, amount=3, words=3, date=4))
    W, H = 2000, 1000
    def box(xf, yf):
        x, y = xf * W, yf * H; return [[x - 100, y - 15], [x + 100, y - 15], [x + 100, y + 15], [x - 100, y + 15]]
    def lines_for(n, perturb=None, merged=False):
        if n not in GT:
            return [(n[7:13] + " 500210012", 0.9, 0.5, 0.9)]
        g = GT[n]; y, m, d = g["date"].split("-"); L = [(f"{d}{m}{y}", 0.9, 0.7, 0.09), (g["amount_in_words"], 0.9, 0.5, 0.33), (f"₹ {g['amount_in_figures']}/-", 0.9, 0.8, 0.4), (n[7:13] + " 500210012", 0.9, 0.5, 0.9)]
        if "?" not in g["payee_name"] and g["payee_name"] != "[none]":
            L += [(f"Pay {g['payee_name']}", 0.9, 0.3, 0.25)] if merged else [("Pay", 0.9, 0.05, 0.25), (g["payee_name"], 0.9, 0.4, 0.25), ("or Bearer", 0.9, 0.9, 0.25)]
        if perturb == "payee":
            L = [(t.replace("Sample Name", "Sample Nme"), c, x, yy) for t, c, x, yy in L]
        if perturb == "words":
            L = [(t, c, x, yy) for t, c, x, yy in L if t != g["amount_in_words"]]
        return L
    def rec(n, perturb=None, merged=False):
        return dict(filename=n, error=None, width=W, height=H, lines=[dict(text=t, conf=c, poly=box(x, y)) for t, c, x, y in lines_for(n, perturb, merged)])
    base = {n: rec(n) for n in dev}
    cand = {n: rec(n, "payee" if n == labelled[1] else ("words" if n == labelled[2] else None), merged=(n == labelled[0])) for n in dev}
    sb, fb = full_summary(ns, base); sc_, fc = full_summary(ns, cand)
    a = sb["summary"]
    check("baseline end-to-end counts on invented lines", (a["name"]["e2e"]["correct"], a["amount"]["e2e"]["correct"], a["words"]["e2e"]["correct"], a["date"]["e2e"]["correct"], a["chequeNumber"]["e2e"]["correct"]) == (2, 3, 3, 4, 6)
          and (a["name"]["e2e"]["n"], a["amount"]["e2e"]["n"], a["words"]["e2e"]["n"], a["date"]["e2e"]["n"], a["chequeNumber"]["e2e"]["n"]) == (2, 3, 3, 4, 6))
    b = sc_["summary"]
    check("candidate misses are counted (one payee, one amount-words)", (b["name"]["e2e"]["correct"], b["words"]["e2e"]["correct"]) == (1, 2) and b["amount"]["e2e"]["correct"] == 3)
    c = contrast(ns, fb, fc)
    check("paired contrast reports discordant counts and McNemar p", c["binary"]["name/e2e"]["only_baseline_right"] == 1 and c["binary"]["name/e2e"]["only_candidate_right"] == 0 and c["binary"]["name/e2e"]["mcnemar_p"] == 1.0
          and c["binary"]["words/e2e"]["only_baseline_right"] == 1 and c["chequeNumber/e2e"]["only_baseline_right"] == 0)
    check("paired CER difference has a bootstrap interval", isinstance(c["cer"]["name/cer_band"]["boot95"], list) and len(c["cer"]["name/cer_band"]["boot95"]) == 2)
    check("counting definitions: merged and lone pay lines, bearer lines", sc_["diagnostics"]["images_with_merged_pay_line"] == 1 and sb["diagnostics"]["images_with_merged_pay_line"] == 0
          and sb["diagnostics"]["images_with_lone_pay_line"] == 2 and sb["diagnostics"]["images_with_bearer_or_order_line"] == 2)
    check("regions and failures are counted", sb["diagnostics"]["regions_found"] == sum(len(r["lines"]) for r in base.values()) and sb["diagnostics"]["failures"] == 0)
    # R-A fixture (invented crop reads)
    crops = {}
    for n in dev:
        k = n[7:13]; g = GT.get(n)
        crops[f"{k}_date.png"] = dict(id=f"{k}_date.png", text="27 02 2016" if g and g["date"] == "2016-02-27" else "00 00 0000", conf=0.8, error=None)
        crops[f"{k}_amount.png"] = dict(id=f"{k}_amount.png", text=(f"₹{g['amount_in_figures']}/-" if g and "?" not in g["amount_in_figures"] else "x"), conf=0.8, error=None)
        crops[f"{k}_name.png"] = dict(id=f"{k}_name.png", text=(f"Pay {g['payee_name']} or Bearer" if g and "?" not in g["payee_name"] and g["payee_name"] != "[none]" else ""), conf=0.8, error=None)
    ra, rows = ra_summary(ns, crops)
    check("R-A: date and amount exact counts", (ra["date"]["exact"]["correct"], ra["date"]["exact"]["n"]) == (1, 4) and (ra["amount"]["exact"]["correct"], ra["amount"]["exact"]["n"]) == (3, 3))
    check("R-A: payee exact match is not reported, only presence and CER", "exact" not in ra["name"] and ra["name"]["present"]["correct"] == 2 and ra["name"]["mean_cer"] == 0.0)
    check("R-A: label-start diagnostic counts the reads beginning with the printed label", ra["payee_reads_beginning_with_pay"]["count"] == 2 and ra["payee_reads_beginning_with_pay"]["contain_bearer_or_order"] == 2 and ra["empty_reads"] == 4)
    rc = ra_contrast(ns, rows, rows)
    check("R-A contrast with itself has no discordant items and no payee exact entry", rc["date"]["only_baseline_exact"] == 0 and "only_baseline_exact" not in rc["name"])
    # statistics and comparators
    check("McNemar and Wilson known values", abs(ns["mcnemar_exact_p"](0, 5) - 0.0625) < 1e-9 and abs(ns["wilson"](5, 10)[0] - 0.237) < 0.002 and abs(ns["wilson"](5, 10)[1] - 0.763) < 0.002)
    d1 = determinism({"a": dict(text="Foo  Bar"), "b": dict(text="x")}, {"a": dict(text="foo bar"), "b": dict(text="y")}, "RA")
    check("determinism comparator normalises case and spaces and counts differences", d1 == dict(items=2, compared=2, identical=1))
    d2 = determinism({"i": dict(lines=[dict(text="A b")])}, {"i": dict(lines=[dict(text="a  B")])}, "RB")
    check("determinism comparator on line sequences", d2["identical"] == 1)
    # rendering: numbers only
    runs = {"RA_S0": dict(load_s=1, wall_s=dict(mean=1, p95=2, max=3), cpu_s=dict(mean=1), peak_rss_mb=1, cgroup_peak_mb=None, failures={})}
    md = render_md(dict(runs=runs, RA={"S0": ra}, RB={"S0": sb}, F={"S3": sc_}, contrasts={"P": c}, determinism={"RA_S1": d1}))
    check("rendered markdown carries counts and none of the invented text", "DUALOCR-2" in md and "Alpha" not in md and "Beta" not in md and "Gamma" not in md)
    # hardened inputs: staging cross-check on invented manifests (no real name, hash or image)
    dsm = {f"Cheque 9000{i:02d}.tif": dict(sha256=f"{i:064x}") for i in range(1, 113)}
    names = [f"Cheque 9000{i:02d}.tif" for i in range(1, 83)]; sealed = [f"Cheque 9000{i:02d}.tif" for i in range(83, 113)]
    split = dict(dev=names, test=sealed)
    lab = {names[0]: dsm[names[0]]["sha256"], names[1]: dsm[names[1]]["sha256"]}
    mini = dict(data=dict(labelled_dev_images=lab, warmup_image=dict(file=names[2], sha256=dsm[names[2]]["sha256"]), split_file=dict(sha256="s"), dataset_manifest=dict(sha256="d"),
                          m38_crops_manifest=dict(sha256="c"), m38_b0_polygons=dict(sha256="p")))
    smf = dict(dev=names, images={n: dsm[n]["sha256"] for n in names}, split_sha256="s", dataset_manifest_sha256="d", crops_manifest_sha256="c", polygons_sha256="p")
    check("staging cross-check verifies all 82 development hashes individually", cross_check_staging(smf, dsm, split, mini) == dict(dev_images_verified_individually=82, mismatches=0, sealed_names_in_staging=0))
    def refused(f, *a):
        try:
            f(*a); return False
        except SystemExit:
            return True
    bad = dict(smf, images=dict(smf["images"], **{names[40]: "0" * 64}))
    check("one wrong staged hash among the 82 is refused", refused(cross_check_staging, bad, dsm, split, mini))
    check("a sealed name in the staging manifest is refused", refused(cross_check_staging, dict(smf, dev=names[:-1] + [sealed[0]]), dsm, split, mini) and refused(cross_check_staging, dict(smf, images=dict(smf["images"], **{sealed[0]: "1" * 64})), dsm, split, mini))
    check("a staging list that differs from the frozen split is refused", refused(cross_check_staging, dict(smf, dev=list(reversed(names))), dsm, split, mini))
    check("a staging manifest bound to another split is refused", refused(cross_check_staging, dict(smf, split_sha256="x"), dsm, split, mini))
    src = Path(__file__).read_text(encoding="utf-8")
    check("scorer has no network code", not re.search(r"^\s*(import|from)\s+(socket|requests|urllib|http|httpx)", src, re.M))
    print("SELFTEST", "PASS" if all(ok) else "FAIL", f"({sum(ok)}/{len(ok)})")
    return all(ok)


if __name__ == "__main__":
    mode = sys.argv[1] if len(sys.argv) > 1 else ""
    if mode == "selftest":
        sys.exit(0 if selftest() else 1)
    man = json.loads((SC["v2"] / "MANIFEST.json").read_text(encoding="utf-8"))
    if json.loads((SC["v2"] / "FREEZE.json").read_text())["files"]["MANIFEST.json"] != sha(SC["v2"] / "MANIFEST.json"):
        fail("manifest changed after freezing")
    if mode == "preflight":
        preflight(man); sys.exit(0)
    if mode == "score":
        score(man); sys.exit(0)
    sys.exit("usage: dualocr_score.py selftest | preflight | score")
