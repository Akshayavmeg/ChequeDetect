"""Which model/op trips the oneDNN path? Run det and rec separately with mkldnn on, plus the op inventory of each graph."""
import re, sys, json, traceback
from collections import Counter
from common import generic_image
from paddleocr import TextDetection, TextRecognition
generic_image("/tmp/g.png")
for m in ("PP-OCRv5_mobile_det", "PP-OCRv5_mobile_rec"):
    s = open(f"/models/official_models/{m}/inference.json").read()
    names = Counter(re.findall(r'"(?:pd_op|onednn_op|cf)\.([a-z_0-9]+)"', s))
    print(m, "ops:", dict(names.most_common(30)))
for cls, m in ((TextDetection, "PP-OCRv5_mobile_det"), (TextRecognition, "PP-OCRv5_mobile_rec")):
    for mk in (True, False):
        try:
            mod = cls(model_name=m, device="cpu", enable_mkldnn=mk)
            r = list(mod.predict("/tmp/g.png"))
            print(f"{m} mkldnn={mk}: OK")
        except Exception as e:
            print(f"{m} mkldnn={mk}: FAIL {type(e).__name__}: {str(e)[:260]}")
