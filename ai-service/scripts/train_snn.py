"""Lightweight, memory-safe training of the signature Siamese network.   python scripts/train_snn.py <dataset_dir> <out_dir> [--epochs 5] [--batch 8]

HONEST SCOPE. 110 signature crops, 4 account numbers, NO forgeries and NO verified same-signer labels (several accounts hold many different hands). Training is
SELF-SUPERVISED: a positive pair = two augmented views of ONE crop, a negative pair = views of two DIFFERENT crops. Evaluation measures "same crop, other view" versus
"different crop" on held-out crops. It is NOT forgery-detection accuracy and NOT same-writer accuracy.
Splits by image from the 80 Development crops (60/20/20, fixed seed). The 30 Sealed Test crops are never read.
Memory: images are read from disk one at a time (no dataset held in RAM); a guard stops training and keeps the last checkpoint when free RAM falls below --min-free-gb.
"""
import argparse
import ctypes
import json
import random
import sys
import time
from pathlib import Path

import cv2
import numpy as np
import torch
import torch.nn.functional as F

torch.set_num_threads(2)
sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from app.signature_analysis.preprocess import H, W, to_input  # noqa: E402
from app.signature_analysis.snn import Siamese  # noqa: E402

SEED = 20261204
rng = np.random.default_rng(SEED)


def free_gb() -> float:
    class MS(ctypes.Structure):
        _fields_ = [("l", ctypes.c_ulong), ("load", ctypes.c_ulong), ("tp", ctypes.c_ulonglong), ("ap", ctypes.c_ulonglong), ("tpf", ctypes.c_ulonglong), ("apf", ctypes.c_ulonglong), ("tv", ctypes.c_ulonglong), ("av", ctypes.c_ulonglong), ("ae", ctypes.c_ulonglong)]
    m = MS(); m.l = ctypes.sizeof(MS); ctypes.windll.kernel32.GlobalMemoryStatusEx(ctypes.byref(m))  # Windows only
    return m.ap / 2**30


def augment(crop: np.ndarray, strength: float = 1.0) -> np.ndarray:
    h, w = crop.shape[:2]
    m = cv2.getRotationMatrix2D((w / 2, h / 2), rng.uniform(-6, 6) * strength, 1 + rng.uniform(-0.12, 0.12) * strength)
    m[0, 1] += rng.uniform(-0.12, 0.12) * strength
    m[:, 2] += (rng.uniform(-0.06, 0.06) * w * strength, rng.uniform(-0.06, 0.06) * h * strength)
    img = cv2.warpAffine(crop, m, (w, h), borderMode=cv2.BORDER_REPLICATE)
    r = rng.random()
    if r < 0.25: img = cv2.erode(img, np.ones((2, 2), np.uint8))
    elif r < 0.5: img = cv2.dilate(img, np.ones((2, 2), np.uint8))
    if rng.random() < 0.5: img = cv2.GaussianBlur(img, (3, 3), rng.uniform(0.3, 1.2))
    return np.clip(img.astype(np.float32) * rng.uniform(0.85, 1.15) + rng.normal(0, 4 * strength, img.shape), 0, 255).astype(np.uint8)


def view(path: Path, strength: float) -> torch.Tensor:
    return torch.from_numpy(to_input(augment(cv2.imread(str(path)), strength)))  # read one image from disk, use, discard


def pairs(files: list[Path], n: int, strength: float):
    a, b, y = [], [], []
    for _ in range(n):
        i = int(rng.integers(len(files))); j = int(rng.integers(len(files)))
        while j == i: j = int(rng.integers(len(files)))
        a += [view(files[i], strength), view(files[i], strength)]
        b += [view(files[i], strength), view(files[j], strength)]
        y += [1.0, 0.0]
    return torch.stack(a), torch.stack(b), torch.tensor(y)


def contrastive(sim, y, margin=0.4):
    d = 1 - sim
    return (y * d.pow(2) + (1 - y) * F.relu(margin - d).pow(2)).mean()


def auc(pos, neg):
    allv = np.concatenate([pos, neg]); order = allv.argsort().argsort() + 1
    return float((order[: len(pos)].sum() - len(pos) * (len(pos) + 1) / 2) / (len(pos) * len(neg)))


def scores(net, files, n, strength):
    with torch.no_grad():
        a, b, y = pairs(files, n, strength); s = net(a, b).numpy()
    return s[y.numpy() == 1], s[y.numpy() == 0]


