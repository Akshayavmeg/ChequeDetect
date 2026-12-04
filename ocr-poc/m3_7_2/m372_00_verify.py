"""M3.7-2 step 0: verify OCR output completeness, dataset integrity and the saved 82/30 split. Numbers only; stops (exit 1) on any failure."""
import collections, csv, hashlib, json, random, re, sys, zipfile
import xml.etree.ElementTree as ET
from pathlib import Path
D, RAW, OUT = Path("/data"), Path("/raw"), Path("/m372")
sha = lambda p: hashlib.sha256(Path(p).read_bytes()).hexdigest(); rep = {}; fail = []
def check(name, ok, detail=None):
    rep[name] = dict(ok=bool(ok), **({"detail": detail} if detail is not None else {}))
    if not ok: fail.append(name)
man = json.load(open("/out/dataset_manifest.json"))
check("dataset_112_images_hash_identical", all(sha(D / "300" / n) == m["sha256"] for n, m in man.items()) and len(man) == 112)
ann = {r["filename"]: r for r in csv.DictReader(open(D / "cheque_annotations.csv", encoding="utf-8-sig"))}; files = sorted(ann); check("annotations_112", len(files) == 112)
raw_h = {}
for impl in ("hybrid", "standard"):
    p = RAW / f"{impl}.jsonl"; raw_h[impl] = sha(p); rows = [json.loads(l) for l in open(p)]
    names = [r["filename"] for r in rows]
    check(f"raw_{impl}_112_unique_images_match_dataset", len(rows) == 112 and set(names) == set(files) and len(set(names)) == 112)
    check(f"raw_{impl}_no_errors_and_all_have_lines", all(r["error"] is None and len(r["lines"]) > 0 for r in rows), dict(total_lines=sum(len(r["lines"]) for r in rows)))
    check(f"raw_{impl}_line_schema", all(set(l) == {"text", "conf", "poly"} and len(l["poly"]) >= 4 for r in rows for l in r["lines"]))
rep["raw_file_sha256"] = raw_h
# split
sp_path = Path("/out/proposed_split.json"); sp = json.load(open(sp_path)); test, dev = sp["test"], sp["dev"]
check("split_sizes_30_82", len(test) == 30 and len(dev) == 82)
check("split_disjoint_and_complete", not (set(test) & set(dev)) and set(test) | set(dev) == set(files) and len(set(test)) == 30 and len(set(dev)) == 82)
# recompute the seeded split independently and compare
ns = {"m": "http://schemas.openxmlformats.org/spreadsheetml/2006/main"}
with zipfile.ZipFile(D / "DATA.xlsx") as z:
    sst = ["".join(t.text or "" for t in si.iter("{%s}t" % ns["m"])) for si in ET.fromstring(z.read("xl/sharedStrings.xml")).findall("m:si", ns)]; rows = []
    for r in ET.fromstring(z.read("xl/worksheets/sheet1.xml")).find("m:sheetData", ns):
        d = {}
        for c in r:
            v = c.find("m:v", ns); d[re.match(r"[A-Z]+", c.get("r")).group(0)] = None if v is None else (sst[int(v.text)] if c.get("t") == "s" else v.text)
        rows.append(d)
by = {re.sub(r"\.0$", "", r["A"]).strip().lstrip("0"): r for r in rows[1:]}; info = {}
for f in files:
    r = by[re.match(r"Cheque (\d+)", f, re.I).group(1).lstrip("0")]; info[f] = dict(bank=(r["H"] or "").strip(), writers=(r["B"], r["E"]), size=f'{ann[f]["image_width"]}x{ann[f]["image_height"]}')
wr = sorted({w for v in info.values() for w in v["writers"]}); N, T = len(files), 30; frac = T / N
tot = collections.Counter(w for v in info.values() for w in v["writers"]); banks = collections.Counter(v["bank"] for v in info.values())
quota = {b: max(1, round(c * frac)) for b, c in banks.items()}; quota[max(banks, key=banks.get)] += T - sum(quota.values()); rng = random.Random(sp["seed"]); best = None
for _ in range(20000):
    pick = []
    for b, q in quota.items(): pick += rng.sample([f for f in files if info[f]["bank"] == b], q)
    c = collections.Counter(w for f in pick for w in info[f]["writers"]); sz = collections.Counter(info[f]["size"] for f in pick)
    cost = sum(abs(c[w] / tot[w] - frac) for w in wr) + 0.5 * sum(abs(sz[s] / sum(1 for v in info.values() if v["size"] == s) - frac) for s in {v["size"] for v in info.values()})
    if best is None or cost < best[0]: best = (cost, sorted(pick))
check("split_reproduces_from_seed", best[1] == sorted(test), dict(seed=sp["seed"]))
check("split_bank_quota_in_test", dict(collections.Counter(info[f]["bank"] for f in test)) == quota, dict(test=dict(collections.Counter(info[f]["bank"] for f in test)), dev=dict(collections.Counter(info[f]["bank"] for f in dev))))
rep["split_sha256"] = sha(sp_path); rep["split_status_field"] = sp.get("status")
rep["gt_cheque_number_equals_filename_digits_112"] = all(re.sub(r"\.0$", "", by[re.match(r"Cheque (\d+)", f, re.I).group(1).lstrip("0")]["A"]).strip().zfill(6) == re.match(r"Cheque (\d+)", f, re.I).group(1) for f in files)
rep["ALL_CHECKS_PASSED"] = not fail; rep["failed"] = fail
(OUT / "verification.json").write_text(json.dumps(rep, indent=1)); print(json.dumps({k: (v["ok"] if isinstance(v, dict) and "ok" in v else v) for k, v in rep.items() if k != "raw_file_sha256"}, indent=0)[:1800]); sys.exit(1 if fail else 0)
