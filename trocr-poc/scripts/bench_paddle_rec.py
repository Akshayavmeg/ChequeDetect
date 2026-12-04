"""Offline load + inference smoke test and resource measurement for a PaddleOCR text RECOGNISER on cropped lines. No network, no training.
usage: bench_paddle_rec.py <model_name> <model_dir> <threads>"""
import json, sys, time
sys.path.insert(0, "/poc/scripts")
from common import crops, cer, rss_mb, peak_rss_mb, stats
import numpy as np
name, mdir, threads = sys.argv[1], sys.argv[2], int(sys.argv[3])
t0 = time.time()
from paddleocr import TextRecognition
rss_imports = rss_mb()
t1 = time.time()
rec = TextRecognition(model_name=name, model_dir=mdir, device="cpu", enable_mkldnn=False, cpu_threads=threads)
load_s = time.time() - t1
rss_loaded = rss_mb()
data = crops()
def one(img):
    r = rec.predict(input=np.asarray(img)[:, :, ::-1].copy())[0]       # BGR as the production engine passes
    return r["rec_text"], float(r["rec_score"])
one(data[0][2])                                                         # warm-up, not counted
lat, errs, outs = [], [], []
for text, font, img in data:
    s = time.time(); pred, sc = one(img); lat.append(time.time() - s); errs.append(cer(text, pred)); outs.append((text, pred, round(sc, 3)))
res = {"model": name, "model_dir": mdir, "threads": threads, "import_s": round(t1 - t0, 1), "load_s": round(load_s, 1),
       "rss_after_imports_mb": round(rss_imports), "rss_after_load_mb": round(rss_loaded), **stats(lat),
       "mean_cer_on_generic_font_text": round(sum(errs) / len(errs), 3), "examples": outs[:5], "peak_rss_mb": round(peak_rss_mb())}
print(json.dumps(res))
