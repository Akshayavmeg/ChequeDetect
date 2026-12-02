"""Shared loader for M3.7-2. DEV-ONLY by construction: pass names=<dev list>; lines of any other image are skipped by filename WITHOUT being parsed."""
import csv, json, re
from pathlib import Path
import numpy as np
RAW, D = Path("/raw"), Path("/data")
ann = {r["filename"]: r for r in csv.DictReader(open(D / "cheque_annotations.csv", encoding="utf-8-sig"))}
SPLIT = json.load(open("/out/proposed_split.json")); DEV, TEST = SPLIT["dev"], SPLIT["test"]
gt_cheque = lambda f: re.match(r"Cheque (\d+)", f, re.I).group(1)          # verified in M3.6: CHEQUE NO == filename digits (6-digit)
def load(impl, names, with_poly=False):
    """-> {filename: [(text, conf, y_frac, x_frac), ...]} for the requested names only."""
    want = set(names); out = {}
    for line in open(RAW / f"{impl}.jsonl"):
        m = re.match(r'\{"filename": "([^"]+)"', line)
        if not m or m.group(1) not in want: continue
        e = json.loads(line); H, W = int(ann[e["filename"]]["image_height"]), int(ann[e["filename"]]["image_width"])
        out[e["filename"]] = [(x["text"], x["conf"], float(np.mean(np.array(x["poly"])[:, 1])) / H, float(np.mean(np.array(x["poly"])[:, 0])) / W) + ((x["poly"],) if with_poly else ()) for x in e["lines"]]
    assert set(out) == want, "missing images"
    return out
