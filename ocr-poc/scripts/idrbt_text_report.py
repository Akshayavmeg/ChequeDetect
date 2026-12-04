"""Render text_eval_metrics.json into TEXT_EVAL_REPORT.md. Numbers only; fixed caveat headers so results can't be mis-read."""
import json, sys
from pathlib import Path
d = Path(sys.argv[1] if len(sys.argv) > 1 else "/out/text_eval"); m = json.load(open(d / "text_eval_metrics.json"))
f = lambda r: "n/a" if r is None or r.get("rate") is None else f"{r['k']}/{r['n']} = {100*r['rate']:.1f}% (95% CI {100*r['ci95'][0]:.0f}-{100*r['ci95'][1]:.0f}%)"
L = ["# M3.7 text recognition evaluation: IDRBT, 112 original images", "",
     "> Reading guide. **Verified ground truth** = cheque number and bank name only. **PROXY** = IFSC format / bank-code consistency, NOT accuracy. **DIAGNOSTIC** = payee/amount term presence from probable xlsx metadata, NOT accuracy. Date and account number have no labels. Raw OCR text is stored outside OneDrive and is not in this report. No 95% claim is made or implied.", ""]
for impl, P in m["pipelines"].items():
    cn, bk = P["A_cheque_number_VERIFIED"], P["A_bank_name_VERIFIED"]
    L += [f"## {impl}", "", "### A. End-to-end page extraction vs VERIFIED ground truth", "",
          f"- Cheque number exact match: {f(cn['exact_match'])}; predicted at all: {f(cn['predicted'])}; precision when predicted: {f(cn['precision_when_predicted'])}",
          f"- Correct number among candidate 6-digit runs: {f(cn['gt_present_among_candidates'])}; lenient digit-substring presence (diagnostic): {f(cn['lenient_digit_substring_presence_DIAGNOSTIC'])}",
          f"- Confidence of chosen candidate: mean {cn['confidence']['mean_correct']} when correct vs {cn['confidence']['mean_wrong']} when wrong; correct among conf>=0.95: {cn['confidence']['correct_at_conf_ge_0_95'][0]}/{cn['confidence']['correct_at_conf_ge_0_95'][1]}",
          f"- Proposed split (descriptive): dev {f(cn['by_proposed_split']['dev'])}; test {f(cn['by_proposed_split']['test'])}", "",
          f"Bank name classification (majority-class baseline = {100*bk['majority_class_baseline']['share']:.1f}%, so accuracy must be read against it):", "",
          "| Variant | Accuracy | Macro recall | UNKNOWN rate |", "|---|---|---|---|"]
    L += [f"| {v} | {f(x['accuracy'])} | {x['macro_recall']} | {f(x['unknown_rate'])} |" for v, x in bk["variants"].items()]
    pr = P["A_ifsc_PROXY_not_accuracy"]
    L += ["", "IFSC (PROXY, not accuracy): " + f"strict format found {f(pr['strict_format_found'])}; relaxed (5th char O->0) {f(pr['relaxed_format_found'])}; bank code consistent with verified bank {f(pr['bank_code_consistent_with_verified_bank'])}", "",
          "### B. Region-conditioned recognition (GT IFSC box, PROXY)", "", f"- format found {f(P['B_ifsc_in_GT_box_PROXY']['format_found'])}; bank code consistent {f(P['B_ifsc_in_GT_box_PROXY']['bank_code_consistent'])}", "",
          "### C. DIAGNOSTIC only: term presence of probable xlsx metadata (NOT accuracy)", "", "| Part vs region | Presence>=0.8 | Control presence | Mean sim | Control sim | n |", "|---|---|---|---|---|---|"]
    L += [f"| {k} | {v['presence_ge_0_8']} | {v['control_presence_ge_0_8']} | {v['mean_similarity']} | {v['control_mean']} | {v['n']} |" for k, v in P["C_DIAGNOSTIC_payee_amount_not_accuracy"]["terms"].items()]
    c = P["D_confidence_lines_NOT_accuracy"]; e = P["E_latency_failures"]
    L += ["", f"Name region non-empty: {f(P['C_DIAGNOSTIC_payee_amount_not_accuracy']['name_region_nonempty'])}; amount region has >=3 digits: {f(P['C_DIAGNOSTIC_payee_amount_not_accuracy']['amount_region_has_3plus_digits'])}", "",
          "### D. Line confidence (NOT accuracy)", "", f"- all lines: n={c['all_lines']['n']}, mean {c['all_lines']['mean']}, median {c['all_lines']['median']}", "- by GT region: " + "; ".join(f"{k}: mean {v['mean']} (n={v['lines']}, share<0.8 {v['share_lt_0_8']})" for k, v in c["by_GT_region"].items()), "",
          "### E. Latency and failures", "", f"- latency per image (s): {e['latency_s']}; peak RSS {e['peak_rss_mb']} MB; CPU cores {e['cpu_cores_used']}; wall {e['wall_s']} s",
          f"- processing failures: {e['failure_count']} {e['failures'] or ''}; images with zero recognised lines: {e['images_with_zero_lines']}; determinism: {e['determinism']}; dataset hashes unchanged after run: {e['dataset_hashes_ok_after']}", ""]
if "hybrid_vs_standard" in m:
    h = m["hybrid_vs_standard"]; a = h["line_level_agreement"]
    L += ["## Hybrid vs standard (same images)", "", "| Outcome | both | only hybrid | only standard | neither | McNemar exact p |", "|---|---|---|---|---|---|"]
    L += [f"| {k} | {v['both']} | {v['only_hybrid']} | {v['only_standard']} | {v['neither']} | {v['mcnemar_exact_p']} |" for k, v in h.items() if k != "line_level_agreement"]
    L += ["", f"Line agreement (standard is NOT ground truth): identical line count on {a['images_with_identical_line_count']}/112 images; {a['matched_lines']} matched lines; identical text {100*a['identical_text_share']:.2f}%; mean CER between them {a['mean_CER_hybrid_vs_standard_as_reference']}; mean |confidence diff| {a['mean_abs_confidence_difference']}; unmatched lines hybrid {a['unmatched_hybrid_lines']} / standard {a['unmatched_standard_lines']}"]
(d / "TEXT_EVAL_REPORT.md").write_text("\n".join(L), encoding="utf-8"); print("report written")
