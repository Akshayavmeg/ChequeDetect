"""Shared helpers for M3.8-1 (development evaluation). New file; no frozen M3.7 / eval30 file is modified. Only the 82 DEVELOPMENT images are ever opened."""
import csv, hashlib, json, sys
from pathlib import Path
from eval30_common import stub_settings, BODY_Y   # eval30 helpers, reused unchanged
sha = lambda p: hashlib.sha256(Path(p).read_bytes()).hexdigest()
CFG = json.load(open(Path(__file__).resolve().parent.parent / "results" / "m3_8" / "m38_config.json")) if not Path("/out/m38_config.json").exists() else json.load(open("/out/m38_config.json"))
assert tuple(CFG["body_band_y"]) == BODY_Y
def load_split(split_path):
    s = json.load(open(split_path)); dev, test = s["dev"], s["test"]
    assert len(dev) == 82 and len(test) == 30 and not set(dev) & set(test)
    return dev, set(test)
def load_boxes(csv_path, dev):
    """Annotated boxes (xmin,ymin,xmax,ymax) per field for DEV images only. Reads coordinates, never text."""
    out = {}
    for r in csv.DictReader(open(csv_path, encoding="utf-8-sig", newline="")):
        if r["filename"] in set(dev): out[r["filename"]] = {k: tuple(int(r[f"{k}_{c}"]) for c in ("xmin", "ymin", "xmax", "ymax")) for k in CFG["crop_fields"]} | {"size": (int(r["image_width"]), int(r["image_height"]))}
    return out
def pad_box(box, w, h):
    x0, y0, x1, y1 = box; p = max(CFG["crop_pad_min_px"], round(CFG["crop_pad_fraction"] * (y1 - y0)))
    return max(0, x0 - p), max(0, y0 - p), min(w, x1 + p), min(h, y1 + p)
