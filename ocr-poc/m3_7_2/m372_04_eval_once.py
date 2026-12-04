"""M3.7-2 ONE-SHOT evaluation (frozen rules). Verifies frozen hashes, takes an exclusive lock (refuses a second run), then scores cheque-number and strict-IFSC
on DEV and TEST separately for hybrid and standard from the EXISTING raw OCR output. No OCR, no tuning, numbers only."""
import collections, datetime, hashlib, json, re, statistics as st, sys, zipfile
import xml.etree.ElementTree as ET
from pathlib import Path
import numpy as np, cv2
M = Path("/m372"); sha = lambda p: hashlib.sha256(Path(p).read_bytes()).hexdigest()
fr = json.load(open(M / "FROZEN_M3_7_2.json"))
bad = [n for n, h in fr["files"].items() if sha(n) != h] + [n for n, h in fr["data_files"].items() if sha(n) != h]
if bad: sys.exit(f"ABORT: frozen item changed: {bad}")
lock = M / "TEST_EVALUATED.lock"
with open(lock, "x") as fh: fh.write(datetime.datetime.now().isoformat())          # FileExistsError on a second run -> the test set is evaluated exactly once
from m372_common import *; from m372_rules import *; from idrbt_text_lib import wilson, mcnemar_exact_p, lev, predict_bank, BANKS
cfg = json.load(open("/poc/m372/m372_config.json")); CODES = cfg["bank_codes_used_for_proxy"]
ns = {"m": "http://schemas.openxmlformats.org/spreadsheetml/2006/main"}
with zipfile.ZipFile(D / "DATA.xlsx") as z:
    sst = ["".join(t.text or "" for t in si.iter("{%s}t" % ns["m"])) for si in ET.fromstring(z.read("xl/sharedStrings.xml")).findall("m:si", ns)]; rows = []
    for r in ET.fromstring(z.read("xl/worksheets/sheet1.xml")).find("m:sheetData", ns):
        d = {}
        for c in r:
            v = c.find("m:v", ns); d[re.match(r"[A-Z]+", c.get("r")).group(0)] = None if v is None else (sst[int(v.text)] if c.get("t") == "s" else v.text)
        rows.append(d)
bankof = {re.sub(r"\.0$", "", r["A"]).strip().lstrip("0"): (r["H"] or "").strip().upper() for r in rows[1:]}
GTb = lambda f: bankof[gt_cheque(f).lstrip("0")]
rate = lambda k, n: dict(k=k, n=n, rate=round(k / n, 3) if n else None, ci95=wilson(k, n))
SPL = {"dev": DEV, "test": TEST, "all": DEV + TEST}; R = {i: load(i, DEV + TEST, with_poly=True) for i in ("hybrid", "standard")}
def line_in_box(f, poly, box="ifsc"):
    H, W = int(ann[f]["image_height"]), int(ann[f]["image_width"]); x0, y0, x1, y1 = [int(round(float(ann[f][f"{box}_{k}"]))) for k in ("xmin", "ymin", "xmax", "ymax")]
    m = np.zeros((H, W), np.uint8); cv2.fillPoly(m, [np.round(np.array(poly)).astype(np.int32)], 1); a = m.sum(); return bool(a and m[y0:y1, x0:x1].sum() / a >= 0.5)
per = {i: {} for i in R}
for impl in R:
    for f in DEV + TEST:
        L = R[impl][f]; gt = gt_cheque(f); v, conf, nc = select_cheque_number(L)
        allruns = [m.group() for l in L for m in re.finditer(r"\d+", l[0])]
        presence = "A_standalone_6digit_run" if gt in allruns else "B_inside_longer_run" if any(gt in r for r in allruns) else "D_one_digit_misread" if any(len(r) == 6 and lev(r, gt) == 1 for r in allruns) else "E_absent_from_OCR"
        cands = strict_ifsc_candidates(L); sel = select_ifsc(L); sv = sel[0] if sel else None
        pref = sv[:4] if sv else None; known = set(CODES.values())
        per[impl][f] = dict(cn_pred=v, cn_ok=v == gt, cn_conf=conf, cn_nc=nc, presence=presence, ifsc_n=len(cands), ifsc_distinct=len({c[0] for c in cands}), ifsc_found=sel is not None,
            ifsc_sel_in_box=bool(sel) and line_in_box(f, L[sel[2]][4]), ifsc_any_in_box=any(line_in_box(f, L[c[2]][4]) for c in cands), ifsc_any_outside=any(not line_in_box(f, L[c[2]][4]) for c in cands),
            ifsc_consistent=bool(pref) and pref == CODES[GTb(f)], ifsc_known_other=bool(pref) and pref in known and pref != CODES[GTb(f)], ifsc_unmapped=bool(pref) and pref not in known,
            bank_K=predict_bank([(l[0], l[1], l[2]) for l in L], None, True, False), bank_I=predict_bank([(l[0], l[1], l[2]) for l in L], sv, False, True), bank_KI=predict_bank([(l[0], l[1], l[2]) for l in L], sv, True, True))
