"""Run ONE OCR engine over the synthetic dataset and record raw outputs + timing + memory.

    python run_engine.py --engine tess|tess_nowl|rapid|paddle_mobile|paddle_server --mode page|crops \
                         --data /w/data --out /w/results/raw/<name>.jsonl [--limit N]

mode=page  : whole-page OCR on the unmodified image (detection + recognition) -> text lines with boxes.
mode=crops : recognition-only on the ground-truth field regions (isolates recognition accuracy from layout/detection).

Each engine is run in its own process (its own virtualenv). No image is ever sent off the machine.
"""
from __future__ import annotations

import argparse
import json
import os
import resource
import sys
import time
from pathlib import Path

import cv2
import numpy as np
import psutil

THREADS = int(os.environ.get("EVAL_THREADS", "4"))
DIGITS = {"chequeNumber", "accountNumber", "routingNumber"}


def rss_mb() -> float:
    return psutil.Process().memory_info().rss / 1e6


def peak_mb() -> float:
    return resource.getrusage(resource.RUSAGE_SELF).ru_maxrss / 1e3  # KB -> MB on Linux


def peak_child_mb() -> float:
    """Peak RSS of the largest child process (Tesseract runs as a subprocess via pytesseract)."""
    return resource.getrusage(resource.RUSAGE_CHILDREN).ru_maxrss / 1e3


def pad(img: np.ndarray, p: int = 10) -> np.ndarray:
    return cv2.copyMakeBorder(img, p, p, p, p, cv2.BORDER_CONSTANT, value=(255, 255, 255))


# ------------------------------------------------------------------ adapters
class TessCli:
    name = "tesseract-cli"

    def __init__(self, whitelist: bool = True, tessdata: str | None = None):
        import pytesseract
        if tessdata:
            os.environ["TESSDATA_PREFIX"] = tessdata
        self.pt = pytesseract
        self.whitelist = whitelist
        self.version = str(pytesseract.get_tesseract_version())
        self.model_paths = [(tessdata or "/usr/share/tesseract-ocr/5/tessdata") + "/eng.traineddata"]

    def _data(self, img, config):
        d = self.pt.image_to_data(cv2.cvtColor(img, cv2.COLOR_BGR2RGB), lang="eng", config=config, output_type=self.pt.Output.DICT)
        return d

    def page(self, img):
        d = self._data(img, "--psm 11")
        out = []
        for i, t in enumerate(d["text"]):
            c = float(d["conf"][i])
            if t.strip() and c >= 0:
                x, y, w, h = d["left"][i], d["top"][i], d["width"][i], d["height"][i]
                out.append({"text": t, "conf": c / 100.0, "box": [x, y, x + w, y + h]})
        return out

    def crop(self, img, field):
        cfg = "--psm 7"
        if self.whitelist and field in DIGITS:
            cfg += " -c tessedit_char_whitelist=0123456789"
        elif self.whitelist and field == "amountNumeric":
            cfg += " -c tessedit_char_whitelist=0123456789.,"
        d = self._data(pad(img), cfg)
        words = [(t, float(c)) for t, c in zip(d["text"], d["conf"]) if t.strip() and float(c) >= 0]
        if not words:
            return "", 0.0
        return " ".join(w for w, _ in words), sum(c for _, c in words) / len(words) / 100.0


