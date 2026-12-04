"""B4 evaluation metrics for field detection, computed from predictions and CONFIRMED ground truth boxes (numbers only, no images). Nothing is invented: a metric that the sample size
cannot support is returned as None with the reason. Inputs: gt  = {image: [{cls, bbox[x0,y0,x1,y1]}]} ; pred = {image: [{cls, score, bbox}]}.
Missed-field rate = ground-truth fields with no matching detection at IoU>=0.5 / all ground-truth fields. A missed field is NOT_DETECTED_NEEDS_REVIEW in the product, never 'absent'."""
import numpy as np

MIN_FOR_MAP_5095 = 30  # project-owner default: fewer ground-truth boxes in a class -> mAP@0.50:0.95 is not reported


def iou(a, b):
    i = max(0, min(a[2], b[2]) - max(a[0], b[0])) * max(0, min(a[3], b[3]) - max(a[1], b[1]))
    u = (a[2] - a[0]) * (a[3] - a[1]) + (b[2] - b[0]) * (b[3] - b[1]) - i
    return i / u if u else 0.0


def match(gt, pred, cls, thr):
    """greedy by score; returns (tp flags aligned with sorted preds, scores, n_gt)"""
    tp, sc, ngt = [], [], 0
    for img in set(gt) | set(pred):
        g = [x["bbox"] for x in gt.get(img, []) if x["cls"] == cls]; ngt += len(g); used = [False] * len(g)
        for p in sorted((x for x in pred.get(img, []) if x["cls"] == cls), key=lambda x: -x["score"]):
            best, bi = 0.0, -1
            for j, gb in enumerate(g):
                v = iou(p["bbox"], gb)
                if not used[j] and v > best: best, bi = v, j
            hit = best >= thr and bi >= 0
            if hit: used[bi] = True
            tp.append(hit); sc.append(p["score"])
    return np.array(tp, dtype=bool), np.array(sc), ngt


def ap(gt, pred, cls, thr):
    tp, sc, ngt = match(gt, pred, cls, thr)
    if ngt == 0: return None
    if len(tp) == 0: return 0.0
    o = np.argsort(-sc); t = tp[o]; ctp = np.cumsum(t); cfp = np.cumsum(~t)
    rec = ctp / ngt; prec = ctp / np.maximum(ctp + cfp, 1)
    mrec = np.concatenate([[0], rec, [1]]); mpre = np.concatenate([[0], prec, [0]])
    for i in range(len(mpre) - 2, -1, -1): mpre[i] = max(mpre[i], mpre[i + 1])  # all-point interpolation
    idx = np.where(mrec[1:] != mrec[:-1])[0]
    return float(np.sum((mrec[idx + 1] - mrec[idx]) * mpre[idx + 1]))


def evaluate(gt, pred, classes, score_thr=0.25, inference_ms=None, peak_ram_mb=None):
    per, n_imgs = {}, len(gt)
    for c in classes:
        tp, sc, ngt = match(gt, {k: [p for p in v if p["score"] >= score_thr] for k, v in pred.items()}, c, 0.5)
        ntp = int(tp.sum()); npred = len(tp)
        a50 = ap(gt, pred, c, 0.5)
        aps = [ap(gt, pred, c, t) for t in np.arange(0.5, 0.96, 0.05)] if ngt >= MIN_FOR_MAP_5095 else None
        per[c] = dict(gt_boxes=ngt, predictions_at_score_thr=npred, precision=None if npred == 0 else round(ntp / npred, 4), recall=None if ngt == 0 else round(ntp / ngt, 4),
                      ap50=None if a50 is None else round(a50, 4), ap50_95=None if aps is None else round(float(np.mean(aps)), 4),
                      ap50_95_note=None if aps is not None else f"not reported: fewer than {MIN_FOR_MAP_5095} ground-truth boxes",
                      missed_field_rate=None if ngt == 0 else round(1 - ntp / ngt, 4), false_detections=npred - ntp)
    a = [v["ap50"] for v in per.values() if v["ap50"] is not None]; b = [v["ap50_95"] for v in per.values() if v["ap50_95"] is not None]
    tot_fp = sum(v["false_detections"] for v in per.values())
    return dict(images=n_imgs, score_threshold=score_thr, per_class=per, map50=round(float(np.mean(a)), 4) if a else None, map50_95=round(float(np.mean(b)), 4) if len(b) == len(per) and b else None,
                false_detections_per_image=round(tot_fp / n_imgs, 4) if n_imgs else None, cpu_inference_ms_per_image=inference_ms, peak_ram_mb=peak_ram_mb,
                caveat="Computed on the supplied validation images only. Not a generalisation or production-accuracy estimate.")
