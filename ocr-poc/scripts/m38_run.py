"""M3.8-1 OCR runner. Modes (offline container, DEV images only, ground truth never mounted):
  crops                 write the Arm A crops (lossless PNG) + manifest hashes (image processing only, no OCR)
  A  <model>            recogniser-only on the saved crops           models: en_mobile v6_small v6_medium
  B0                    v5 mobile detector once over the 82 dev images (saves polygons, identical for all recognisers)
  B  <model>            saved polygons -> the same crops -> recogniser
  C  <v6_small|v6_medium>  full v6 pipeline (own detector + recogniser)
  verify / dry          checks only, no OCR
Raw recognised text goes only to /raw (outside OneDrive). /out gets numbers only."""
import json, resource, signal, sys, time
from pathlib import Path
sys.path.insert(0, "/poc/scripts")
from m38_common import *
mode = sys.argv[1]; arg = sys.argv[2] if len(sys.argv) > 2 else None
stub_settings()
D, RAW, OUT = Path("/data"), Path("/raw"), Path("/out")
dev, test = load_split("/split/proposed_split.json"); DEV = set(dev)
man = json.load(open("/split/dataset_manifest.json"))
frozen = json.load(open(OUT / "FROZEN_HASHES.json"))
assert all(sha(Path("/poc/scripts") / n) == h for n, h in frozen["scripts"].items()), "ABORT: scripts changed after freezing"
assert sha("/out/m38_config.json") == frozen["config"]["m38_config.json"], "ABORT: config changed after freezing"
for n in dev: assert sha(D / "300" / n) == man[n]["sha256"], "ABORT: dev image hash mismatch"
boxes = load_boxes("/data/cheque_annotations.csv", dev); assert set(boxes) == DEV
for n in dev: assert boxes[n]["size"] == (man[n]["width"], man[n]["height"])
def path_of(n):
    assert n in DEV and n not in test, "ABORT: non-development file requested"
    return str(D / "300" / n)
def rss(): return round(resource.getrusage(resource.RUSAGE_SELF).ru_maxrss / 1024)
CROPS = RAW / "crops"
if mode == "verify": print(json.dumps(dict(ok=True, dev=len(dev), boxes=len(boxes)))); sys.exit(0)
import cv2, numpy as np
if mode == "crops":
    CROPS.mkdir(parents=True, exist_ok=True); mf = {}
    for n in dev:
        img = cv2.imread(path_of(n), cv2.IMREAD_COLOR); h, w = img.shape[:2]
        for k in CFG["crop_fields"]:
            x0, y0, x1, y1 = pad_box(boxes[n][k], w, h); name = f"{n[7:13]}_{k}.png"; c = img[y0:y1, x0:x1]
            assert c.size and not (CROPS / name).exists(); cv2.imwrite(str(CROPS / name), c); mf[name] = dict(sha256=sha(CROPS / name), w=int(c.shape[1]), h=int(c.shape[0]))
    (OUT / "crops_manifest.json").write_text(json.dumps(dict(rule=CFG["crop_padding_rule"], n=len(mf), crops=mf), indent=0)); print("crops", len(mf)); sys.exit(0)
if mode == "dry": print(json.dumps(dict(dry=True, crops_exist=CROPS.exists(), v6=Path("/v6/PP-OCRv6_small_rec").exists(), en=Path("/models/en_PP-OCRv5_mobile_rec").exists(), det5=Path("/base/PP-OCRv5_mobile_det").exists()))); sys.exit(0)
from paddleocr import TextRecognition, TextDetection, PaddleOCR
TH = CFG["threads"]
def rec_model(key):
    c = CFG["recognisers"][key]; return TextRecognition(model_name=c["model_name"], model_dir=c["dir"], device="cpu", enable_mkldnn=False, cpu_threads=TH)