def main() -> None:
    ap = argparse.ArgumentParser(); ap.add_argument("dataset", type=Path); ap.add_argument("out", type=Path)
    ap.add_argument("--epochs", type=int, default=5); ap.add_argument("--batch", type=int, default=8)
    ap.add_argument("--steps", type=int, default=20); ap.add_argument("--patience", type=int, default=3); ap.add_argument("--min-free-gb", type=float, default=1.0)
    a = ap.parse_args()
    here = Path(__file__).resolve().parents[1] / "app/signature_analysis/data/reference_index.json"
    idx = json.loads(here.read_text(encoding="utf-8")); split = {k: v["split"] for k, v in idx["records"].items()}
    dev = sorted(p for p, s in split.items() if s == "Development"); sealed = [p for p, s in split.items() if s != "Development"]
    random.Random(SEED).shuffle(dev); n = len(dev); ntr, nva = int(0.6 * n), int(0.2 * n)
    parts = {"train": dev[:ntr], "validation": dev[ntr: ntr + nva], "test": dev[ntr + nva:]}
    P = {k: [a.dataset / "signatures" / x for x in v] for k, v in parts.items()}
    print({k: len(v) for k, v in parts.items()}, "sealed never read:", len(sealed), flush=True)
    a.out.mkdir(parents=True, exist_ok=True)
    net = Siamese(); opt = torch.optim.AdamW(net.parameters(), lr=1e-3, weight_decay=1e-4)
    t0 = time.time(); best, bad, done, stop = 1e9, 0, 0, "completed"
    for ep in range(a.epochs):
        if free_gb() < a.min_free_gb: stop = f"MEMORY_GUARD free {free_gb():.2f} GB < {a.min_free_gb}"; break
        net.train(); tot = 0.0
        for _ in range(a.steps):
            x, y_, z = pairs(P["train"], a.batch // 2 or 1, 1.0)
            opt.zero_grad(); loss = contrastive(net(x, y_), z)
            if not torch.isfinite(loss): stop = "NAN_LOSS"; break
            loss.backward(); opt.step(); tot += float(loss)
        if stop == "NAN_LOSS": break
        net.eval()
        with torch.no_grad():
            x, y_, z = pairs(P["validation"], 24, 1.0); v = float(contrastive(net(x, y_), z))
        if not np.isfinite(v): stop = "NAN_VAL_LOSS"; break
        torch.save(net.state_dict(), a.out / f"checkpoint_epoch{ep + 1}.pt"); done = ep + 1
        print(f"epoch {ep + 1}/{a.epochs} train_loss {tot / a.steps:.4f} val_loss {v:.4f} elapsed {time.time() - t0:.0f}s free_ram {free_gb():.2f}GB", flush=True)
        if v < best: best, bad = v, 0; torch.save(net.state_dict(), a.out / "snn_v1.pt")
        else:
            bad += 1
            if bad >= a.patience: stop = "EARLY_STOP"; break
    if done == 0 or not (a.out / "snn_v1.pt").exists(): print("No usable checkpoint; stopped:", stop); sys.exit(1)
    net.load_state_dict(torch.load(a.out / "snn_v1.pt", weights_only=True)); net.eval()
    vp, vn = scores(net, P["validation"], 150, 1.0)
    X = np.concatenate([vp, vn]); Y = np.concatenate([np.ones(len(vp)), np.zeros(len(vn))]); ca, cb = 1.0, 0.0
    for _ in range(4000):
        g = 1 / (1 + np.exp(-(ca * X + cb))) - Y; ca -= 0.5 * float((g * X).mean()); cb -= 0.5 * float(g.mean())
    tm, tx = float(np.quantile(vn, 0.95)), float(np.quantile(vp, 0.05))
    tp, tn = scores(net, P["test"], 150, 1.0)
    res = {"test_auc": auc(tp, tn), "validation_auc": auc(vp, vn), "test_match_rate_positives": float((tp >= tm).mean()), "test_false_match_rate_negatives": float((tn >= tm).mean()),
           "test_pos_mean_sim": float(tp.mean()), "test_neg_mean_sim": float(tn.mean()), "test_pairs": [int(len(tp)), int(len(tn))]}
    card = {"name": "Siamese Neural Network", "version": "snn-v1-lite-selfsupervised", "weights": "snn_v1.pt", "embedding_dim": 128, "input": [H, W],
            "architecture": "shared CNN encoder (4 x [conv3x3-BN-ReLU x2 + maxpool]; 8-16-32-48 channels) -> FC 128 -> 128-d L2-normalised embedding; cosine similarity of the twin embeddings",
            "loss": "contrastive (margin 0.4 on cosine distance)", "training": "SELF-SUPERVISED; no forgery or same-signer labels exist",
            "run": {"epochs_requested": a.epochs, "epochs_completed": done, "batch_pairs": a.batch // 2, "steps_per_epoch": a.steps, "stopped": stop, "seconds": round(time.time() - t0)},
            "splits": {k: len(v) for k, v in parts.items()} | {"sealed_test_unused": len(sealed)},
            "calibration": {"a": ca, "b": cb, "method": "logistic fit of cosine similarity on VALIDATION pairs only"},
            "thresholds": {"match": tm, "mismatch": tx, "method": "validation quantiles (match = 95th pct of negatives, mismatch = 5th pct of positives)"},
            "evaluation_on_held_out_test_images": res,
            "limitations": ["Self-supervised on a handful of crops: measures invariance to distortions of one crop vs separation of different crops, NOT forgery detection or same-writer accuracy.",
                            "Four accounts only; account membership is not a same-signer label.", "The score is a model similarity score, not a probability that a signature is authentic. Not production-ready."], "seed": SEED}
    (a.out / "model_card.json").write_text(json.dumps(card, indent=2), encoding="utf-8"); print(json.dumps(card["evaluation_on_held_out_test_images"], indent=1))


if __name__ == "__main__":
    main()
