"""M3.7 scoring: raw OCR text (/raw, read-only) -> numbers only (/out/text_eval). Never prints or writes recognised text, names or numbers.
Layers: (A) end-to-end page extraction vs VERIFIED ground truth (cheque number, bank), IFSC format/bank-code PROXY;
        (B) region-conditioned recognition (GT boxes) for IFSC;  (C) DIAGNOSTIC term-presence for payee/amount (xlsx columns = probable metadata, NOT ground truth);
        (D) hybrid vs standard agreement, paired outcomes, latency, confidence, failures."""
import argparse, collections, csv, json, re, statistics as st, zipfile
import xml.etree.ElementTree as ET
from pathlib import Path
import numpy as np, cv2
from idrbt_text_lib import *
ap = argparse.ArgumentParser(); ap.add_argument("--raw", default="/raw"); ap.add_argument("--out", default="/out/text_eval"); ap.add_argument("--impls", default="hybrid,standard")
a = ap.parse_args(); RAW, OUT, D = Path(a.raw), Path(a.out), Path("/data"); impls = a.impls.split(",")
cfg = json.load(open("/poc/scripts/text_eval_config.json")); thr = cfg["diagnostic_presence_threshold"]
ann = {r["filename"]: r for r in csv.DictReader(open(D / "cheque_annotations.csv", encoding="utf-8-sig"))}; files = sorted(ann)
ns = {"m": "http://schemas.openxmlformats.org/spreadsheetml/2006/main"}
with zipfile.ZipFile(D / "DATA.xlsx") as z:
    sst = ["".join(t.text or "" for t in si.iter("{%s}t" % ns["m"])) for si in ET.fromstring(z.read("xl/sharedStrings.xml")).findall("m:si", ns)]
    rows = []
    for r in ET.fromstring(z.read("xl/worksheets/sheet1.xml")).find("m:sheetData", ns):
        d = {}
        for c in r:
            v = c.find("m:v", ns); d[re.match(r"[A-Z]+", c.get("r")).group(0)] = None if v is None else (sst[int(v.text)] if c.get("t") == "s" else v.text)
        rows.append(d)
key = lambda s: re.sub(r"\.0$", "", s.strip()).lstrip("0")
xl = {key(r["A"]): dict(cheque=re.sub(r"\.0$", "", r["A"]).strip().zfill(6), bank=(r["H"] or "").strip().upper(), D=(r["D"] or "").replace("\xa0", " "), G=(r["G"] or "").replace("\xa0", " ")) for r in rows[1:]}
fn_digits = lambda f: re.match(r"Cheque (\d+)", f, re.I).group(1)
GT = {f: xl[key(fn_digits(f))] for f in files}
assert all(GT[f]["cheque"] == fn_digits(f).zfill(6) for f in files), "xlsx cheque number differs from filename number"
split_p = Path("/out/proposed_split.json"); sp = json.load(open(split_p)) if split_p.exists() else {"test": [], "dev": []}; is_test = set(sp["test"])
AW = re.compile(r"\b(thousand|lakh|lakhs|hundred|crore|only|rupees?)\b", re.I)
def seg(s):
    out = []
    for p in [p.strip() for p in re.split(r"(?<!\d),|,(?!\d)", s) if p.strip()]:
        out.append(("digits" if re.fullmatch(r"[\d\s.,/\-]+", p) and re.search(r"\d", p) else "words" if AW.search(p) else "alpha" if re.fullmatch(r"[A-Za-z .&']+", p) else "other", p))
    return out
def load(impl):
    R = {}
    for l in open(RAW / f"{impl}.jsonl"):
        e = json.loads(l); H, W = int(ann[e["filename"]]["image_height"]), int(ann[e["filename"]]["image_width"])
        e["H"], e["W"] = H, W; e["L"] = [(x["text"], x["conf"], float(np.mean(np.array(x["poly"])[:, 1])) / H) for x in e["lines"]]; R[e["filename"]] = e
    assert set(R) == set(files), f"{impl}: raw does not cover all 112 images"
    return R
