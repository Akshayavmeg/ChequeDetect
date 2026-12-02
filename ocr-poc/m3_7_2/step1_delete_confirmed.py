"""Deletes ONLY the paths listed in the confirmation manifest, each re-checked against the expected pattern and sha256 immediately before removal."""
import hashlib, os, re
from pathlib import Path
M = Path(r"C:\Users\aksha\OneDrive\Desktop\MassMutual-Cheque-System\ocr-poc\results\idrbt\m3_7_2\synthetic_cleanup_manifest.txt"); base = Path(r"C:\Users\aksha\OneDrive\Desktop\MassMutual-Cheque-System\ocr-eval\data\images")
n = 0
for line in M.read_text().splitlines():
    if line.startswith("#") or not line.strip(): continue
    p, size, h = line.split("\t"); p = Path(p)
    assert p.parent == base and re.fullmatch(r"SYN-\d{6}\.(png|jpg)", p.name), p
    assert p.exists() and hashlib.sha256(p.read_bytes()).hexdigest() == h, f"changed since confirmation: {p.name}"
    os.remove(p); n += 1
print("deleted:", n)
left = sorted(base.iterdir()); print("remaining entries in images/:", len(left), [x.name for x in left][:5])
