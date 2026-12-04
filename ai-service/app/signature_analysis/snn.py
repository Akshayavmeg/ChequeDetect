"""Siamese neural network for signature comparison (PyTorch).

Architecture: one shared convolutional encoder maps a 1x48x128 ink image to a 128-d L2-normalised embedding; two signatures are compared by the cosine similarity of
their embeddings (twin branches = the same weights applied twice). Trained with a contrastive loss (see scripts/train_snn.py). The percentage shown to a user comes from a
logistic calibration of the cosine similarity fitted on a held-out validation set; it is a MODEL SIMILARITY SCORE, not a probability that a signature is authentic.
"""
import json
from pathlib import Path

import numpy as np
import torch
import torch.nn as nn
import torch.nn.functional as F

EMB = 128


def _block(i: int, o: int) -> nn.Sequential:
    return nn.Sequential(nn.Conv2d(i, o, 3, padding=1, bias=False), nn.BatchNorm2d(o), nn.ReLU(inplace=True), nn.Conv2d(o, o, 3, padding=1, bias=False), nn.BatchNorm2d(o), nn.ReLU(inplace=True), nn.MaxPool2d(2))


class Encoder(nn.Module):
    def __init__(self) -> None:
        super().__init__()
        self.features = nn.Sequential(_block(1, 8), _block(8, 16), _block(16, 32), _block(32, 48))  # 48x128 -> 3x8
        self.head = nn.Sequential(nn.Flatten(), nn.Dropout(0.3), nn.Linear(48 * 3 * 8, 128), nn.ReLU(inplace=True), nn.Linear(128, EMB))

    def forward(self, x: torch.Tensor) -> torch.Tensor:
        return F.normalize(self.head(self.features(x)), dim=1)


class Siamese(nn.Module):
    """Two branches sharing one encoder; forward returns the cosine similarity of the pair."""

    def __init__(self) -> None:
        super().__init__()
        self.encoder = Encoder()

    def forward(self, a: torch.Tensor, b: torch.Tensor) -> torch.Tensor:
        return (self.encoder(a) * self.encoder(b)).sum(dim=1)


class Scorer:
    """Loaded model + calibration + thresholds (all from the model card produced by training)."""

    def __init__(self, model_dir: Path) -> None:
        card = json.loads((model_dir / "model_card.json").read_text(encoding="utf-8"))
        self.card = card
        self.net = Siamese()
        self.net.load_state_dict(torch.load(model_dir / card["weights"], map_location="cpu", weights_only=True))
        self.net.eval()
        self.a, self.b = card["calibration"]["a"], card["calibration"]["b"]
        self.t_match, self.t_mismatch = card["thresholds"]["match"], card["thresholds"]["mismatch"]

    @torch.no_grad()
    def embed(self, arr: np.ndarray) -> np.ndarray:  # (1, H, W) -> (EMB,)
        return self.net.encoder(torch.from_numpy(arr[None])).numpy()[0]

    def similarity(self, ea: np.ndarray, eb: np.ndarray) -> float:
        return float(np.dot(ea, eb))

    def percent(self, sim: float) -> float:
        """Calibrated model similarity score 0..100 (logistic fit of the cosine similarity on held-out validation pairs)."""
        return float(100.0 / (1.0 + np.exp(-(self.a * sim + self.b))))

    def verdict(self, sim: float) -> str:
        return "MATCH" if sim >= self.t_match else "MISMATCH" if sim <= self.t_mismatch else "INCONCLUSIVE"
