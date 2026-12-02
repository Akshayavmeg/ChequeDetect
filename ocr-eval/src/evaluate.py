"""Score raw engine outputs against ground truth and write results/summary.{json,md}.

Track B ("crops")  = recognition-only on the ground-truth field regions -> cleanest engine-vs-engine comparison.
Track A ("page")   = whole-page OCR + one shared rule-based extractor -> end-to-end indicator.
Metrics: per-field exact match (+Wilson 95% CI), complete-cheque accuracy, CER, confidence calibration, latency.
"""
from __future__ import annotations

import argparse
import json
from pathlib import Path

from common import FIELDS, cer, normalise, percentile, raw_norm, wilson
from extract_fields import extract

TIERS = ["clean", "moderate", "severe"]
BUCKETS = [(0.0, 0.5), (0.5, 0.8), (0.8, 0.9), (0.9, 0.95), (0.95, 1.01)]


def load_jsonl(p: Path) -> list[dict]:
    return [json.loads(l) for l in p.read_text(encoding="utf-8").splitlines() if l.strip()]


def score(mode: str, rows: list[dict], labels: dict[str, dict]) -> dict:
    """Return per-tier aggregates. Each field outcome: (correct, cer, conf, truth_missing, hallucinated)."""
    agg = {t: {"fields": {f: {"n": 0, "k": 0, "cer": []} for f in FIELDS}, "cheques": 0, "complete": 0, "complete_present_only": 0,
               "times": [], "per_crop_ms": [], "conf": [], "missing_n": 0, "missing_hallu": 0, "hard": {"n": 0, "k": 0}}
           for t in TIERS + ["all"]}
    for r in rows:
        lab = labels[r["id"]]
        tier = lab["tier"]
        preds: dict[str, tuple[str | None, float | None]]
        if mode == "crops":
            preds = {f: (c["text"], c["conf"]) for f, c in r["crops"].items()}
        else:
            preds = extract(r["items"], r["size"][0], r["size"][1])
        ok_all, ok_present = True, True
        for t in (tier, "all"):
            agg[t]["cheques"] += 1
            agg[t]["times"].append(r["time_s"])
            if mode == "crops":
                agg[t]["per_crop_ms"] += [c["time_s"] * 1000 for c in r["crops"].values()]
        for f in FIELDS:
            truth = lab["fields"][f]
            pv, pc = preds.get(f, (None, None))
            if truth is None:  # missing on the cheque
                hallu = normalise(f, pv) is not None
                if mode == "page":
                    ok_all &= not hallu
                    for t in (tier, "all"):
                        agg[t]["missing_n"] += 1
                        agg[t]["missing_hallu"] += hallu
                continue
            tn, pn = normalise(f, truth), normalise(f, pv)
            ok = pn is not None and pn == tn
            e = 0.0 if ok else cer(tn, raw_norm(f, pv))
            ok_all &= ok
            ok_present &= ok
            for t in (tier, "all"):
                a = agg[t]["fields"][f]
                a["n"] += 1
                a["k"] += ok
                a["cer"].append(e)
                if pc is not None:
                    agg[t]["conf"].append((float(pc), bool(ok)))
                if lab["field_status"][f] == "hard":
                    agg[t]["hard"]["n"] += 1
                    agg[t]["hard"]["k"] += ok
        for t in (tier, "all"):
            agg[t]["complete"] += ok_all
            agg[t]["complete_present_only"] += ok_present
    return agg


def pct(k: int, n: int) -> str:
    if n == 0:
        return "n/a"
    lo, hi = wilson(k, n)
    return f"{100 * k / n:.1f} ({100 * lo:.0f}-{100 * hi:.0f})"


def summarise(agg: dict) -> dict:
    out = {}
    for t, a in agg.items():
        n_f = sum(v["n"] for v in a["fields"].values())
        k_f = sum(v["k"] for v in a["fields"].values())
        cers = [c for v in a["fields"].values() for c in v["cer"]]
        conf = a["conf"]
        hi = [c for c in conf if c[0] >= 0.9]
        out[t] = {
            "cheques": a["cheques"],
            "per_field": {f: {"n": v["n"], "k": v["k"], "acc": v["k"] / v["n"] if v["n"] else None, "ci": wilson(v["k"], v["n"]),
                              "cer": sum(v["cer"]) / len(v["cer"]) if v["cer"] else None} for f, v in a["fields"].items()},
            "field_accuracy_overall": {"n": n_f, "k": k_f, "acc": k_f / n_f if n_f else None, "ci": wilson(k_f, n_f)},
            "complete_cheque": {"k": a["complete"], "n": a["cheques"], "ci": wilson(a["complete"], a["cheques"])},
            "complete_cheque_present_fields_only": {"k": a["complete_present_only"], "n": a["cheques"], "ci": wilson(a["complete_present_only"], a["cheques"])},
            "cer_mean": sum(cers) / len(cers) if cers else None,
            "latency_s": {"mean": sum(a["times"]) / len(a["times"]) if a["times"] else None, "p50": percentile(a["times"], 0.5), "p95": percentile(a["times"], 0.95)},
            "per_crop_ms_mean": sum(a["per_crop_ms"]) / len(a["per_crop_ms"]) if a["per_crop_ms"] else None,
            "missing_field_false_positive": {"k": a["missing_hallu"], "n": a["missing_n"]},
            "hard_fields": a["hard"],
            "confidence": {"mean_when_correct": _m([c for c, ok in conf if ok]), "mean_when_wrong": _m([c for c, ok in conf if not ok]),
                           "auto_accept_ge_0.90": {"share": len(hi) / len(conf) if conf else None, "precision": (sum(ok for _, ok in hi) / len(hi)) if hi else None},
                           "buckets": [{"range": f"{lo:.2f}-{min(h, 1):.2f}", "n": sum(lo <= c < h for c, _ in conf),
                                        "acc": (sum(ok for c, ok in conf if lo <= c < h) / max(1, sum(lo <= c < h for c, _ in conf)))} for lo, h in BUCKETS]},
        }
    return out


