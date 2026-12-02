"""Step 1 (network ON): download only the detection + recognition mobile models, then write a checksum manifest."""
import time
from pathlib import Path
from common import make_engine, manifest

t = time.time(); make_engine(); print(f"download+load {time.time()-t:.1f}s")
root = Path("/models")
rows = manifest(root)
Path("/models/MANIFEST.sha256").write_text("\n".join(f"{h}  {n}  {s}" for n, s, h in rows) + "\n")
tot = sum(s for _, s, _ in rows)
for n, s, h in rows:
    print(f"{s:>12}  {h[:16]}  {n}")
print(f"{len(rows)} files, {tot/1e6:.1f} MB total")
