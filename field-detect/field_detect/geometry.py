"""Pure-numpy geometry a real YOLOX-Nano detector will need: letterbox (aspect-preserving resize + pad), NMS, and mapping boxes back to ORIGINAL image pixels. Tested without any model."""
import numpy as np


def letterbox_params(w: int, h: int, size: int = 416) -> tuple[float, int, int]:
    """scale and the (left, top) padding of a w x h image letterboxed into size x size"""
    r = min(size / w, size / h)
    return r, int((size - round(w * r)) // 2), int((size - round(h * r)) // 2)


def to_original(boxes: np.ndarray, w: int, h: int, size: int = 416) -> np.ndarray:
    """boxes (N,4) x0,y0,x1,y1 in letterboxed model space -> original pixels, clipped to the image"""
    r, px, py = letterbox_params(w, h, size)
    b = np.asarray(boxes, dtype=float).reshape(-1, 4).copy()
    b[:, [0, 2]] = (b[:, [0, 2]] - px) / r
    b[:, [1, 3]] = (b[:, [1, 3]] - py) / r
    b[:, [0, 2]] = b[:, [0, 2]].clip(0, w)
    b[:, [1, 3]] = b[:, [1, 3]].clip(0, h)
    return b


def iou_matrix(a: np.ndarray, b: np.ndarray) -> np.ndarray:
    ix = np.clip(np.minimum(a[:, None, 2], b[None, :, 2]) - np.maximum(a[:, None, 0], b[None, :, 0]), 0, None)
    iy = np.clip(np.minimum(a[:, None, 3], b[None, :, 3]) - np.maximum(a[:, None, 1], b[None, :, 1]), 0, None)
    inter = ix * iy
    aa = (a[:, 2] - a[:, 0]) * (a[:, 3] - a[:, 1]); ab = (b[:, 2] - b[:, 0]) * (b[:, 3] - b[:, 1])
    return inter / np.maximum(aa[:, None] + ab[None, :] - inter, 1e-9)


def nms(boxes: np.ndarray, scores: np.ndarray, iou_thr: float = 0.45) -> list[int]:
    """class-wise use: call once per class. Returns kept indices, highest score first. Overlapping fields of DIFFERENT classes are therefore never suppressed."""
    order, keep = list(np.argsort(-np.asarray(scores))), []
    while order:
        i = order.pop(0); keep.append(int(i))
        if order: order = [j for j, v in zip(order, iou_matrix(boxes[[i]], boxes[order])[0]) if v <= iou_thr]
    return keep


def decode_yolox(out: np.ndarray, w: int, h: int, n_classes: int, conf_thr: float = 0.25, iou_thr: float = 0.45, size: int = 416, max_det: int = 100):
    """YOLOX output WITH decoding already applied (ONNX export `decode_in_inference=True`): rows [cx, cy, w, h, objectness, class_0..class_{C-1}] in letterboxed pixels.
    Returns [(class_index, score, (x0,y0,x1,y1) in ORIGINAL pixels)] after class-wise NMS (overlapping fields of different classes both survive)."""
    o = np.asarray(out, dtype=float).reshape(-1, 5 + n_classes)
    cls = o[:, 5:].argmax(1); score = o[:, 4] * o[np.arange(len(o)), 5 + cls]
    keep = score >= conf_thr; o, cls, score = o[keep], cls[keep], score[keep]
    if not len(o): return []
    xyxy = np.stack([o[:, 0] - o[:, 2] / 2, o[:, 1] - o[:, 3] / 2, o[:, 0] + o[:, 2] / 2, o[:, 1] + o[:, 3] / 2], 1)
    xyxy = to_original(xyxy, w, h, size)
    res = []
    for c in np.unique(cls):
        idx = np.where(cls == c)[0]
        for k in nms(xyxy[idx], score[idx], iou_thr): res.append((int(c), float(score[idx][k]), tuple(float(v) for v in xyxy[idx][k])))
    res = [r for r in res if r[2][2] > r[2][0] and r[2][3] > r[2][1]]
    return sorted(res, key=lambda r: -r[1])[:max_det]
