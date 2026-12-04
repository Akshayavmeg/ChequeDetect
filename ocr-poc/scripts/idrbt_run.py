"""Field-localisation run on the 112 original IDRBT TIFFs (dataset mounted read-only at /data; writes only /out).
Saves polygons, scores and text LENGTH only: recognised text is deliberately discarded (localisation test; cheques contain account details)."""
import argparse, csv, json, os, resource, time
from pathlib import Path
ap = argparse.ArgumentParser(); ap.add_argument("--impl", required=True); ap.add_argument("--threads", type=int, default=2); ap.add_argument("--warm", type=int, default=3)
a = ap.parse_args()
D, OUT = Path("/data"), Path("/out")
files = sorted(r["filename"] for r in csv.DictReader(open(D / "cheque_annotations.csv", encoding="utf-8-sig")))
assert len(files) == 112
path = lambda f: str(D / "300" / f)

if a.impl == "hybrid":
    from hybrid_ocr import HybridOCR
    h = HybridOCR(cpu_threads=a.threads)
    def run(f):
        o = h.predict(path(f))
        return o.error, [(l.polygon, l.score, len(l.text)) for l in o.lines]
else:
    from paddleocr import PaddleOCR
    from common import DET, REC
    o = PaddleOCR(text_detection_model_name=DET, text_recognition_model_name=REC, use_doc_orientation_classify=False, use_doc_unwarping=False,
                  use_textline_orientation=False, device="cpu", enable_mkldnn=False, cpu_threads=a.threads)
    def run(f):
        try:
            r = o.predict(path(f))[0]
            return None, [(p.tolist() if hasattr(p, "tolist") else p, float(s), len(t)) for p, s, t in zip(r["rec_polys"], r["rec_scores"], r["rec_texts"])]
        except Exception as e:
            return f"INFERENCE_ERROR:{type(e).__name__}", []

t0 = time.perf_counter()
for f in files[:a.warm]: run(f)          # warm-up pass, discarded
print(f"warm-up {time.perf_counter()-t0:.1f}s", flush=True)
outp = OUT / f"raw_{a.impl}.jsonl"; outp.write_text("")
cpu0, wall0 = time.process_time(), time.perf_counter()
with open(outp, "a") as fh:
    for i, f in enumerate(files, 1):
        t = time.perf_counter(); err, dets = run(f); dt = time.perf_counter() - t
        fh.write(json.dumps(dict(filename=f, error=err, time_s=round(dt, 3), dets=dets)) + "\n"); fh.flush()
        if i % 10 == 0: print(f"{i}/112", flush=True)
meta = dict(impl=a.impl, threads=a.threads, images=len(files), wall_s=round(time.perf_counter() - wall0, 1),
            cpu_cores_used=round((time.process_time() - cpu0) / (time.perf_counter() - wall0), 2), peak_rss_mb=round(resource.getrusage(resource.RUSAGE_SELF).ru_maxrss / 1024))
(OUT / f"meta_{a.impl}.json").write_text(json.dumps(meta)); print("DONE", meta, flush=True)
