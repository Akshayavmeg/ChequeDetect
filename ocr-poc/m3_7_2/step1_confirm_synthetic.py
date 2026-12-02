"""Step 1: positively confirm each candidate file in ocr-eval/data/images is a synthetic specimen. Reads headers/labels only; never opens pixels for viewing.
Confirmation requires ALL of: name SYN-<6 digits>.(png|jpg); label JSON exists with synthetic==true and image path pointing at the file; embedded SYNTHETIC comment in the file's own metadata."""
import hashlib, json, re
from pathlib import Path
from PIL import Image
D = Path(r"C:\Users\aksha\OneDrive\Desktop\MassMutual-Cheque-System\ocr-eval\data"); out = Path(r"C:\Users\aksha\OneDrive\Desktop\MassMutual-Cheque-System\ocr-poc\results\idrbt\m3_7_2")
confirmed, uncertain = [], []
for p in sorted((D / "images").iterdir()):
    why = []
    if not re.fullmatch(r"SYN-\d{6}\.(png|jpg)", p.name): why.append("name")
    lab = D / "labels" / f"{p.stem}.json"
    try:
        L = json.loads(lab.read_text(encoding="utf-8"))
        if L.get("synthetic") is not True or L.get("image") != f"images/{p.name}": why.append("label")
    except Exception: why.append("no_label")
    try:
        with Image.open(p) as im:
            c = im.info.get("Comment") or im.info.get("comment") or b""
            c = c.decode("latin1") if isinstance(c, bytes) else str(c)
            if "SYNTHETIC" not in c.upper(): why.append("no_embedded_marker")
    except Exception: why.append("unreadable")
    (uncertain if why else confirmed).append((p, why))
print("candidates:", len(confirmed) + len(uncertain), "| positively confirmed:", len(confirmed), "| uncertain:", len(uncertain), [ (p.name, w) for p, w in uncertain][:5])
size = sum(p.stat().st_size for p, _ in confirmed); by = {}
for p, _ in confirmed: by[p.suffix] = by.get(p.suffix, 0) + 1
print("confirmed by type:", by, "| total size: %.2f MB (%d bytes)" % (size / 2**20, size))
print("name range:", confirmed[0][0].name, "...", confirmed[-1][0].name, "| folder:", D / "images")
with open(out / "synthetic_cleanup_manifest.txt", "w") as fh:
    fh.write("# CONFIRMED synthetic images (to be deleted), path, bytes, sha256\n")
    for p, _ in confirmed: fh.write(f"{p}\t{p.stat().st_size}\t{hashlib.sha256(p.read_bytes()).hexdigest()}\n")
print("manifest:", out / "synthetic_cleanup_manifest.txt")
print("NOT touched (not images): labels/*.json x", len(list((D / 'labels').glob('*.json'))), ", labels.csv, manifest.json, README_SYNTHETIC.txt")
