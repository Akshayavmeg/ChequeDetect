"""Structural audit of DATA.xlsx ground-truth candidates. Prints PATTERNS AND COUNTS ONLY: never a cell value, name, number or text."""
import json, re, zipfile, collections, statistics as st
import xml.etree.ElementTree as ET
from pathlib import Path
D = Path("/data"); ns = {"m": "http://schemas.openxmlformats.org/spreadsheetml/2006/main"}
rep = {}
with zipfile.ZipFile(D / "DATA.xlsx") as z:
    names = z.namelist(); rep["xlsx_parts"] = names
    rep["has_comments_or_notes"] = [n for n in names if "comment" in n.lower() or "note" in n.lower()]
    sst = ["".join(t.text or "" for t in si.iter("{%s}t" % ns["m"])) for si in ET.fromstring(z.read("xl/sharedStrings.xml")).findall("m:si", ns)]
    sx = ET.fromstring(z.read("xl/worksheets/sheet1.xml"))
    rep["sheet_dimension"] = (sx.find("m:dimension", ns).get("ref") if sx.find("m:dimension", ns) is not None else None)
    rep["hidden_columns_or_rows"] = bool([c for c in sx.iter("{%s}col" % ns["m"]) if c.get("hidden") == "1"] or [r for r in sx.iter("{%s}row" % ns["m"]) if r.get("hidden") == "1"])
    rows = []
    for r in sx.find("m:sheetData", ns):
        d = {}
        for c in r:
            v = c.find("m:v", ns); d[re.match(r"[A-Z]+", c.get("r")).group(0)] = None if v is None else (sst[int(v.text)] if c.get("t") == "s" else v.text)
        rows.append(d)
hdr, body = rows[0], rows[1:]
def classify(tok):
    if re.fullmatch(r"\d+", tok): return "digits"
    if re.fullmatch(r"[A-Za-z]+", tok): return "alpha"
    return "mixed"
def audit(col):
    vs = [(r.get(col) or "") for r in body]; o = {}
    toks = [v.split() for v in vs]
    o["tokens_per_row_min_med_max"] = [min(map(len, toks)), st.median(map(len, toks)), max(map(len, toks))]
    o["token_class_totals"] = dict(collections.Counter(classify(t) for ts in toks for t in ts))
    o["rows_by_token_pattern_of_classes"] = collections.Counter("".join({"digits": "9", "alpha": "A", "mixed": "x"}[classify(t)] for t in ts) for ts in toks).most_common(8)
    o["non_alnum_chars_rows_containing"] = dict(collections.Counter(ch for v in vs for ch in set(v) if not ch.isalnum() and ch != " ").most_common(10))
    o["rows_with_date_like"] = sum(bool(re.search(r"\b\d{1,2}\s*[/\-.]\s*\d{1,2}\s*[/\-.]\s*\d{2,4}\b", v)) for v in vs)
    o["rows_with_8plus_digit_date_run"] = sum(bool(re.search(r"\b\d{8}\b", v)) for v in vs)
    runs = [max([len(m) for m in re.findall(r"\d+", v)] or [0]) for v in vs]
    o["longest_digit_run_hist"] = sorted(collections.Counter(runs).items())
    o["rows_with_ifsc_like"] = sum(bool(re.search(r"\b[A-Za-z]{4}0[A-Za-z0-9]{6}\b", v)) for v in vs)
    kw = ["only", "hundred", "thousand", "lakh", "rupees", "rupee", "rs"]
    o["rows_containing_amount_words"] = {k: sum(bool(re.search(r"\b" + k + r"\b", v, re.I)) for v in vs) for k in kw}
    o["rows_containing_cheque_no"] = sum(((r.get("A") or "").strip().split(".")[0].lstrip("0") in v.replace(" ", "")) for r, v in zip(body, vs))
    o["distinct"] = len(set(vs)); o["blank"] = sum(not v.strip() for v in vs)
    return o
rep["LETTERS_WRITTEN_1 (col D)"] = audit("D"); rep["LETTERS_WRITTEN_2 (col G)"] = audit("G")
D_, G_ = [(r.get("D") or "") for r in body], [(r.get("G") or "") for r in body]
rep["rows_where_col1_equals_col2"] = sum(a.strip().lower() == b.strip().lower() for a, b in zip(D_, G_))
rep["rows_where_col2_contained_in_col1"] = sum(b.strip().lower() in a.strip().lower() for a, b in zip(D_, G_))
rep["cheque_no_digits_length_hist"] = sorted(collections.Counter(len((r.get("A") or "").strip().split(".")[0]) for r in body).items())
rep["USER1_vs_USER2_same_on_row"] = sum(r.get("B") == r.get("E") for r in body)
print(json.dumps(rep, indent=1, default=str)); Path("/out/gt_audit_structure.json").write_text(json.dumps(rep, indent=1, default=str))