def region_lines(e, f, box):
    """Lines hit in a GT box (>=50% of own area inside)."""
    x0, y0, x1, y1 = [int(round(float(ann[f][f"{box}_{k}"]))) for k in ("xmin", "ymin", "xmax", "ymax")]; out = []
    for x in e["lines"]:
        m = np.zeros((e["H"], e["W"]), np.uint8); cv2.fillPoly(m, [np.round(np.array(x["poly"])).astype(np.int32)], 1); ar = m.sum()
        if ar and m[y0:y1, x0:x1].sum() / ar >= 0.5: out.append((x["text"], x["conf"], float(np.mean(np.array(x["poly"])[:, 1])) / e["H"]))
    return out
def rate(k, n): return dict(k=k, n=n, rate=round(k / n, 3) if n else None, ci95=wilson(k, n))
res = {"protocol": cfg["protocol_version"], "n_images": len(files), "pipelines": {}}; per = {}
for impl in impls:
    R = load(impl); run = json.load(open(Path(a.out) / f"run_{impl}.json")) if (Path(a.out) / f"run_{impl}.json").exists() else {}
    P = {}; ok = [e for e in R.values() if not e["error"]]
    # ---- A: end-to-end (verified GT)
    cn = {}; bank = {v: {} for v in ("K", "I", "K+I")}; ifs = {}
    for f, e in R.items():
        v, nc, conf = extract_cheque_number(e["L"]); gt = GT[f]["cheque"]
        allruns = {m.group() for t, _, _ in e["L"] for m in re.finditer(r"(?<!\d)\d{6}(?!\d)", t)}
        cn[f] = dict(correct=(v == gt), predicted=v is not None, cand=nc, gt_in_candidates=gt in allruns, conf=conf, lenient=gt in digs(" ".join(t for t, _, _ in e["L"])))
        s_v, s_c = extract_ifsc(e["L"]); r_v, r_c = extract_ifsc(e["L"], relaxed=True)
        pref = lambda v: bool(v) and v[:4] == BANKS[GT[f]["bank"]][1]
        ifs[f] = dict(strict_found=s_v is not None, relaxed_found=r_v is not None, prefix_ok=pref(r_v), conf=r_c)
        for var, kw, pf in (("K", True, False), ("I", False, True), ("K+I", True, True)):
            bank[var][f] = predict_bank(e["L"], r_v, use_keywords=kw, use_prefix=pf)
    n = len(files); k = sum(c["correct"] for c in cn.values()); pr = [c for c in cn.values() if c["predicted"]]
    P["A_cheque_number_VERIFIED"] = dict(exact_match=rate(k, n), predicted=rate(len(pr), n), precision_when_predicted=rate(sum(c["correct"] for c in pr), len(pr)),
        gt_present_among_candidates=rate(sum(c["gt_in_candidates"] for c in cn.values()), n), lenient_digit_substring_presence_DIAGNOSTIC=rate(sum(c["lenient"] for c in cn.values()), n),
        confidence=dict(mean_correct=(round(st.mean([c["conf"] for c in pr if c["correct"]]), 3) if any(c["correct"] for c in pr) else None), mean_wrong=(round(st.mean([c["conf"] for c in pr if not c["correct"]]), 3) if any(not c["correct"] for c in pr) else None),
                        correct_at_conf_ge_0_95=[sum(c["correct"] for c in pr if c["conf"] >= .95), sum(c["conf"] >= .95 for c in pr)]),
        by_proposed_split=dict(dev=rate(sum(cn[f]["correct"] for f in files if f not in is_test), n - len(is_test)), test=rate(sum(cn[f]["correct"] for f in files if f in is_test), len(is_test))))
    maj = collections.Counter(GT[f]["bank"] for f in files).most_common(1)[0]; bk = {}
    for var, pred in bank.items():
        cm = collections.Counter((GT[f]["bank"], pred[f]) for f in files)
        rec = {b: rate(sum(1 for f in files if GT[f]["bank"] == b and pred[f] == b), sum(1 for f in files if GT[f]["bank"] == b)) for b in BANKS}
        bk[var] = dict(accuracy=rate(sum(pred[f] == GT[f]["bank"] for f in files), n), unknown_rate=rate(sum(pred[f] == "UNKNOWN" for f in files), n), per_bank_recall=rec,
                       macro_recall=round(st.mean(r["rate"] for r in rec.values()), 3), confusion={f"{g}->{p}": c for (g, p), c in sorted(cm.items()) if g != p})
    P["A_bank_name_VERIFIED"] = dict(majority_class_baseline=dict(share=round(maj[1] / n, 3)), variants=bk)
    P["A_ifsc_PROXY_not_accuracy"] = dict(strict_format_found=rate(sum(i["strict_found"] for i in ifs.values()), n), relaxed_format_found=rate(sum(i["relaxed_found"] for i in ifs.values()), n),
        bank_code_consistent_with_verified_bank=rate(sum(i["prefix_ok"] for i in ifs.values()), n))
    # ---- B: region-conditioned recognition (GT ifsc box)
    rb = {}
    for f in files:
        v, _ = extract_ifsc(region_lines(R[f], f, "ifsc"), relaxed=True); rb[f] = (v is not None, bool(v) and v[:4] == BANKS[GT[f]["bank"]][1])
    P["B_ifsc_in_GT_box_PROXY"] = dict(format_found=rate(sum(x[0] for x in rb.values()), n), bank_code_consistent=rate(sum(x[1] for x in rb.values()), n))
    # confidence by GT region
    conf_by = {}
    for box in ("date", "amount", "ifsc", "acno", "name"):
        cs = [c for f in files for _, c, _ in region_lines(R[f], f, box)]; conf_by[box] = dict(lines=len(cs), mean=round(st.mean(cs), 3) if cs else None, median=round(st.median(cs), 3) if cs else None, share_lt_0_8=round(sum(c < .8 for c in cs) / len(cs), 3) if cs else None)
    allc = [c for e in R.values() for _, c, _ in e["L"]]
    P["D_confidence_lines_NOT_accuracy"] = dict(all_lines=dict(n=len(allc), mean=round(st.mean(allc), 3) if allc else None, median=round(st.median(allc), 3) if allc else None), by_GT_region=conf_by)
    # ---- C: diagnostic term presence (metadata = probable, NOT ground truth)
    reg = {}
    for f in files:
        reg[f] = dict(name=" ".join(t for t, _, _ in region_lines(R[f], f, "name")), amount=" ".join(t for t, _, _ in region_lines(R[f], f, "amount")),
                      upper=" ".join(t for t, _, y in R[f]["L"] if .15 <= y < .45), page=" ".join(t for t, _, _ in R[f]["L"]))
    diag = {}
    for col in ("D", "G"):
        for si, kind, rg in ((0, "alpha", "name"), (1, "words", "upper"), (2, "digits", "amount")):
            tr, ct = [], []
            for k_, f in enumerate(files):
                c_ = files[(k_ + 5) % n]; s1, s2 = seg(GT[f][col]), seg(GT[c_][col])
                if len(s1) > si and s1[si][0] == kind and len(s2) > si and s2[si][0] == kind:
                    sc = lambda s, txt: contain(digs(s), digs(txt)) if kind == "digits" else contain(norm(s), norm(txt))
                    if len(norm(s1[si][1])) >= 3 and len(norm(s2[si][1])) >= 3: tr.append(sc(s1[si][1], reg[f][rg])); ct.append(sc(s2[si][1], reg[f][rg]))
            if len(tr) >= 10: diag[f"LETTERS_WRITTEN_{1 if col == 'D' else 2}.part{si + 1}_{kind}_vs_{rg}_region"] = dict(n=len(tr), presence_ge_0_8=round(sum(x >= thr for x in tr) / len(tr), 3), control_presence_ge_0_8=round(sum(x >= thr for x in ct) / len(ct), 3), mean_similarity=round(st.mean(tr), 3), control_mean=round(st.mean(ct), 3))
    P["C_DIAGNOSTIC_payee_amount_not_accuracy"] = dict(note="xlsx LETTERS WRITTEN = probable metadata; presence scores are tolerant fuzzy containment, NOT exact match/CER/WER", terms=diag,
        name_region_nonempty=rate(sum(bool(reg[f]["name"].strip()) for f in files), n), amount_region_has_3plus_digits=rate(sum(len(digs(reg[f]["amount"])) >= 3 for f in files), n))
    P["E_latency_failures"] = {k: run.get(k) for k in ("latency_s", "peak_rss_mb", "cpu_cores_used", "failure_count", "failures", "images_with_zero_lines", "determinism", "dataset_hashes_ok_after", "wall_s")}
    res["pipelines"][impl] = P; per[impl] = dict(R=R, cn=cn, bank=bank["K+I"], ifs=ifs)
