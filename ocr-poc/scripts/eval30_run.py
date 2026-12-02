"""One-time sealed-test OCR run for ONE paddle system on the 30 frozen TEST images. Offline container. Never sees ground truth.
Raw recognised text goes ONLY to /raw (outside OneDrive); /out gets numbers only. usage: eval30_run.py <prod|en_mobile|server> [--dry-run]"""
import json, resource, signal, sys, time
from pathlib import Path
sys.path.insert(0, "/poc/scripts")
from eval30_common import stub_settings, sha
name = sys.argv[1]; dry = "--dry-run" in sys.argv
assert name in ("prod", "en_mobile", "server")
stub_settings()
D, RAW, OUT = Path("/data"), Path("/raw"), Path("/out")
split = json.load(open("/split/proposed_split.json")); test, dev = split["test"], split["dev"]
assert len(test) == 30 and not set(test) & set(dev)
man = json.load(open("/split/dataset_manifest.json"))
assert all(sha(D / "300" / n) == man[n]["sha256"] for n in test + dev[:1]), "ABORT: image hash mismatch"
frozen = json.load(open(OUT / "FROZEN_HASHES.json")); assert all(sha(Path("/poc/scripts") / n) == h for n, h in frozen.items()), "ABORT: eval scripts changed after freezing"
REC = {"prod": ("PP-OCRv5_mobile_rec", "/base/PP-OCRv5_mobile_rec"), "en_mobile": ("en_PP-OCRv5_mobile_rec", "/models/en_PP-OCRv5_mobile_rec"), "server": ("PP-OCRv5_server_rec", "/models/PP-OCRv5_server_rec")}[name]
rawp = RAW / f"{name}.jsonl"
if dry: print(json.dumps(dict(dry_run=True, system=name, test=len(test), rec_dir_exists=Path(REC[1]).exists(), raw_exists=rawp.exists()))); sys.exit(0)
assert not rawp.exists(), "raw file exists: refusing to overwrite"
from PIL import Image
from paddleocr import PaddleOCR
t0 = time.perf_counter()
ocr = PaddleOCR(text_detection_model_name="PP-OCRv5_mobile_det", text_recognition_model_name=REC[0], text_detection_model_dir="/base/PP-OCRv5_mobile_det", text_recognition_model_dir=REC[1],
                use_doc_orientation_classify=False, use_doc_unwarping=False, use_textline_orientation=False, device="cpu", enable_mkldnn=False, cpu_threads=2)
load_s = time.perf_counter() - t0
class TO(Exception): pass
def one(path):
    with Image.open(path) as im: w, h = im.size   # the production loader accepts only JPEG/PNG/PDF; like the M3.7 runs, the TIFF is passed to the engine by path
    signal.signal(signal.SIGALRM, lambda *_: (_ for _ in ()).throw(TO())); signal.alarm(180)
    try:
        r = ocr.predict(path)[0]
        return None, w, h, [(str(t), float(s), [[float(a), float(b)] for a, b in p]) for t, s, p in zip(r["rec_texts"], r["rec_scores"], r["rec_polys"])]
    except TO: return "TIMEOUT", w, h, []
    except Exception as e: return f"INFERENCE_ERROR:{type(e).__name__}", w, h, []
    finally: signal.alarm(0)
one(str(D / "300" / dev[0]))   # warm-up on one DEVELOPMENT image (discarded)
times, errs = [], {}
with open(rawp, "x") as fh:
    for i, f in enumerate(test, 1):
        t = time.perf_counter(); err, w, h, lines = one(str(D / "300" / f)); dt = time.perf_counter() - t; times.append(dt)
        if err: errs[f] = err
        fh.write(json.dumps(dict(filename=f, error=err, width=w, height=h, time_s=round(dt, 3), lines=[dict(text=a, conf=b, poly=c) for a, b, c in lines])) + "\n"); fh.flush()
        if i % 5 == 0: print(f"{name} {i}/30", flush=True)
s = sorted(times)
meta = dict(system=name, rec_model=REC[0], images=30, failures=errs, load_s=round(load_s, 1), latency_s=dict(mean=round(sum(times) / 30, 2), median=round(s[15], 2), p95=round(s[int(round(.95 * 29))], 2), max=round(s[-1], 2)),
            peak_rss_mb=round(resource.getrusage(resource.RUSAGE_SELF).ru_maxrss / 1024), images_hash_ok_after=all(sha(D / "300" / n) == man[n]["sha256"] for n in test))
(OUT / f"run_{name}.json").write_text(json.dumps(meta, indent=1)); print("DONE", json.dumps(meta))