def _m(xs):
    return sum(xs) / len(xs) if xs else None


def md_tables(name: str, mode: str, s: dict, meta: dict) -> str:
    L = [f"#### {name} - {'recognition-only on field crops (Track B)' if mode == 'crops' else 'whole page + shared extractor (Track A)'}", ""]
    L += ["| Field | Clean | Moderate | Severe | All |", "|---|---|---|---|---|"]
    for f in FIELDS:
        row = [pct(s[t]["per_field"][f]["k"], s[t]["per_field"][f]["n"]) for t in TIERS + ["all"]]
        L.append(f"| {f} | " + " | ".join(row) + " |")
    L.append("| **All fields** | " + " | ".join(pct(s[t]["field_accuracy_overall"]["k"], s[t]["field_accuracy_overall"]["n"]) for t in TIERS + ["all"]) + " |")
    key = "complete_cheque_present_fields_only" if mode == "crops" else "complete_cheque"
    L.append("| **Complete cheque** | " + " | ".join(pct(s[t][key]["k"], s[t][key]["n"]) for t in TIERS + ["all"]) + " |")
    L.append("| CER (mean) | " + " | ".join(f"{100 * (s[t]['cer_mean'] or 0):.1f}%" for t in TIERS + ["all"]) + " |")
    L.append("| Latency per cheque mean / p95 (s) | " + " | ".join(f"{s[t]['latency_s']['mean']:.2f} / {s[t]['latency_s']['p95']:.2f}" for t in TIERS + ["all"]) + " |")
    if mode == "page":
        L.append("| Missing fields wrongly filled | " + " | ".join(f"{s[t]['missing_field_false_positive']['k']}/{s[t]['missing_field_false_positive']['n']}" for t in TIERS + ["all"]) + " |")
    c = s["all"]["confidence"]
    L += ["", f"Accuracy cells are `% (95% Wilson CI)`. Confidence: mean {c['mean_when_correct'] and round(c['mean_when_correct'], 3)} when correct vs "
          f"{c['mean_when_wrong'] and round(c['mean_when_wrong'], 3)} when wrong; confidence>=0.90 covers "
          f"{100 * (c['auto_accept_ge_0.90']['share'] or 0):.0f}% of fields with precision {100 * (c['auto_accept_ge_0.90']['precision'] or 0):.1f}%.",
          f"Load {meta['load_s']}s, first inference {meta['first_inference_s']}s, RSS after load {meta['rss_after_load_mb']} MB, peak RSS {meta['peak_rss_mb']} MB.", ""]
    return "\n".join(L)


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--data", default="/w/data")
    ap.add_argument("--raw", default="/w/results/raw")
    ap.add_argument("--out", default="/w/results")
    a = ap.parse_args()
    labels = {p.stem: json.loads(p.read_text()) for p in sorted((Path(a.data) / "labels").glob("*.json"))}
    summary, md = {}, ["# Stage 0 scored results (generated by evaluate.py)", ""]
    for jl in sorted(Path(a.raw).glob("*.jsonl")):
        eng, mode = jl.stem.rsplit("_", 1) if jl.stem.endswith(("_page", "_crops")) else (jl.stem, "page")
        if not jl.with_suffix(".meta.json").exists():  # run still in progress
            continue
        meta = json.loads(jl.with_suffix(".meta.json").read_text())
        rows = load_jsonl(jl)
        s = summarise(score(mode, rows, labels))
        summary[f"{eng}/{mode}"] = {"meta": meta, "scores": s}
        md.append(md_tables(f"{eng}", mode, s, meta))
    Path(a.out).mkdir(parents=True, exist_ok=True)
    (Path(a.out) / "summary.json").write_text(json.dumps(summary, indent=1), encoding="utf-8")
    (Path(a.out) / "summary.md").write_text("\n".join(md), encoding="utf-8")
    print(f"scored {len(summary)} runs -> {a.out}/summary.md")


if __name__ == "__main__":
    main()
