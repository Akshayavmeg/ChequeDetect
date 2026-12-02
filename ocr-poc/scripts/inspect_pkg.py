import inspect, re
from paddleocr import PaddleOCR, TextDetection
print("PaddleOCR params:", [p for p in inspect.signature(PaddleOCR.__init__).parameters if any(k in p for k in ("thread","mkldnn","limit","side","shape","precision","batch","cache","engine","thresh","ratio"))])
print("TextDetection params:", list(inspect.signature(TextDetection.__init__).parameters))
for m in ("PP-OCRv5_mobile_det","PP-OCRv5_mobile_rec"):
    s = open(f"/models/official_models/{m}/inference.json").read()
    ops = re.findall(r'"([a-z_0-9]+\.[a-z_0-9]+)"', s)
    from collections import Counter
    print(m, "bytes", len(s), "top ops", Counter(ops).most_common(14))
    y = open(f"/models/official_models/{m}/inference.yml").read()
    print(re.findall(r"(?:resize|limit|shape|scale)[^\n]*", y)[:8])
