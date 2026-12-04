"""One configuration per process (clean peak RSS). Generic non-cheque images only. Prints one JSON line.
mode=pipeline: full PaddleOCR pipeline. mode=stages: separate load / detection / crop / recognition timings."""
import argparse, json, os, resource, statistics, sys, time
import numpy as np
from PIL import Image, ImageDraw, ImageFont
from common import DET, REC

ap = argparse.ArgumentParser()
ap.add_argument("--mode", default="pipeline"); ap.add_argument("--name", default="")
ap.add_argument("--det_mk", type=int, default=0); ap.add_argument("--rec_mk", type=int, default=0)
ap.add_argument("--threads", type=int, default=0, help="0 = library default")
ap.add_argument("--img", default="A"); ap.add_argument("-n", type=int, default=20); ap.add_argument("--warm", type=int, default=3)
ap.add_argument("--limit_type", default=None); ap.add_argument("--limit_len", type=int, default=None)
a = ap.parse_args()

def image(kind):  # generic sentences only
    if kind == "A":
        img = Image.new("RGB", (900, 220), "white"); d = ImageDraw.Draw(img); f = ImageFont.load_default(size=40)
        d.text((30, 40), "The quick brown fox jumps over", font=f, fill="black"); d.text((30, 120), "the lazy dog 0123456789", font=f, fill="black")
    else:  # B: 1800x800 plain text page, 8 lines
        img = Image.new("RGB", (1800, 800), "white"); d = ImageDraw.Draw(img); f = ImageFont.load_default(size=44)
        for i in range(8): d.text((40, 30 + i * 90), f"Line {i+1}: the quick brown fox jumps over the lazy dog", font=f, fill="black")
    img.save("/tmp/bench.png"); return "/tmp/bench.png"
path = image(a.img)

extra = {"cpu_threads": a.threads} if a.threads else {}
t0 = time.perf_counter(); c0 = time.process_time()
res = {"name": a.name, "mode": a.mode, "img": a.img, "threads": a.threads or "default", "det_mk": a.det_mk, "rec_mk": a.rec_mk}
try:
    if a.mode == "pipeline":
        from paddleocr import PaddleOCR
        kw = dict(text_detection_model_name=DET, text_recognition_model_name=REC, use_doc_orientation_classify=False,
                  use_doc_unwarping=False, use_textline_orientation=False, device="cpu", enable_mkldnn=bool(a.det_mk), **extra)
        if a.limit_type: kw.update(text_det_limit_type=a.limit_type, text_det_limit_side_len=a.limit_len)
        ocr = PaddleOCR(**kw)
        step = lambda: ocr.predict(path)
        stage = None
    else:
        from paddleocr import TextDetection, TextRecognition
        det = TextDetection(model_name=DET, device="cpu", enable_mkldnn=bool(a.det_mk), **extra)
        rec = TextRecognition(model_name=REC, device="cpu", enable_mkldnn=bool(a.rec_mk), **extra)
        st = {"load_img": [], "det": [], "crop": [], "rec": []}
        def step():
            t = time.perf_counter(); arr = np.array(Image.open(path).convert("RGB"))[:, :, ::-1].copy(); st["load_img"].append(time.perf_counter() - t)
            t = time.perf_counter(); r = list(det.predict(arr))[0]; st["det"].append(time.perf_counter() - t)
            t = time.perf_counter(); crops = []
            for p in r["dt_polys"]:
                p = np.array(p); x0, y0 = p.min(0).astype(int).clip(0); x1, y1 = p.max(0).astype(int); crops.append(arr[y0:y1, x0:x1])
            st["crop"].append(time.perf_counter() - t)
            t = time.perf_counter(); out = list(rec.predict(crops)) if crops else []; st["rec"].append(time.perf_counter() - t)
            return len(crops)
    res["load_s"] = round(time.perf_counter() - t0, 2)
    for _ in range(a.warm): step()
    if a.mode == "stages":
        for k in st: st[k].clear()
    ts = []; c1 = time.process_time(); w1 = time.perf_counter()
    for _ in range(a.n):
        t = time.perf_counter(); step(); ts.append(time.perf_counter() - t)
    wall = time.perf_counter() - w1; cpu = time.process_time() - c1
    ts.sort(); p95 = ts[min(len(ts) - 1, int(round(0.95 * (len(ts) - 1))))]
    res.update(n=a.n, mean=round(statistics.mean(ts), 3), median=round(statistics.median(ts), 3), p95=round(p95, 3), min=round(ts[0], 3),
               cpu_cores_used=round(cpu / wall, 2), peak_rss_mb=round(resource.getrusage(resource.RUSAGE_SELF).ru_maxrss / 1024))
    if a.mode == "stages":
        res["stage_mean_ms"] = {k: round(1000 * statistics.mean(v), 1) for k, v in st.items()}
except Exception as e:
    res["error"] = f"{type(e).__name__}: {str(e)[:160]}"
print("RESULT " + json.dumps(res))
