"""Edge-case checks for HybridOCR. Generic synthetic strings only; plain asserts; run inside the offline container."""
import numpy as np, cv2
from hybrid_ocr import HybridOCR, load_image, valid_polygon, sort_reading_order, crop_polygon
from common import generic_image

ok = []
def check(name, cond):
    assert cond, name; ok.append(name)

# --- pure helpers
check("nan polygon rejected", valid_polygon([[0, 0], [10, 0], [10, float("nan")], [0, 10]], 100, 100) is None)
check("degenerate (zero-area) polygon rejected", valid_polygon([[5, 5]] * 4, 100, 100) is None)
check("fully outside polygon rejected", valid_polygon([[-50, -50], [-40, -50], [-40, -40], [-50, -40]], 100, 100) is None)
check("3-point polygon rejected", valid_polygon([[0, 0], [10, 0], [10, 10]], 100, 100) is None)
check("garbage polygon rejected", valid_polygon("abc", 100, 100) is None)
p = valid_polygon([[-5, -5], [50, -5], [50, 20], [-5, 20]], 100, 100)
check("partially outside polygon kept with ORIGINAL coordinates", p is not None and p[0].tolist() == [-5.0, -5.0])
boxes = [np.float32([[x, y], [x + 40, y], [x + 40, y + 10], [x, y + 10]]) for x, y in [(200, 5), (10, 8), (10, 60), (150, 62)]]
check("reading order: rows top-to-bottom, left-to-right within row", sort_reading_order(boxes) == [1, 0, 2, 3])
# --- cropping
img = np.full((300, 300, 3), 255, np.uint8)
wide = crop_polygon(img, np.float32([[20, 20], [220, 20], [220, 60], [20, 60]]))
check("wide crop keeps orientation", wide.shape[1] > wide.shape[0])
tall = crop_polygon(img, np.float32([[20, 20], [60, 20], [60, 220], [20, 220]]))
check("tall crop rotated 90 deg to horizontal", tall.shape[1] > tall.shape[0])
tilt = crop_polygon(img, np.float32([[50, 100], [150, 80], [155, 100], [55, 120]]))
check("tilted crop produced", tilt is not None and tilt.size > 0)
check("1px-wide crop rejected, no exception", crop_polygon(img, np.float32([[10, 10], [11, 10], [11, 50], [10, 50]])) is None)
# --- input validation
for name, bad in [("None", None), ("empty array", np.zeros((0, 0, 3), np.uint8)), ("1x1", np.zeros((1, 1, 3), np.uint8)),
                  ("float dtype", np.zeros((50, 50, 3), np.float32)), ("5 channels", np.zeros((50, 50, 5), np.uint8)), ("4D", np.zeros((2, 50, 50, 3), np.uint8))]:
    try: load_image(bad); check(f"invalid input '{name}' rejected", False)
    except ValueError as e: check(f"invalid input '{name}' rejected ({e})", True)
check("grayscale accepted", load_image(np.zeros((50, 50), np.uint8)).shape == (50, 50, 3))
check("BGRA accepted", load_image(np.zeros((50, 50, 4), np.uint8)).shape == (50, 50, 3))
# --- end to end through the models
h = HybridOCR(cpu_threads=2)
o = h.predict("/nonexistent/file.png"); check(f"missing file -> error code, no exception ({o.error})", o.error == "INVALID_IMAGE" and o.lines == [])
o = h.predict(None); check("None -> error code", o.error == "INVALID_IMAGE")
o = h.predict(np.full((200, 600, 3), 255, np.uint8)); check("blank white image -> 0 lines, no error", o.error is None and o.lines == [])
o = h.predict(np.random.default_rng(0).integers(0, 256, (200, 600, 3), dtype=np.uint8)); check("noise image -> no exception", o.error is None or o.error.startswith("INFERENCE_ERROR"))
generic_image("/tmp/g.png")
o = h.predict("/tmp/g.png"); W, H = 900, 220
check("generic image -> 2 lines", o.error is None and len(o.lines) == 2)
for l in o.lines:
    x0, y0, x1, y1 = l.bbox
    check("bbox valid and inside image", 0 <= x0 < x1 <= W and 0 <= y0 < y1 <= H)
    check("polygon has 4 finite points", len(l.polygon) == 4 and np.isfinite(np.array(l.polygon)).all())
    check("score in [0,1]", 0.0 <= l.score <= 1.0)
check("lines in reading order (top first)", o.lines[0].bbox[1] < o.lines[1].bbox[1])
img = cv2.imread("/tmp/g.png"); o2 = h.predict(img)
check("ndarray input == path input", [l.text for l in o2.lines] == [l.text for l in o.lines])
o3 = HybridOCR(cpu_threads=2, min_score=0.999).predict("/tmp/g.png"); check("min_score filters lines", len(o3.lines) < len(o.lines))
print(f"ALL {len(ok)} CHECKS PASSED")
