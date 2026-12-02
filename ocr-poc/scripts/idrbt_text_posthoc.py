"""POST-HOC diagnostics for M3.7 (NOT part of the frozen protocol; frozen results are untouched). Numbers only; raw text read-only.
 1. IFSC: impact of the permissive 'relaxed' rule vs the pre-registered STRICT rule (strict prefix consistency was pre-registered but only the relaxed one fed the bank/prefix metrics).
 2. Cheque number: why the frozen 'highest-confidence 6-digit run' rule fails. Rule-design exploration uses the 82 DEV cheques only; the 30 proposed-test cheques are NOT examined here.
 3. Hybrid vs standard: what the 9.9% non-identical lines look like."""
import collections, csv, json, re, statistics as st, zipfile
import xml.etree.ElementTree as ET
from pathlib import Path
import numpy as np, cv2
from idrbt_text_lib import *
RAW, OUT, D = Path("/raw"), Path("/out/text_eval"), Path("/data")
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
bank = {key(r["A"]): (r["H"] or "").strip().upper() for r in rows[1:]}; fnum = lambda f: re.match(r"Cheque (\d+)", f, re.I).group(1)
GTb = {f: bank[key(fnum(f))] for f in files}; GTc = {f: fnum(f).zfill(6) for f in files}
sp = json.load(open("/out/proposed_split.json")); test = set(sp["test"]); dev = [f for f in files if f not in test]
def load(impl):
    R = {}
    for l in open(RAW / f"{impl}.jsonl"):
        e = json.loads(l); H, W = int(ann[e["filename"]]["image_height"]), int(ann[e["filename"]]["image_width"]); e["H"], e["W"] = H, W
        e["L"] = [(x["text"], x["conf"], float(np.mean(np.array(x["poly"])[:, 1])) / H) for x in e["lines"]]; R[e["filename"]] = e
    return R
Rs = {i: load(i) for i in ("hybrid", "standard")}; rep = {"note": "POST-HOC, exploratory, numbers only; frozen M3.7 results unchanged"}
rate = lambda k, n: dict(k=k, n=n, rate=round(k / n, 3) if n else None, ci95=wilson(k, n))
# ---- 1. IFSC strict vs relaxed
def box_lines(e, f, box):
    x0, y0, x1, y1 = [int(round(float(ann[f][f"{box}_{k}"]))) for k in ("xmin", "ymin", "xmax", "ymax")]; out = []
    for x in e["lines"]:
        m = np.zeros((e["H"], e["W"]), np.uint8); cv2.fillPoly(m, [np.round(np.array(x["poly"])).astype(np.int32)], 1); a = m.sum()
        if a and m[y0:y1, x0:x1].sum() / a >= 0.5: out.append((x["text"], x["conf"], float(np.mean(np.array(x["poly"])[:, 1])) / e["H"]))
    return out
ifs = {}
for impl, R in Rs.items():
    o = dict(page_strict_prefix_ok=0, page_strict_found=0, box_strict_prefix_ok=0, box_strict_found=0, relaxed_differs_from_strict=0, bank_I_strict=0, bank_KI_strict=0, bank_KI_strict_unknown=0)
    for f in files:
        e = R[f]; sv, _ = extract_ifsc(e["L"]); rv, _ = extract_ifsc(e["L"], relaxed=True); bv, _ = extract_ifsc(box_lines(e, f, "ifsc"))
        pref = BANKS[GTb[f]][1]
        o["page_strict_found"] += sv is not None; o["page_strict_prefix_ok"] += bool(sv) and sv[:4] == pref
        o["box_strict_found"] += bv is not None; o["box_strict_prefix_ok"] += bool(bv) and bv[:4] == pref
        o["relaxed_differs_from_strict"] += rv != sv
        pI = predict_bank(e["L"], bv, use_keywords=False, use_prefix=True); pKI = predict_bank(e["L"], bv, True, True)
        o["bank_I_strict"] += pI == GTb[f]; o["bank_KI_strict"] += pKI == GTb[f]; o["bank_KI_strict_unknown"] += pKI == "UNKNOWN"
    ifs[impl] = {k: rate(v, len(files)) for k, v in o.items()}
