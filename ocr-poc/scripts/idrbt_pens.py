"""Pen sheet structure: colour/category distributions only (no volunteer names printed)."""
import re, json, zipfile, collections
import xml.etree.ElementTree as ET
from pathlib import Path
ns = {"m": "http://schemas.openxmlformats.org/spreadsheetml/2006/main"}
with zipfile.ZipFile("/data/DATA.xlsx") as z:
    sst = ["".join(t.text or "" for t in si.iter("{%s}t" % ns["m"])) for si in ET.fromstring(z.read("xl/sharedStrings.xml")).findall("m:si", ns)]
    def sheet(n):
        rows = []
        for r in ET.fromstring(z.read(n)).find("m:sheetData", ns):
            d = {}
            for c in r:
                v = c.find("m:v", ns); d[re.match(r"[A-Z]+", c.get("r")).group(0)] = None if v is None else (sst[int(v.text)] if c.get("t") == "s" else v.text)
            rows.append(d)
        return rows
    s1, s2 = sheet("xl/worksheets/sheet1.xml"), sheet("xl/worksheets/sheet2.xml")
print("pen sheet header:", s2[0]); print("pen rows:", len(s2) - 1)
print("colours:", collections.Counter((r.get("C") or "").strip().lower() for r in s2[1:] if r.get("A")))
print("pen names distinct:", len({(r.get("B") or "").strip() for r in s2[1:] if r.get("A")}))
other = [k for k in s2[0] if k not in "ABCGH"]; print("other header cols:", [s2[0][k] for k in other])
pen_ids = {r["A"] for r in s2[1:] if r.get("A")}; print("pen ids in sheet:", sorted(pen_ids, key=lambda x: int(float(x)))[:20])
print("PEN1 values used:", sorted(collections.Counter(r["C"] for r in s1[1:]).items(), key=lambda x: int(float(x[0])))[:20])
print("pairs (PEN1,PEN2) distinct:", len({(r["C"], r["F"]) for r in s1[1:]}), "; rows where PEN1==PEN2:", sum(r["C"] == r["F"] for r in s1[1:]))
