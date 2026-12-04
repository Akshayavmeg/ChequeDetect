"""Offline load + inference smoke test and resource measurement for microsoft/trocr-base-handwritten. No network, no training.
usage: bench_trocr.py <threads> <variant: fp32|int8>"""
import json, sys, time
sys.path.insert(0, "/poc/scripts")
from common import crops, cer, rss_mb, peak_rss_mb, stats
threads, variant = int(sys.argv[1]), sys.argv[2]
t0 = time.time()
import torch
from transformers import TrOCRProcessor, VisionEncoderDecoderModel
torch.set_num_threads(threads)
rss_imports = rss_mb()
t1 = time.time()
path = "/models/trocr-base-handwritten"
proc = TrOCRProcessor.from_pretrained(path, local_files_only=True)
model = VisionEncoderDecoderModel.from_pretrained(path, local_files_only=True).eval()
if variant == "int8":
    model = torch.quantization.quantize_dynamic(model, {torch.nn.Linear}, dtype=torch.qint8, inplace=True)   # post-training dynamic quantisation, in place (a copy exceeds the 3 GB cap); no training
load_s = time.time() - t1
params = sum(p.numel() for p in model.parameters())
rss_loaded = rss_mb()
data = crops()
def run(beams):
    lat, errs, outs = [], [], []
    with torch.inference_mode():
        px = proc(images=data[0][2], return_tensors="pt").pixel_values
        model.generate(px, num_beams=beams, max_new_tokens=40)                     # warm-up, not counted
        for text, font, img in data:
            s = time.time()
            px = proc(images=img, return_tensors="pt").pixel_values
            ids = model.generate(px, num_beams=beams, max_new_tokens=40)
            pred = proc.batch_decode(ids, skip_special_tokens=True)[0]
            lat.append(time.time() - s); errs.append(cer(text, pred)); outs.append((text, pred))
    return {**stats(lat), "mean_cer_on_generic_font_text": round(sum(errs) / len(errs), 3), "examples": outs[:5]}
res = {
    "model": "microsoft/trocr-base-handwritten", "variant": variant, "threads": threads, "torch": torch.__version__,
    "parameters_millions": round(params / 1e6, 1), "import_s": round(t1 - t0, 1), "load_s": round(load_s, 1),
    "rss_after_imports_mb": round(rss_imports), "rss_after_load_mb": round(rss_loaded),
    "greedy": run(1), "beam4": run(4), "peak_rss_mb": round(peak_rss_mb()),
}
print(json.dumps(res))