rep["1_ifsc_strict_vs_relaxed_all112"] = ifs
# ---- 2. cheque number diagnostics (dev only)
def cands(e):
    return [(conf, y, m.group()) for t, conf, y in e["L"] for m in re.finditer(r"(?<!\d)\d{6}(?!\d)", t)]
cn = {}
for impl, R in Rs.items():
    ranks, gty, wrongy, ncand, hit = [], [], [], [], 0
    for f in dev:
        c = sorted(cands(R[f]), key=lambda x: -x[0]); ncand.append(len(c)); g = [i for i, x in enumerate(c) if x[2] == GTc[f]]
        if g: hit += 1; ranks.append(g[0] + 1); gty.append(round(c[g[0]][1], 1))
        if c and c[0][2] != GTc[f]: wrongy.append(round(c[0][1], 1))
    cn[impl] = dict(dev_n=len(dev), gt_among_candidates=hit, mean_candidates_per_page=round(st.mean(ncand), 2), rank_of_gt_by_confidence=sorted(collections.Counter(ranks).items()),
                    y_band_of_gt_candidate=sorted(collections.Counter(gty).items()), y_band_of_wrongly_chosen_top_candidate=sorted(collections.Counter(wrongy).items()))
    # exploratory position-based rules (dev only)
    for name, lo, hi in (("bottom_20pct", .8, 1.01), ("bottom_30pct", .7, 1.01)):
        ok = pred = 0
        for f in dev:
            c = [x for x in cands(R[f]) if lo <= x[1] < hi]
            if c: pred += 1; ok += max(c)[2] == GTc[f]
        cn[impl][f"exploratory_rule_{name}_highest_conf"] = dict(correct=ok, predicted=pred, of=len(dev))
rep["2_cheque_number_diagnostics_DEV_ONLY"] = cn
# ---- 3. hybrid vs standard non-identical lines
H_, S_ = Rs["hybrid"], Rs["standard"]; diff = []; same = []; cats = collections.Counter(); cerb = collections.Counter(); regs = collections.Counter(); lens = []
for f in files:
    A, B = H_[f]["lines"], S_[f]["lines"]; used = set(); cb = [np.mean(np.array(x["poly"]), 0) for x in B]
    for x in A:
        c = np.mean(np.array(x["poly"]), 0); d = [np.linalg.norm(c - o) if j not in used else 1e9 for j, o in enumerate(cb)]; j = int(np.argmin(d)); used.add(j); y = B[j]
        if x["text"] == y["text"]: same.append((x["conf"], len(x["text"]))); continue
        e_ = cer(y["text"], x["text"]); diff.append((x["conf"], len(x["text"]), e_, abs(x["conf"] - y["conf"])))
        cats["differs_only_in_case_space_punct"] += norm(x["text"]) == norm(y["text"]); cats["differs_in_content"] += norm(x["text"]) != norm(y["text"])
        cerb["cer<=0.1" if e_ <= .1 else "0.1<cer<=0.3" if e_ <= .3 else "cer>0.3"] += 1
rep["3_hybrid_vs_standard_nonidentical_lines"] = dict(n_nonidentical=len(diff), n_identical=len(same), kinds=dict(cats), cer_buckets=dict(cerb),
    mean_conf_nonidentical=round(st.mean(d[0] for d in diff), 3), mean_conf_identical=round(st.mean(s[0] for s in same), 3),
    mean_len_nonidentical=round(st.mean(d[1] for d in diff), 1), mean_len_identical=round(st.mean(s[1] for s in same), 1), mean_abs_conf_diff_nonidentical=round(st.mean(d[3] for d in diff), 4),
    share_nonidentical_with_conf_lt_0_8=round(sum(d[0] < .8 for d in diff) / len(diff), 3), share_identical_with_conf_lt_0_8=round(sum(s[0] < .8 for s in same) / len(same), 3),
    identical_share_if_only_content_differences_count=round(1 - cats["differs_in_content"] / (len(diff) + len(same)), 4))
(OUT / "posthoc_diagnostics.json").write_text(json.dumps(rep, indent=1)); print(json.dumps(rep, indent=1))
