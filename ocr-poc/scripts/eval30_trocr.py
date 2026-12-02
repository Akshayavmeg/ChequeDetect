"""TrOCR (microsoft/trocr-base-handwritten, fp32, greedy, 2 threads, offline) on the detector's text-line boxes inside the fixed body band of the 30 TEST images.
Boxes come from the 'prod' run (same detector). No training. Raw text -> /raw only. usage: eval30_trocr.py"""
import json, resource, sys, time
from pathlib import Path
sys.path.insert(0, "/poc/scripts")
from eval30_common import sha, BODY_Y
import numpy as np, torch
from PIL import Image
from transformers import TrOCRProcessor, VisionEncoderDecoderModel
D, RAW, OUT = Path("/data"), Path("/raw"), Path("/out")
frozen = json.load(open(OUT / "FROZEN_HASHES.json")); assert all(sha(Path("/poc/scripts") / n) == h for n, h in frozen.items()), "ABORT: eval scripts changed"
rawp = RAW / "trocr.jsonl"; assert not rawp.exists()
torch.set_num_threads(2)
t0 = time.perf_counter()
proc = TrOCRProcessor.from_pretrained("/models/trocr-base-handwritten", local_files_only=True)
model = VisionEncoderDecoderModel.from_pretrained("/models/trocr-base-handwritten", local_files_only=True).eval()
load_s = time.perf_counter() - t0
prod = [json.loads(l) for l in open(RAW / "prod.jsonl")]
times, ncrops, errs = [], 0, {}
with open(rawp, "x") as fh:
    for i, rec in enumerate(prod, 1):
        im = Image.open(D / "300" / rec["filename"]).convert("RGB"); W, H = im.size
        lines = []
        for ln in rec["lines"]:
            p = np.asarray(ln["poly"]); x0, y0 = p.min(0).clip(0); x1, y1 = p.max(0)
            yc = (y0 + y1) / 2 / H
            if not (BODY_Y[0] <= yc <= BODY_Y[1]) or x1 - x0 < 4 or y1 - y0 < 4: continue
            crop = im.crop((int(x0), int(y0), int(min(x1, W)), int(min(y1, H))))
            t = time.perf_counter()
            try:
                with torch.no_grad(): ids = model.generate(proc(images=crop, return_tensors="pt").pixel_values, max_new_tokens=48, num_beams=1)
                txt = proc.batch_decode(ids, skip_special_tokens=True)[0]
            except Exception as e: txt = ""; errs[rec["filename"]] = type(e).__name__
            times.append(time.perf_counter() - t); ncrops += 1
            lines.append(dict(text=txt, conf=None, poly=ln["poly"]))
        fh.write(json.dumps(dict(filename=rec["filename"], error=None, width=W, height=H, lines=lines)) + "\n"); fh.flush()
        if i % 5 == 0: print(f"trocr {i}/30 crops={ncrops}", flush=True)
s = sorted(times)
meta = dict(system="trocr", model="microsoft/trocr-base-handwritten", crops=ncrops, failures=errs, load_s=round(load_s, 1), crop_latency_s=dict(mean=round(sum(times) / len(times), 2), p95=round(s[int(round(.95 * (len(s) - 1)))], 2), max=round(s[-1], 2)), peak_rss_mb=round(resource.getrusage(resource.RUSAGE_SELF).ru_maxrss / 1024))
(OUT / "run_trocr.json").write_text(json.dumps(meta, indent=1)); print("DONE", json.dumps(meta))