def stats(times): s = sorted(times); n = len(s); return dict(n=n, mean=round(sum(s) / n, 3), median=round(s[n // 2], 3), p95=round(s[min(n - 1, int(round(.95 * (n - 1))))], 3), max=round(s[-1], 3))
def finish(tag, times, load_s, errs, extra=None):
    meta = dict(protocol="M3.8-1", run=tag, failures=errs, load_s=round(load_s, 1), latency_s=stats(times), peak_rss_mb=rss(), **(extra or {})); (OUT / f"run_{tag}.json").write_text(json.dumps(meta, indent=1)); print("DONE", json.dumps(meta))
if mode == "A":
    rawp = RAW / f"A_{arg}.jsonl"; assert not rawp.exists(); mf = json.load(open(OUT / "crops_manifest.json"))["crops"]
    t0 = time.perf_counter(); rec = rec_model(arg); load_s = time.perf_counter() - t0
    names = sorted(mf); [next(iter(rec.predict(cv2.imread(str(CROPS / names[0]))))) for _ in range(1)]    # warm-up on one DEV crop (discarded)
    times, errs = [], {}
    with open(rawp, "x") as fh:
        for nme in names:
            assert sha(CROPS / nme) == mf[nme]["sha256"]; img = cv2.imread(str(CROPS / nme)); t = time.perf_counter()
            try: r = next(iter(rec.predict(img))); text, conf, err = str(r["rec_text"]), float(r["rec_score"]), None
            except Exception as e: text, conf, err = "", 0.0, f"INFERENCE_ERROR:{type(e).__name__}"; errs[nme] = err
            dt = time.perf_counter() - t; times.append(dt); fh.write(json.dumps(dict(id=nme, text=text, conf=conf, error=err, time_s=round(dt, 4))) + "\n"); fh.flush()
    finish(f"A_{arg}", times, load_s, errs); sys.exit(0)
if mode == "B0":
    rawp = RAW / "B_polygons.jsonl"; assert not rawp.exists()
    t0 = time.perf_counter(); det = TextDetection(model_name=CFG["detector_v5"]["model_name"], model_dir=CFG["detector_v5"]["dir"], device="cpu", enable_mkldnn=False, cpu_threads=TH); load_s = time.perf_counter() - t0
    from hybrid_ocr import load_image, valid_polygon, sort_reading_order
    P = CFG["detector_v5"]["params"]; next(iter(det.predict(load_image(path_of(dev[0])), **P)))     # warm-up on a DEV image (discarded)
    times, errs = [], {}
    with open(rawp, "x") as fh:
        for n in dev:
            img = load_image(path_of(n)); h, w = img.shape[:2]; t = time.perf_counter()
            try:
                polys = [p for p in (valid_polygon(q, w, h) for q in list(next(iter(det.predict(img, **P))).get("dt_polys", []))) if p is not None]
                polys = [polys[i] for i in sort_reading_order(polys)] if polys else []; err = None
            except Exception as e: polys, err = [], f"INFERENCE_ERROR:{type(e).__name__}"; errs[n] = err
            dt = time.perf_counter() - t; times.append(dt); fh.write(json.dumps(dict(filename=n, width=w, height=h, error=err, time_s=round(dt, 3), polys=[p.tolist() for p in polys])) + "\n"); fh.flush()
    finish("B0_detector", times, load_s, errs); sys.exit(0)
if mode == "B":
    rawp = RAW / f"B_{arg}.jsonl"; assert not rawp.exists(); polys_rec = {r["filename"]: r for r in map(json.loads, open(RAW / "B_polygons.jsonl"))}; assert list(polys_rec) == dev
    from hybrid_ocr import load_image, crop_polygon
    t0 = time.perf_counter(); rec = rec_model(arg); load_s = time.perf_counter() - t0; times, errs = [], {}
    first = np.asarray(polys_rec[dev[0]]["polys"][0], dtype=np.float32); next(iter(rec.predict(crop_polygon(load_image(path_of(dev[0])), first))))   # warm-up (discarded)
    with open(rawp, "x") as fh:
        for n in dev:
            pr = polys_rec[n]; img = load_image(path_of(n)); t = time.perf_counter(); lines = []; err = pr["error"]
            try:
                P = [np.asarray(p, dtype=np.float32) for p in pr["polys"]]; crops, kept = [], []
                for p in P:
                    try: c = crop_polygon(img, p)
                    except cv2.error: c = None
                    if c is not None: crops.append(c); kept.append(p)
                if crops:
                    order = sorted(range(len(crops)), key=lambda i: crops[i].shape[1] / crops[i].shape[0]); res = {}
                    for idx, r in zip(order, rec.predict([crops[i] for i in order])): res[idx] = (str(r["rec_text"]), float(r["rec_score"]))
                    lines = [dict(text=res[i][0], conf=res[i][1], poly=kept[i].tolist()) for i in range(len(kept))]
            except Exception as e: err = f"INFERENCE_ERROR:{type(e).__name__}"; errs[n] = err
            dt = time.perf_counter() - t; times.append(dt); fh.write(json.dumps(dict(filename=n, error=err, width=pr["width"], height=pr["height"], time_s=round(dt, 3), lines=lines)) + "\n"); fh.flush()
    finish(f"B_{arg}", times, load_s, errs); sys.exit(0)
if mode == "C":
    rawp = RAW / f"C_{arg}.jsonl"; assert not rawp.exists(); c = CFG["full_pipelines_arm_c"][arg]
    t0 = time.perf_counter()
    ocr = PaddleOCR(text_detection_model_name=c["det"][0], text_detection_model_dir=c["det"][1], text_recognition_model_name=c["rec"][0], text_recognition_model_dir=c["rec"][1], use_doc_orientation_classify=False, use_doc_unwarping=False, use_textline_orientation=False, device="cpu", enable_mkldnn=False, cpu_threads=TH)
    load_s = time.perf_counter() - t0
    from PIL import Image
    class TO(Exception): pass
    def one(path):
        with Image.open(path) as im: w, h = im.size
        signal.signal(signal.SIGALRM, lambda *_: (_ for _ in ()).throw(TO())); signal.alarm(CFG["per_image_timeout_s"])
        try:
            r = ocr.predict(path)[0]; return None, w, h, [dict(text=str(t), conf=float(s), poly=[[float(a), float(b)] for a, b in p]) for t, s, p in zip(r["rec_texts"], r["rec_scores"], r["rec_polys"])]
        except TO: return "TIMEOUT", w, h, []
        except Exception as e: return f"INFERENCE_ERROR:{type(e).__name__}", w, h, []
        finally: signal.alarm(0)
    one(path_of(dev[0])); times, errs = [], {}     # warm-up on a DEV image (discarded)
    with open(rawp, "x") as fh:
        for i, n in enumerate(dev, 1):
            t = time.perf_counter(); err, w, h, lines = one(path_of(n)); dt = time.perf_counter() - t; times.append(dt)
            if err: errs[n] = err
            fh.write(json.dumps(dict(filename=n, error=err, width=w, height=h, time_s=round(dt, 3), lines=lines)) + "\n"); fh.flush()
            if i % 10 == 0: print(f"C_{arg} {i}/82", flush=True)
    finish(f"C_{arg}", times, load_s, errs); sys.exit(0)
sys.exit("unknown mode")
