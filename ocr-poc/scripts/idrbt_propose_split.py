"""PROPOSED (not frozen) dev/sealed-test split for the text evaluation. Seeded random search: bank-stratified quotas, balanced writer coverage, image-size variants.
Writes filenames only. Prints anonymised counts (writers shown as W1..W9)."""
import csv, json, re, random, zipfile, collections
import xml.etree.ElementTree as ET
from pathlib import Path
D, OUT = Path("/data"), Path("/out"); ns = {"m": "http://schemas.openxmlformats.org/spreadsheetml/2006/main"}
ann = {r["filename"]: r for r in csv.DictReader(open(D / "cheque_annotations.csv", encoding="utf-8-sig"))}
with zipfile.ZipFile(D / "DATA.xlsx") as z:
    sst = ["".join(t.text or "" for t in si.iter("{%s}t" % ns["m"])) for si in ET.fromstring(z.read("xl/sharedStrings.xml")).findall("m:si", ns)]
    rows = []
    for r in ET.fromstring(z.read("xl/worksheets/sheet1.xml")).find("m:sheetData", ns):
        d = {}
        for c in r:
            v = c.find("m:v", ns); d[re.match(r"[A-Z]+", c.get("r")).group(0)] = None if v is None else (sst[int(v.text)] if c.get("t") == "s" else v.text)
        rows.append(d)
by = {re.sub(r"\.0$", "", r["A"]).strip().lstrip("0"): r for r in rows[1:]}
files = sorted(ann); info = {}
for f in files:
    r = by[re.match(r"Cheque (\d+)", f, re.I).group(1).lstrip("0")]
    info[f] = dict(bank=(r["H"] or "").strip(), writers=(r["B"], r["E"]), size=f'{ann[f]["image_width"]}x{ann[f]["image_height"]}')
wr = sorted({w for v in info.values() for w in v["writers"]}); alias = {w: f"W{i+1}" for i, w in enumerate(wr)}
N, T = len(files), 30; frac = T / N
tot = collections.Counter(w for v in info.values() for w in v["writers"]); banks = collections.Counter(v["bank"] for v in info.values())
quota = {b: max(1, round(c * frac)) for b, c in banks.items()}; quota[max(banks, key=banks.get)] += T - sum(quota.values())
rng = random.Random(20261128); best = None
for _ in range(20000):
    pick = []
    for b, q in quota.items(): pick += rng.sample([f for f in files if info[f]["bank"] == b], q)
    c = collections.Counter(w for f in pick for w in info[f]["writers"])
    sz = collections.Counter(info[f]["size"] for f in pick)
    cost = sum(abs(c[w] / tot[w] - frac) for w in wr) + 0.5 * sum(abs(sz[s] / sum(1 for v in info.values() if v["size"] == s) - frac) for s in {v["size"] for v in info.values()})
    if best is None or cost < best[0]: best = (cost, sorted(pick))
test = best[1]; dev = [f for f in files if f not in set(test)]
out = dict(status="PROPOSED - NOT FROZEN", seed=20261128, test_n=len(test), dev_n=len(dev), test=test, dev=dev)
(OUT / "proposed_split.json").write_text(json.dumps(out, indent=1))
c = collections.Counter(w for f in test for w in info[f]["writers"])
print(json.dumps(dict(test_n=len(test), dev_n=len(dev), bank_total=dict(banks), bank_test=dict(collections.Counter(info[f]["bank"] for f in test)),
      writer_cheques_test_over_total={alias[w]: f"{c[w]}/{tot[w]}" for w in wr}, writer_share_range_test=[round(min(c[w]/tot[w] for w in wr), 2), round(max(c[w]/tot[w] for w in wr), 2)],
      image_size_test=dict(collections.Counter(info[f]["size"] for f in test)), image_size_total=dict(collections.Counter(v["size"] for v in info.values())),
      overlap_with_supplied_test_split=sum(ann[f]["split"] == "test" for f in test)), indent=1))
