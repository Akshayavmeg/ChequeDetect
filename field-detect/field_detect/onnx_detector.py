"""Real detector adapter (ONNX Runtime, CPU). IMPLEMENTED_NOT_VERIFIED: no trained model exists, so this has never run on a real model. It refuses to load unless
FIELD_DETECT_MODEL_PATH exists AND its sha256 equals FIELD_DETECT_MODEL_SHA256 (the model whose export was validated against the original). onnxruntime is imported lazily and is not a
dependency of this image until a model is approved."""
import hashlib, os

import numpy as np

from field_detect.detector import CLASSES, Detection, ModelInfo
from field_detect.geometry import decode_yolox, letterbox_params


class OnnxDetector:
    source = "YOLOX_NANO_EXPERIMENTAL"

    def __init__(self, path: str, sha256: str, classes: list[str], size: int = 416):
        data = open(path, "rb").read()
        if hashlib.sha256(data).hexdigest() != sha256.lower(): raise RuntimeError("model file does not match the approved sha256")
        if any(c not in CLASSES for c in classes): raise RuntimeError("model declares a class outside the 8 field classes")
        import onnxruntime as ort  # lazy
        self.sess = ort.InferenceSession(data, providers=["CPUExecutionProvider"]); self.classes, self.size = classes, size
        self.info = ModelInfo(os.path.basename(path), sha256.lower())

    def detect(self, rgb, width, height):
        r, px, py = letterbox_params(width, height, self.size)
        im = rgb.resize((round(width * r), round(height * r)))
        canvas = np.full((self.size, self.size, 3), 114, np.uint8); canvas[py:py + im.height, px:px + im.width] = np.asarray(im)
        x = canvas.transpose(2, 0, 1)[None].astype(np.float32)  # YOLOX takes BGR 0-255 without normalisation; the export-time channel order must match training and is validated with the model
        out = self.sess.run(None, {self.sess.get_inputs()[0].name: x})[0][0]
        return [Detection(self.classes[c], s, b) for c, s, b in decode_yolox(out, width, height, len(self.classes), size=self.size)]
