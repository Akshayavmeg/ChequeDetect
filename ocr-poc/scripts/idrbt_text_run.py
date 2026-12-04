"""M3.7 OCR run (one pipeline per process). Dataset read-only. RAW recognised text goes ONLY to /raw (a local folder outside OneDrive).
/out/text_eval gets numbers only (timings, error codes, counts). Never prints recognised text.
--dry-run validates config, frozen hashes, paths, models and dataset hashes WITHOUT running any OCR."""
import argparse, csv, hashlib, json, os, resource, signal, sys, time
from pathlib import Path
ap = argparse.ArgumentParser()
ap.add_argument("--impl", required=True, choices=["hybrid", "standard"]); ap.add_argument("--dry-run", action="store_true")
ap.add_argument("--limit", type=int, default=0, help="debug only; official run uses all 112"); ap.add_argument("--no-verify-frozen", action="store_true")
a = ap.parse_args()
S, D, RAW, OUT = Path("/poc/scripts"), Path("/data"), Path("/raw"), Path("/out/text_eval")
cfg = json.load(open(S / "text_eval_config.json"))
sha = lambda p: hashlib.sha256(Path(p).read_bytes()).hexdigest()
# 1. frozen code check
frozen = json.load(open("/out/text_eval/FROZEN_HASHES.json")); bad = [n for n, h in frozen.items() if sha(S / n) != h]
if bad and not a.no_verify_frozen: sys.exit(f"ABORT: frozen files changed: {bad}")
# 2. dataset integrity before
man = json.load(open("/out/dataset_manifest.json"))
def dataset_ok(): return all(sha(D / "300" / n) == m["sha256"] for n, m in man.items())
assert dataset_ok(), "ABORT: dataset hash mismatch before run"
files = sorted(r["filename"] for r in csv.DictReader(open(D / "cheque_annotations.csv", encoding="utf-8-sig")))
assert len(files) == cfg["dataset_images"] == 112
for p in ("/models/official_models/PP-OCRv5_mobile_det/inference.pdiparams", "/models/official_models/PP-OCRv5_mobile_rec/inference.pdiparams"): assert os.path.exists(p), p
if a.dry_run:
    print(json.dumps(dict(dry_run=True, impl=a.impl, frozen_files_ok=not bad, dataset_hashes_ok=True, images=len(files), raw_dir_writable=os.access(RAW, os.W_OK), out_dir_writable=os.access(OUT, os.W_OK), models_present=True))); sys.exit(0)
if a.limit: files = files[:a.limit]
# 3. pipelines
if a.impl == "hybrid":
    from hybrid_ocr import HybridOCR; h = HybridOCR(cpu_threads=cfg["cpu_threads"])
    def run(path):
        o = h.predict(path); return o.error, [(l.text, l.score, l.polygon) for l in o.lines]
else:
    from paddleocr import PaddleOCR; from common import DET, REC
    ocr = PaddleOCR(text_detection_model_name=DET, text_recognition_model_name=REC, use_doc_orientation_classify=False, use_doc_unwarping=False, use_textline_orientation=False, device="cpu", enable_mkldnn=False, cpu_threads=cfg["cpu_threads"])
    def run(path):
        r = ocr.predict(path)[0]; return None, [(t, float(s), p.tolist() if hasattr(p, "tolist") else p) for t, s, p in zip(r["rec_texts"], r["rec_scores"], r["rec_polys"])]
class TO(Exception): pass
def guarded(path):
    signal.signal(signal.SIGALRM, lambda *_: (_ for _ in ()).throw(TO())); signal.alarm(cfg["per_image_timeout_s"])
    try: return run(path)
    except TO: return "TIMEOUT", []
    except MemoryError: return "OUT_OF_MEMORY", []
    except Exception as e: return f"INFERENCE_ERROR:{type(e).__name__}", []
    finally: signal.alarm(0)
for f in files[:cfg["warmup_images"]]: guarded(str(D / "300" / f))                       # warm-up, discarded
# determinism check on the first N images (numbers only)
det_same = det_n = 0
for f in files[:cfg["determinism_check_images"]]:
    e1, l1 = guarded(str(D / "300" / f)); e2, l2 = guarded(str(D / "300" / f)); det_n += 1; det_same += (e1 == e2 and [x[0] for x in l1] == [x[0] for x in l2])
rawp = RAW / f"{a.impl}.jsonl"; assert not rawp.exists(), "raw file already exists: refusing to overwrite"
t0, c0 = time.perf_counter(), time.process_time(); times, errs, nlines = [], {}, []
with open(rawp, "x") as fh:
    for i, f in enumerate(files, 1):
        t = time.perf_counter(); err, lines = guarded(str(D / "300" / f)); dt = time.perf_counter() - t
        times.append(dt); nlines.append(len(lines))
        if err: errs[f] = err
        fh.write(json.dumps(dict(filename=f, error=err, time_s=round(dt, 3), lines=[dict(text=x, conf=c, poly=p) for x, c, p in lines])) + "\n"); fh.flush()
        if i % 10 == 0: print(f"{i}/{len(files)}", flush=True)
wall = time.perf_counter() - t0; s = sorted(times)
meta = dict(impl=a.impl, images=len(files), failures=errs, failure_count=len(errs), images_with_zero_lines=sum(n == 0 for n in nlines), wall_s=round(wall, 1),
            latency_s=dict(mean=round(sum(times) / len(times), 2), median=round(s[len(s) // 2], 2), p95=round(s[int(round(0.95 * (len(s) - 1)))], 2), max=round(s[-1], 2)),
            cpu_cores_used=round((time.process_time() - c0) / wall, 2), peak_rss_mb=round(resource.getrusage(resource.RUSAGE_SELF).ru_maxrss / 1024),
            determinism=dict(images=det_n, identical_text_on_rerun=det_same), dataset_hashes_ok_after=dataset_ok())
(OUT / f"run_{a.impl}.json").write_text(json.dumps(meta, indent=1)); print("DONE", json.dumps({k: v for k, v in meta.items() if k != "failures"}))
