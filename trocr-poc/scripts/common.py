"""Shared helpers. GENERIC test crops only: short generic phrases rendered at run time in handwriting-STYLE fonts (SIL OFL, from ocr-eval/fonts).
These are not cheque images and not real handwriting, so they measure loading, memory and speed, NOT handwriting accuracy."""
import glob, json, os, resource, time
import psutil
from PIL import Image, ImageDraw, ImageFont

TEXTS = ["Test Payee Alpha", "Fifteen Thousand Rupees Only", "15000", "12 05 2026", "Mock Holder One"]
FONTS = ["Caveat.ttf", "IndieFlower.ttf", "Kalam.ttf"]

def crops(font_dir="/fonts", height=64):
    out = []
    for fn in FONTS:
        font = ImageFont.truetype(os.path.join(font_dir, fn), int(height * 0.8))
        for t in TEXTS:
            l, tp, r, b = font.getbbox(t)
            img = Image.new("RGB", (r - l + 40, height + 24), (250, 250, 250))
            ImageDraw.Draw(img).text((20 - l, 12 - tp + 2), t, fill=(25, 25, 112), font=font)
            out.append((t, fn, img))
    return out

def cer(a, b):
    a, b = a.lower().strip(), b.lower().strip()
    p = list(range(len(b) + 1))
    for i, ca in enumerate(a, 1):
        c = [i]
        for j, cb in enumerate(b, 1):
            c.append(min(p[j] + 1, c[j - 1] + 1, p[j - 1] + (ca != cb)))
        p = c
    return p[-1] / max(1, len(a))

def rss_mb():
    return psutil.Process().memory_info().rss / 1e6

def peak_rss_mb():
    return resource.getrusage(resource.RUSAGE_SELF).ru_maxrss / 1e3   # KB on Linux

def stats(xs):
    xs = sorted(xs)
    return {"n": len(xs), "mean_s": round(sum(xs) / len(xs), 3), "median_s": round(xs[len(xs) // 2], 3), "max_s": round(xs[-1], 3), "min_s": round(xs[0], 3)}
