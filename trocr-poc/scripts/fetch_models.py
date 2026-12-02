"""Download the three candidate models (network ON, run once) and verify them.
Only public model weights are downloaded; nothing from this project is sent anywhere. Files are pinned to the repository commit seen at download time.
Verification: every LFS file's SHA-256 must equal the hash the official repository publishes; every file's SHA-256 is recorded in MANIFEST.sha256."""
import hashlib, json, os, sys, urllib.request
from huggingface_hub import hf_hub_download

OUT = "/models"
CANDIDATES = {
    # local dir -> (repo, files to skip)
    "trocr-base-handwritten": ("microsoft/trocr-base-handwritten", {"pytorch_model.bin", "flax_model.msgpack", "tf_model.h5", "rust_model.ot"}),  # keep safetensors only
    "en_PP-OCRv5_mobile_rec": ("PaddlePaddle/en_PP-OCRv5_mobile_rec", set()),
    "PP-OCRv5_server_rec": ("PaddlePaddle/PP-OCRv5_server_rec", set()),
}

def sha256(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for b in iter(lambda: f.read(1 << 20), b""):
            h.update(b)
    return h.hexdigest()

report = {}
manifest = []
for local, (repo, skip) in CANDIDATES.items():
    info = json.load(urllib.request.urlopen(f"https://huggingface.co/api/models/{repo}?blobs=true", timeout=60))
    commit = info["sha"]
    lic = (info.get("cardData") or {}).get("license")
    entry = {"repo": repo, "commit": commit, "license": lic, "author": info.get("author"), "gated": info.get("gated"), "files": {}}
    assert lic in ("mit", "apache-2.0") and not info.get("gated"), f"{repo}: unexpected licence/gating {lic} {info.get('gated')}"
    for s in info["siblings"]:
        name = s["rfilename"]
        if name in skip or name.startswith(".") or name == "README.md" and False:
            continue
        p = hf_hub_download(repo, name, revision=commit, local_dir=os.path.join(OUT, local))
        digest = sha256(p)
        published = (s.get("lfs") or {}).get("sha256")
        ok = (digest == published) if published else None          # small non-LFS files: no published SHA-256 (git uses SHA-1), recorded only
        entry["files"][name] = {"bytes": os.path.getsize(p), "sha256": digest, "matches_published_lfs_sha256": ok}
        manifest.append(f"{digest}  {local}/{name}")
        if ok is False:
            sys.exit(f"HASH MISMATCH {repo}/{name}")
    report[local] = entry
    print(f"{local}: {len(entry['files'])} files, license={lic}, commit={commit[:12]}, LFS hashes verified={all(v['matches_published_lfs_sha256'] in (True, None) for v in entry['files'].values())}")
open(os.path.join(OUT, "MANIFEST.sha256"), "w").write("\n".join(manifest) + "\n")
json.dump(report, open(os.path.join(OUT, "download_report.json"), "w"), indent=1)