# ---- D: hybrid vs standard (same images)
if len(impls) == 2:
    h, s = per["hybrid"], per["standard"]; cmp = {}
    def pair(name, fa, fb):
        b = sum(1 for f in files if fa(f) and not fb(f)); c = sum(1 for f in files if fb(f) and not fa(f))
        cmp[name] = dict(both=sum(1 for f in files if fa(f) and fb(f)), only_hybrid=b, only_standard=c, neither=sum(1 for f in files if not fa(f) and not fb(f)), mcnemar_exact_p=mcnemar_exact_p(b, c))
    pair("cheque_number_correct", lambda f: h["cn"][f]["correct"], lambda f: s["cn"][f]["correct"])
    pair("bank_correct_K+I", lambda f: h["bank"][f] == GT[f]["bank"], lambda f: s["bank"][f] == GT[f]["bank"])
    pair("ifsc_bank_code_consistent", lambda f: h["ifs"][f]["prefix_ok"], lambda f: s["ifs"][f]["prefix_ok"])
    agree = dict(images_same_line_count=0, matched=0, same_text=0, cer_sum=0.0, conf_abs_diff=[], unmatched_h=0, unmatched_s=0)
    for f in files:
        A, B = h["R"][f]["lines"], s["R"][f]["lines"]; agree["images_same_line_count"] += len(A) == len(B); used = set()
        ca = [np.mean(np.array(x["poly"]), 0) for x in A]; cb = [np.mean(np.array(x["poly"]), 0) for x in B]
        for i, c in enumerate(ca):
            d = [np.linalg.norm(c - o) if j not in used else 1e9 for j, o in enumerate(cb)]
            if not d: break
            j = int(np.argmin(d))
            if d[j] < 10: used.add(j); agree["matched"] += 1; ta, tb = A[i]["text"], B[j]["text"]; agree["same_text"] += ta == tb; agree["cer_sum"] += cer(tb, ta); agree["conf_abs_diff"].append(abs(A[i]["conf"] - B[j]["conf"]))
            else: agree["unmatched_h"] += 1
        agree["unmatched_s"] += len(B) - len(used)
    m_ = max(1, agree["matched"])
    cmp["line_level_agreement"] = dict(images_with_identical_line_count=agree["images_same_line_count"], matched_lines=m_, identical_text_share=round(agree["same_text"] / m_, 4), mean_CER_hybrid_vs_standard_as_reference=round(agree["cer_sum"] / m_, 4),
                                       mean_abs_confidence_difference=round(st.mean(agree["conf_abs_diff"]), 4) if agree["conf_abs_diff"] else None, unmatched_hybrid_lines=agree["unmatched_h"], unmatched_standard_lines=agree["unmatched_s"],
                                       note="standard is NOT ground truth; this measures equivalence of the two pipelines only")
    res["hybrid_vs_standard"] = cmp
OUT.mkdir(parents=True, exist_ok=True); (OUT / "text_eval_metrics.json").write_text(json.dumps(res, indent=1)); print("metrics written:", OUT / "text_eval_metrics.json")
