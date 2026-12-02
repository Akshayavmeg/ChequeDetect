"""DUALOCR-2 input staging (host-side, run once, harness-only hardening). Builds an isolated read-only input folder that holds EXACTLY the 82 development images plus the frozen
M3.8 crops, crops manifest and B0 polygons the experiments need. The sealed 30 images are never copied, listed, opened or hashed: the script takes the development file NAMES from the
frozen split and copies those files one by one (it never lists the dataset folder). The original dataset is only read, never modified. No ground truth, label, annotation or metadata is copied."""
import hashlib, json, os, shutil, sys
from pathlib import Path

ROOT = Path(r"C:\Users\aksha\OneDrive\Desktop\MassMutual-Cheque-System\ocr-poc")
SRC = Path(r"C:\Users\aksha\datasets\idrbt\300")
M38 = Path(r"C:\Users\aksha\datasets\idrbt-m38")
DST = Path(r"C:\Users\aksha\datasets\idrbt-dualocr-input")
sha = lambda p: hashlib.sha256(Path(p).read_bytes()).hexdigest()


def main():
    man = json.loads((ROOT / "results" / "dual_ocr_v2" / "MANIFEST.json").read_text(encoding="utf-8"))["data"]
    split_p, dsm_p = ROOT / "results" / "idrbt" / "proposed_split.json", ROOT / "results" / "idrbt" / "dataset_manifest.json"
    if sha(split_p) != man["split_file"]["sha256"] or sha(dsm_p) != man["dataset_manifest"]["sha256"]:
        sys.exit("ABORT: split or dataset manifest differs from the frozen manifest")
    dev = json.loads(split_p.read_text(encoding="utf-8"))["dev"]
    dsm = json.loads(dsm_p.read_text(encoding="utf-8"))
    if len(dev) != 82 or DST.exists() and any(DST.iterdir()):
        sys.exit("ABORT: unexpected development list size or the staging folder is not empty")
    (DST / "300").mkdir(parents=True, exist_ok=True); (DST / "crops").mkdir(exist_ok=True)
    images = {}
    for n in dev:                                   # explicit development names only
        shutil.copy2(SRC / n, DST / "300" / n)
        h = sha(DST / "300" / n)
        if h != dsm[n]["sha256"]:
            sys.exit(f"ABORT: staged copy differs from the frozen dataset manifest: {n}")
        images[n] = h
    cm_p = Path(r"C:\Users\aksha\OneDrive\Desktop\MassMutual-Cheque-System\ocr-poc\results\m3_8\crops_manifest.json")
    if sha(cm_p) != man["m38_crops_manifest"]["sha256"] or sha(M38 / "B_polygons.jsonl") != man["m38_b0_polygons"]["sha256"]:
        sys.exit("ABORT: crops manifest or polygons differ from the frozen manifest")
    crops = json.loads(cm_p.read_text(encoding="utf-8"))["crops"]
    for n, c in crops.items():
        shutil.copy2(M38 / "crops" / n, DST / "crops" / n)
        if sha(DST / "crops" / n) != c["sha256"]:
            sys.exit(f"ABORT: staged crop differs: {n}")
    shutil.copy2(cm_p, DST / "crops_manifest.json"); shutil.copy2(M38 / "B_polygons.jsonl", DST / "B_polygons.jsonl")
    smf = dict(protocol="DUALOCR-2", purpose="runner input staging (harness hardening)", dev=dev, images=images, crops_n=len(crops), crops_manifest_sha256=sha(DST / "crops_manifest.json"),
               polygons_sha256=sha(DST / "B_polygons.jsonl"), split_sha256=man["split_file"]["sha256"], dataset_manifest_sha256=man["dataset_manifest"]["sha256"],
               note="holds exactly the 82 development images; no sealed image, label, annotation or metadata file")
    (DST / "staging_manifest.json").write_text(json.dumps(smf, indent=1), encoding="utf-8", newline="\n")
    for p in DST.rglob("*"):
        if p.is_file():
            os.chmod(p, 0o444)
    print(f"staged {len(images)} development images, {len(crops)} crops, polygons and manifest; staging_manifest sha256 {sha(DST / 'staging_manifest.json')}")


if __name__ == "__main__":
    main()