class Tess:
    """Tesseract through its C API (tesserocr): model loaded once, like a long-running service."""
    name = "tesseract"

    def __init__(self, whitelist: bool = True, tessdata: str | None = None):
        import tesserocr
        self.tr = tesserocr
        path = (tessdata or "/usr/share/tesseract-ocr/5/tessdata") + "/"
        self.api = tesserocr.PyTessBaseAPI(path=path, lang="eng")
        self.whitelist = whitelist
        self.version = f"tesseract {tesserocr.tesseract_version().strip().splitlines()[0]} / tesserocr 2.13.0"
        self.model_paths = [path + "eng.traineddata"]

    def _set(self, img):
        from PIL import Image
        self.api.SetImage(Image.fromarray(cv2.cvtColor(img, cv2.COLOR_BGR2RGB)))

    def page(self, img):
        self.api.SetPageSegMode(self.tr.PSM.SPARSE_TEXT)  # == --psm 11
        self.api.SetVariable("tessedit_char_whitelist", "")
        self._set(img)
        self.api.Recognize()
        out, it = [], self.api.GetIterator()
        level = self.tr.RIL.WORD
        while it is not None:
            t = it.GetUTF8Text(level)
            if t and t.strip():
                x0, y0, x1, y1 = it.BoundingBox(level)
                out.append({"text": t.strip(), "conf": it.Confidence(level) / 100.0, "box": [x0, y0, x1, y1]})
            if not it.Next(level):
                break
        return out

    def crop(self, img, field):
        self.api.SetPageSegMode(self.tr.PSM.SINGLE_LINE)  # == --psm 7
        wl = ""
        if self.whitelist and field in DIGITS:
            wl = "0123456789"
        elif self.whitelist and field == "amountNumeric":
            wl = "0123456789.,"
        self.api.SetVariable("tessedit_char_whitelist", wl)
        self._set(pad(img))
        text = self.api.GetUTF8Text().strip()
        confs = self.api.AllWordConfidences()
        return text, (sum(confs) / len(confs) / 100.0 if confs else 0.0)


class Rapid:
    name = "rapidocr-onnx"

    def __init__(self):
        import importlib.metadata as md
        import rapidocr
        from rapidocr import RapidOCR
        self.version = f"rapidocr {md.version('rapidocr')} / onnxruntime {md.version('onnxruntime')}"
        mdir = os.path.join(os.path.dirname(rapidocr.__file__), "models")  # models ship inside the pip package
        self.model_paths = [os.path.join(mdir, f) for f in ("PP-OCRv6_det_small.onnx", "PP-OCRv6_rec_small.onnx", "ch_ppocr_mobile_v2.0_cls_mobile.onnx")]
        params = {"EngineConfig.onnxruntime.intra_op_num_threads": THREADS, "EngineConfig.onnxruntime.inter_op_num_threads": 1}
        self.eng = RapidOCR(params=params)

    def page(self, img):
        r = self.eng(img)
        if r is None or r.txts is None:
            return []
        out = []
        for box, t, s in zip(r.boxes, r.txts, r.scores):
            xs, ys = [p[0] for p in box], [p[1] for p in box]
            out.append({"text": t, "conf": float(s), "box": [min(xs), min(ys), max(xs), max(ys)]})
        return out

    def crop(self, img, field):
        r = self.eng(pad(img), use_det=False, use_cls=False, use_rec=True)
        if r is None or not r.txts:
            return "", 0.0
        return " ".join(r.txts), float(np.mean(r.scores))


class Paddle:
    name = "paddleocr"

    def __init__(self, variant: str):
        import importlib.metadata as md
        import paddle
        import paddleocr
        det, rec = (f"PP-OCRv5_{variant}_det", f"PP-OCRv5_{variant}_rec")
        self.version = f"paddleocr {md.version('paddleocr')} / paddlepaddle {md.version('paddlepaddle')}"
        self.models = (det, rec)
        root = os.environ.get("PADDLE_PDX_CACHE_HOME", "/models/paddlex") + "/official_models/"
        self.model_paths = [root + det, root + rec]
        from paddleocr import PaddleOCR, TextRecognition
        self.ocr = PaddleOCR(text_detection_model_name=det, text_recognition_model_name=rec,
                             use_doc_orientation_classify=False, use_doc_unwarping=False, use_textline_orientation=False,
                             cpu_threads=THREADS)
        self.rec = TextRecognition(model_name=rec, cpu_threads=THREADS)

    def page(self, img):
        res = self.ocr.predict(img)
        out = []
        for r in res:
            for t, s, b in zip(r["rec_texts"], r["rec_scores"], r["rec_boxes"]):
                out.append({"text": t, "conf": float(s), "box": [float(v) for v in b]})
        return out

    def crop(self, img, field):
        res = self.rec.predict(input=pad(img))
        r = res[0]
        return r["rec_text"], float(r["rec_score"])


