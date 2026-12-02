"""Benchmark + output capture for one implementation on one generic image, one process each.
impl: standard (PaddleOCR pipeline, oneDNN off) | separate (det+rec modules, oneDNN off, axis-aligned crops) | hybrid (HybridOCR)."""
import argparse, json, os, resource, statistics, time
import numpy as np, cv2
from PIL import Image, ImageDraw, ImageFont
from common import DET, REC

ap = argparse.ArgumentParser()
ap.add_argument("--impl", required=True); ap.add_argument("--img", default="A"); ap.add_argument("--threads", type=int, default=2)
ap.add_argument("-n", type=int, default=20); ap.add_argument("--warm", type=int, default=5)
a = ap.parse_args()

def make(kind):  # generic sentences only; R = tilted 12 deg, V = rotated 90 deg (vertical text)
    if kind == "A":
        img = Image.new("RGB", (900, 220), "white"); d = ImageDraw.Draw(img); f = ImageFont.load_default(size=40)
        d.text((30, 40), "The quick brown fox jumps over", font=f, fill="black"); d.text((30, 120), "the lazy dog 0123456789", font=f, fill="black"); return img
    img = Image.new("RGB", (1800, 800), "white"); d = ImageDraw.Draw(img); f = ImageFont.load_default(size=44)
    for i in range(8): d.text((40, 30 + i * 90), f"Line {i+1}: the quick brown fox jumps over the lazy dog", font=f, fill="black")
    if kind == "B": return img
    base = make("A")
    if kind == "R": return base.rotate(12, expand=True, fillcolor="white")
    if kind == "V": return base.rotate(90, expand=True, fillcolor="white")
img = make(a.img); path = f"/tmp/h_{a.img}.png"; img.save(path)
H, W = img.height, img.width

if a.impl == "standard":
    from paddleocr import PaddleOCR
    o = PaddleOCR(text_detection_model_name=DET, text_recognition_model_name=REC, use_doc_orientation_classify=False, use_doc_unwarping=False,
                  use_textline_orientation=False, device="cpu", enable_mkldnn=False, cpu_threads=a.threads)
    def run():
        r = o.predict(path)[0]
        return [(t, float(s), np.asarray(p).tolist()) for t, s, p in zip(r["rec_texts"], r["rec_scores"], r["rec_polys"])]
elif a.impl == "separate":
    from paddleocr import TextDetection, TextRecognition
    det = TextDetection(model_name=DET, device="cpu", enable_mkldnn=False, cpu_threads=a.threads)
    rec = TextRecognition(model_name=REC, device="cpu", enable_mkldnn=False, cpu_threads=a.threads)
    def run():
        arr = cv2.imread(path); r = list(det.predict(arr))[0]; polys = [np.asarray(p) for p in r["dt_polys"]]; crops = []
        for p in polys:
            x0, y0 = p.min(0).astype(int).clip(0); x1, y1 = p.max(0).astype(int); crops.append(arr[y0:y1, x0:x1])
        recs = list(rec.predict(crops)) if crops else []
        return [(x["rec_text"], float(x["rec_score"]), p.tolist()) for x, p in zip(recs, polys)]
else:
    from hybrid_ocr import HybridOCR
    h = HybridOCR(cpu_threads=a.threads)
    def run():
        o = h.predict(path); assert o.error is None, o.error
        return [(l.text, l.score, l.polygon) for l in o.lines]

res = {"impl": a.impl, "img": a.img, "threads": a.threads, "size": [W, H]}
try:
    for _ in range(a.warm): out = run()
    ts = []; c1 = time.process_time(); w1 = time.perf_counter()
    for _ in range(a.n):
        t = time.perf_counter(); out = run(); ts.append(time.perf_counter() - t)
    wall = time.perf_counter() - w1; cpu = time.process_time() - c1
    s = sorted(ts)
    res.update(n=a.n, mean=round(statistics.mean(ts), 3), median=round(statistics.median(ts), 3), p95=round(s[int(round(0.95 * (len(s) - 1)))], 3),
               cpu_cores_used=round(cpu / wall, 2), peak_rss_mb=round(resource.getrusage(resource.RUSAGE_SELF).ru_maxrss / 1024), detections=len(out), output=out)
except Exception as e:
    res["error"] = f"{type(e).__name__}: {str(e)[:200]}"
print("RESULT " + json.dumps(res))
