"""Recheck SHA-256 + names + file set of the original dataset against the manifest taken before any OCR."""
import hashlib, json
from pathlib import Path
D = Path("/data"); man = json.load(open("/out/dataset_manifest.json"))
now = {p.name: hashlib.sha256(p.read_bytes()).hexdigest() for p in sorted((D / "300").glob("*"))}
res = dict(files_now=len(now), files_manifest=len(man), changed=[n for n in man if now.get(n) != man[n]["sha256"]], new_files=[n for n in now if n not in man],
           missing=[n for n in man if n not in now],
           other_top_level=sorted(p.name for p in D.iterdir()))
res["all_identical"] = not (res["changed"] or res["new_files"] or res["missing"])
print(json.dumps(res)); Path("/out/m3_7_2/hash_recheck_after_cleanup.json").write_text(json.dumps(res, indent=1))