def make(engine: str):
    if engine == "tess":
        return Tess(True)
    if engine == "tess_cli":  # pytesseract CLI, only to quantify per-call process start-up overhead
        return TessCli(True)
    if engine == "tess_nowl":
        return Tess(False)
    if engine == "tess_best":  # tessdata_best (15 MB LSTM model) instead of Debian's 4 MB "fast" model
        return Tess(True, "/models/tessdata_best")
    if engine == "rapid":
        return Rapid()
    if engine == "paddle_mobile":
        return Paddle("mobile")
    if engine == "paddle_server":
        return Paddle("server")
    raise SystemExit(f"unknown engine {engine}")


def dir_size_mb(paths: list[str]) -> float:
    """Total size of the given model files/directories (each adapter lists exactly the models it loads)."""
    total = 0
    for p in paths:
        pp = Path(p)
        if pp.is_file():
            total += pp.stat().st_size
        elif pp.is_dir():
            total += sum(f.stat().st_size for f in pp.rglob("*") if f.is_file())
    return round(total / 1e6, 1)


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--engine", required=True)
    ap.add_argument("--mode", required=True, choices=["page", "crops"])
    ap.add_argument("--data", default="/w/data")
    ap.add_argument("--out", required=True)
    ap.add_argument("--limit", type=int, default=0)
    a = ap.parse_args()

    data = Path(a.data)
    labels = sorted((data / "labels").glob("*.json"))
    if a.limit:
        # deterministic, tier-balanced subset
        labels = [labels[i] for i in sorted({int(k * len(labels) / a.limit) for k in range(a.limit)})]
    rss0 = rss_mb()
    t0 = time.perf_counter()
    eng = make(a.engine)
    load_s = time.perf_counter() - t0

    # warm-up (not counted): first inference initialises lazy state in every engine
    warm = cv2.imread(str(data / json.loads(labels[0].read_text())["image"]))
    t0 = time.perf_counter()
    eng.page(warm) if a.mode == "page" else eng.crop(warm[:60, :300], "payeeName")
    warm_s = time.perf_counter() - t0
    rss_loaded = rss_mb()

    out = Path(a.out)
    out.parent.mkdir(parents=True, exist_ok=True)
    n = 0
    with out.open("w", encoding="utf-8") as fh:
        for lp in labels:
            lab = json.loads(lp.read_text())
            img = cv2.imread(str(data / lab["image"]))
            rec = {"id": lab["id"], "tier": lab["tier"]}
            if a.mode == "page":
                t = time.perf_counter()
                items = eng.page(img)
                rec["time_s"] = time.perf_counter() - t
                rec["size"] = [img.shape[1], img.shape[0]]
                rec["items"] = items
            else:
                crops, total = {}, 0.0
                for fld, poly in lab["field_polygons"].items():
                    xs, ys = [p[0] for p in poly], [p[1] for p in poly]
                    x0, x1 = max(0, int(min(xs)) - 6), min(img.shape[1], int(max(xs)) + 6)
                    y0, y1 = max(0, int(min(ys)) - 6), min(img.shape[0], int(max(ys)) + 6)
                    t = time.perf_counter()
                    text, conf = eng.crop(img[y0:y1, x0:x1], fld)
                    dt = time.perf_counter() - t
                    total += dt
                    crops[fld] = {"text": text, "conf": conf, "time_s": dt}
                rec["time_s"] = total
                rec["crops"] = crops
            fh.write(json.dumps(rec) + "\n")
            n += 1
            if n % 25 == 0:
                print(f"{a.engine}/{a.mode}: {n}/{len(labels)}", flush=True)

    meta = dict(engine=a.engine, mode=a.mode, engine_name=eng.name, version=eng.version, n=n, threads=THREADS,
                load_s=round(load_s, 2), first_inference_s=round(warm_s, 2), rss_before_load_mb=round(rss0, 1),
                rss_after_load_mb=round(rss_loaded, 1), peak_rss_mb=round(peak_mb(), 1), peak_child_rss_mb=round(peak_child_mb(), 1),
                model_mb=dir_size_mb(getattr(eng, "model_paths", [])),
                python=sys.version.split()[0])
    out.with_suffix(".meta.json").write_text(json.dumps(meta, indent=1), encoding="utf-8")
    print(json.dumps(meta))


if __name__ == "__main__":
    main()