res = {"protocol": "M3.7-2", "evaluated_at": datetime.datetime.now().isoformat(timespec="seconds"), "frozen_hash_check": "passed", "pipelines": {}}
for impl in R:
    P = {}
    for sp, names in SPL.items():
        pp = [per[impl][f] for f in names]; n = len(pp); cn = {}
        pr = [x for x in pp if x["cn_pred"] is not None]
        cn["exact_match"] = rate(sum(x["cn_ok"] for x in pp), n); cn["predicted"] = rate(len(pr), n); cn["precision_when_predicted"] = rate(sum(x["cn_ok"] for x in pr), len(pr))
        cn["correct_number_present_in_OCR_output"] = rate(sum(x["presence"] in ("A_standalone_6digit_run", "B_inside_longer_run") for x in pp), n)
        cn["failure_breakdown"] = dict(collections.Counter("correct" if x["cn_ok"] else "no_candidate_in_band" if x["cn_pred"] is None else ("wrong_selected__correct_number_present" if x["presence"] in ("A_standalone_6digit_run", "B_inside_longer_run") else "wrong_selected__correct_number_absent_from_OCR") for x in pp))
        cn["presence_categories"] = dict(collections.Counter(x["presence"] for x in pp))
        cn["confidence"] = dict(mean_correct=round(st.mean([x["cn_conf"] for x in pr if x["cn_ok"]]), 3) if any(x["cn_ok"] for x in pr) else None, mean_wrong=round(st.mean([x["cn_conf"] for x in pr if not x["cn_ok"]]), 3) if any(not x["cn_ok"] for x in pr) else None)
        cn["per_bank"] = {b: rate(sum(per[impl][f]["cn_ok"] for f in names if GTb(f) == b), sum(1 for f in names if GTb(f) == b)) for b in BANKS}
        ifs = dict(strict_format_found_page=rate(sum(x["ifsc_found"] for x in pp), n), not_found_unknown=sum(not x["ifsc_found"] for x in pp),
                   strict_found_in_annotated_IFSC_box=rate(sum(x["ifsc_any_in_box"] for x in pp), n), selected_candidate_inside_box=rate(sum(x["ifsc_sel_in_box"] for x in pp if x["ifsc_found"]), sum(x["ifsc_found"] for x in pp)),
                   FP_indicator_pages_with_candidate_outside_box=rate(sum(x["ifsc_any_outside"] for x in pp), n), FP_indicator_pages_with_more_than_one_distinct_candidate=rate(sum(x["ifsc_distinct"] > 1 for x in pp), n),
                   BANK_CODE_CONSISTENT_PROXY_not_verified_IFSC_accuracy=rate(sum(x["ifsc_consistent"] for x in pp), n),
                   consistent_among_found=rate(sum(x["ifsc_consistent"] for x in pp), sum(x["ifsc_found"] for x in pp)), prefix_known_but_other_bank=sum(x["ifsc_known_other"] for x in pp), prefix_unmapped_not_one_of_4_known=sum(x["ifsc_unmapped"] for x in pp),
                   per_bank_consistent={b: rate(sum(per[impl][f]["ifsc_consistent"] for f in names if GTb(f) == b), sum(1 for f in names if GTb(f) == b)) for b in BANKS})
        bk = {}
        for var in ("K", "I", "KI"):
            key = f"bank_{var}"; bk[var] = dict(accuracy=rate(sum(per[impl][f][key] == GTb(f) for f in names), n), unknown=sum(per[impl][f][key] == "UNKNOWN" for f in names),
                                               per_bank_recall={b: rate(sum(per[impl][f][key] == b for f in names if GTb(f) == b), sum(1 for f in names if GTb(f) == b)) for b in BANKS})
        bk["majority_baseline"] = round(max(collections.Counter(GTb(f) for f in names).values()) / n, 3)
        P[sp] = dict(cheque_number=cn, ifsc_strict=ifs, bank_name_verified_GT_with_strict_ifsc_prefix_circularity_noted=bk)
    res["pipelines"][impl] = P
cmp = {}
for sp, names in SPL.items():
    def pair(key):
        a, b = per["hybrid"], per["standard"]; both = sum(a[f][key] and b[f][key] for f in names); oh = sum(a[f][key] and not b[f][key] for f in names); os_ = sum(b[f][key] and not a[f][key] for f in names)
        return dict(both=both, only_hybrid=oh, only_standard=os_, neither=len(names) - both - oh - os_, mcnemar_exact_p=mcnemar_exact_p(oh, os_))
    cmp[sp] = dict(cheque_number_correct=pair("cn_ok"), ifsc_bank_code_consistent=pair("ifsc_consistent"), ifsc_strict_found=pair("ifsc_found"),
                   same_cheque_number_prediction_share=round(sum(per["hybrid"][f]["cn_pred"] == per["standard"][f]["cn_pred"] for f in names) / len(names), 3))
res["hybrid_vs_standard_same_rule"] = cmp
gen = {}
for impl in R:
    d, t = res["pipelines"][impl]["dev"]["cheque_number"]["exact_match"], res["pipelines"][impl]["test"]["cheque_number"]["exact_match"]
    gen[impl] = dict(dev_rate=d["rate"], test_rate=t["rate"], test_ci95=t["ci95"], dev_inside_test_ci=t["ci95"][0] <= d["rate"] <= t["ci95"][1], test_at_least_50pct=t["rate"] >= 0.5)
    gen[impl]["generalises_by_preregistered_criterion"] = gen[impl]["dev_inside_test_ci"] and gen[impl]["test_at_least_50pct"]
res["generalisation_check_preregistered"] = gen
res["processing_stats_from_M3_7_runs"] = {i: {k: json.load(open(f"/out/text_eval/run_{i}.json")).get(k) for k in ("failure_count", "images_with_zero_lines", "latency_s", "peak_rss_mb", "determinism")} for i in R}
(M / "m372_results.json").write_text(json.dumps(res, indent=1)); print("results written; lock created:", lock.name)
