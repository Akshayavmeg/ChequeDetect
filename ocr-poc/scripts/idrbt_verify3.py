"""Third read-only pass: character-class statistics of the LETTERS WRITTEN columns (no values printed) and writer-graph connectivity."""
import json, re, zipfile, collections
import xml.etree.ElementTree as ET
from pathlib import Path
D = Path("/data"); ns = {"m": "http://schemas.openxmlformats.org/spreadsheetml/2006/main"}
with zipfile.ZipFile(D / "DATA.xlsx") as z:
    sst = ["".join(t.text or "" for t in si.iter("{%s}t" % ns["m"])) for si in ET.fromstring(z.read("xl/sharedStrings.xml")).findall("m:si", ns)]
    rows = []
    for r in ET.fromstring(z.read("xl/worksheets/sheet1.xml")).find("m:sheetData", ns):
        d = {}
        for c in r:
            v = c.find("m:v", ns); d[re.match(r"[A-Z]+", c.get("r")).group(0)] = None if v is None else (sst[int(v.text)] if c.get("t") == "s" else v.text)
        rows.append(d)
hdr, body = rows[0], rows[1:]
out = {}
for col in ("D", "G"):
    vs = [(r.get(col) or "") for r in body]
    L = [len(v) for v in vs]
    out[hdr[col]] = dict(len_min_median_max=[min(L), sorted(L)[len(L)//2], max(L)],
        share_all_alpha_or_space=round(sum(bool(re.fullmatch(r"[A-Za-z ]+", v)) for v in vs)/len(vs), 2),
        share_with_digits=round(sum(bool(re.search(r"\d", v)) for v in vs)/len(vs), 2),
        share_with_space=round(sum(" " in v for v in vs)/len(vs), 2),
        share_uppercase_only=round(sum(v.isupper() for v in vs)/len(vs), 2),
        share_non_ascii=round(sum(any(ord(ch) > 127 for ch in v) for v in vs)/len(vs), 2))
# writer graph: each cheque links USER 1 and USER 2
par = {}
def f(x):
    par.setdefault(x, x)
    while par[x] != x: par[x] = par[par[x]]; x = par[x]
    return x
pairs = collections.Counter()
for r in body:
    a, b = r["B"], r["E"]; f(a); f(b); par[f(a)] = f(b); pairs[tuple(sorted((a, b)))] += 1
out["writer_graph_components"] = len({f(x) for x in par})
out["writers_same_as_user1_and_user2_on_a_cheque"] = sum(1 for r in body if r["B"] == r["E"])
out["distinct_writer_pairs"] = len(pairs)
print(json.dumps(out, indent=1)); Path("/out/dataset_verification_3.json").write_text(json.dumps(out, indent=1))
