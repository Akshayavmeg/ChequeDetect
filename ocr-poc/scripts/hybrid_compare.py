"""Compare saved outputs (results/hybrid/runs.jsonl): latency table + text / score / polygon consistency vs the standard pipeline.
Runs on the host (plain python + numpy). Uses only generic-test-image outputs."""
import json, sys
import numpy as np

rows = [json.loads(l) for l in open("results/hybrid/runs.jsonl") if '"impl"' in l]
runs = {}
for r in rows:
    if r.get("n", 0) >= 20 and "error" not in r:
        runs[(r["impl"], r["img"], r["threads"])] = r   # last full run wins

def poly_iou(a, b):
    import cv2
    a, b = np.float32(a), np.float32(b)
    ia, _ = cv2.intersectConvexConvex(a, b)
    ua = cv2.contourArea(a) + cv2.contourArea(b) - ia
    return ia / ua if ua > 0 else 0.0

def compare(ref, other):
    """Match each reference line to the other pipeline's nearest line by polygon centre."""
    rc = [np.mean(p, 0) for _, _, p in ref]; oc = [np.mean(p, 0) for _, _, p in other]
    used, pairs = set(), []
    for i, c in enumerate(rc):
        if not oc: break
        d = [np.linalg.norm(c - o) if j not in used else 1e9 for j, o in enumerate(oc)]
        j = int(np.argmin(d))
        if d[j] < 1e8: used.add(j); pairs.append((i, j))
    same_text = sum(ref[i][0] == other[j][0] for i, j in pairs)
    ds = [abs(ref[i][1] - other[j][1]) for i, j in pairs]
    iou = [poly_iou(ref[i][2], other[j][2]) for i, j in pairs]
    cd = [float(np.max(np.linalg.norm(np.float32(ref[i][2]) - np.float32(other[j][2]), axis=1))) if len(ref[i][2]) == len(other[j][2]) else float("nan") for i, j in pairs]
    order_same = [i for i, _ in sorted(pairs, key=lambda x: x[1])] == [i for i, _ in pairs] if pairs else True
    return dict(n_ref=len(ref), n_other=len(other), matched=len(pairs), same_text=f"{same_text}/{len(pairs)}",
                max_score_diff=round(max(ds), 4) if ds else None, min_iou=round(min(iou), 4) if iou else None,
                max_corner_dist_px=round(max(cd), 2) if cd else None, same_order=order_same)

print("## Latency (threads=2 unless noted), 20 measured iterations after 5 warm-up")
print("| Image | Impl | Threads | Mean s | Median s | p95 s | CPU cores | Peak RSS MB | Detections |")
print("|---|---|---|---|---|---|---|---|---|")
for (impl, img, th), r in sorted(runs.items(), key=lambda kv: (kv[0][1], kv[0][2], kv[0][0])):
    print(f"| {img} {r['size'][0]}x{r['size'][1]} | {impl} | {th} | {r['mean']} | {r['median']} | {r['p95']} | {r['cpu_cores_used']} | {r['peak_rss_mb']} | {r['detections']} |")
print("\n## Consistency vs standard pipeline (threads=2)")
for img in "ABRV":
    ref = runs.get(("standard", img, 2))
    if not ref: continue
    for impl in ("separate", "hybrid"):
        o = runs.get((impl, img, 2))
        if o: print(f"- {img} {impl}: {compare(ref['output'], o['output'])}")
print("\n## Hybrid vs separate (isolates the oneDNN-on-recognition effect)")
for img in "ABRV":
    s, h = runs.get(("separate", img, 2)), runs.get(("hybrid", img, 2))
    if s and h: print(f"- {img}: {compare(s['output'], h['output'])}")
print("\n## Text differences (generic test strings only)")
for img in "ABRV":
    ref = runs.get(("standard", img, 2)); h = runs.get(("hybrid", img, 2))
    if not (ref and h): continue
    rt = [t for t, _, _ in ref["output"]]; ht = [t for t, _, _ in h["output"]]
    for t in ht:
        if t not in rt: print(f"- {img}: hybrid-only text: {t!r}")
    for t in rt:
        if t not in ht: print(f"- {img}: standard-only text: {t!r}")
