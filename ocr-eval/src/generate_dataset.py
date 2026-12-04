"""Reproducible SYNTHETIC cheque dataset generator (M3 Stage 0).

Everything produced here is synthetic: fictional bank names, generated people/businesses, routing numbers
with the unassigned "99" prefix (valid ABA checksum, not a real bank), and a visible
"SYNTHETIC SPECIMEN" mark on every image. No real customer data is used anywhere.

    python generate_dataset.py --out /w/data --seed 20261127 --per-tier 100

Cheque format assumptions (documented in docs/M3-STAGE-0-OCR-EVALUATION.md):
  * US-style personal/business cheque, 1200x550 px base (~6in x 2.75in at 200 DPI).
  * Routing = 9 digits, ABA 3-7-1 checksum. Account = 10-12 digits. Cheque number = 4-6 digits.
  * MICR line is rendered with an ordinary monospace font (NOT real E-13B / magnetic ink).
  * Dates: MM/DD/YYYY (layouts A, C) or "Month D, YYYY" (layout B). Ground truth is ISO YYYY-MM-DD.
  * Amount in words: "Four thousand five hundred and 37/100".
"""

from __future__ import annotations

import argparse
import csv
import hashlib
import json
import math
import random
import sys
from datetime import date, timedelta
from decimal import Decimal
from pathlib import Path

import cv2
import numpy as np
from PIL import Image, ImageDraw, ImageFont

GENERATOR_VERSION = "1.0.0"
FONT_DIR = Path(__file__).resolve().parent.parent / "fonts"
W, H = 1200, 550
MARGIN = 40
TIERS = ["clean", "moderate", "severe"]
FIELDS = ["chequeNumber", "accountNumber", "routingNumber", "bankName", "payeeName", "amountNumeric", "amountWords", "chequeDate"]

BANKS = ["Northbridge Federal Bank", "Cedar Valley Savings", "Harborview Trust Company", "Summit Ridge Bank",
         "Lakeshore National Bank", "Pinecrest Credit Union", "Bluewater Community Bank", "Ironwood Savings and Loan"]
FIRST = ["Jordan", "Casey", "Morgan", "Taylor", "Riley", "Avery", "Quinn", "Dana", "Jamie", "Parker", "Alex", "Sam",
         "Priya", "Mateo", "Hannah", "Omar", "Elena", "Marcus", "Sofia", "Daniel", "Grace", "Victor", "Naomi", "Lucas"]
LAST = ["Rivera", "Nguyen", "Lee", "Patel", "Hughes", "Okafor", "Bennett", "Kowalski", "Santos", "Whitaker", "Chen",
        "Murphy", "Ferrari", "Haddad", "Larsen", "Mendoza", "Brooks", "Ivanov", "Sullivan", "Tanaka"]
BUSINESS = ["Riverside Dental Group", "Apex Plumbing LLC", "Maple Street Bakery", "Summit Auto Repair", "Greenfield Landscaping",
            "Bright Path Tutoring", "Oakwood Property Management", "Harbor City Electric"]
MONTHS = ["January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December"]

HAND_FONTS = ["Caveat", "Kalam", "IndieFlower", "DancingScript", "ReenieBeanie", "ShadowsIntoLight"]
HARD_HAND_FONTS = ["ReenieBeanie", "ShadowsIntoLight", "DancingScript"]
PRINT_FONT = "SourceSans3"
HEAD_FONT = "Oswald"
SERIF_FONT = "Lora"
MONO_FONT = "RobotoMono"

_font_cache: dict[tuple[str, int], ImageFont.FreeTypeFont] = {}


def font(name: str, size: int) -> ImageFont.FreeTypeFont:
    key = (name, size)
    if key not in _font_cache:
        _font_cache[key] = ImageFont.truetype(str(FONT_DIR / f"{name}.ttf"), size)
    return _font_cache[key]


# ---------------------------------------------------------------- generated values
ONES = ["", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven", "twelve", "thirteen",
        "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen"]
TENS = ["", "", "twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty", "ninety"]


def _below_1000(n: int) -> str:
    parts = []
    if n >= 100:
        parts.append(ONES[n // 100] + " hundred")
        n %= 100
    if n >= 20:
        parts.append(TENS[n // 10] + ("-" + ONES[n % 10] if n % 10 else ""))
    elif n > 0:
        parts.append(ONES[n])
    return " ".join(parts)


def amount_to_words(amount: Decimal) -> str:
    dollars, cents = int(amount), int((amount * 100) % 100)
    parts = []
    if dollars >= 1000:
        parts.append(_below_1000(dollars // 1000) + " thousand")
        dollars %= 1000
    if dollars > 0 or not parts:
        parts.append(_below_1000(dollars) if dollars else "zero")
    text = " ".join(parts)
    return f"{text[0].upper()}{text[1:]} and {cents:02d}/100"


def aba_checksum_digit(first8: str) -> str:
    weights = [3, 7, 1, 3, 7, 1, 3, 7]
    s = sum(int(d) * w for d, w in zip(first8, weights))
    return str((10 - s % 10) % 10)


def make_values(rng: random.Random) -> dict:
    first8 = "99" + "".join(str(rng.randint(0, 9)) for _ in range(6))  # "99" prefix is unassigned -> never a real bank
    routing = first8 + aba_checksum_digit(first8)
    account = "".join(str(rng.randint(0, 9)) for _ in range(rng.choice([10, 11, 12])))
    cheque_no = f"{rng.randint(1, 99999):0{rng.choice([4, 5, 6])}d}"
    amount = Decimal(round(math.exp(rng.uniform(math.log(10), math.log(25000))), 2)).quantize(Decimal("0.01"))
    d = date(2026, 1, 1) + timedelta(days=rng.randint(0, 364))
    payee = rng.choice(BUSINESS) if rng.random() < 0.3 else f"{rng.choice(FIRST)} {rng.choice(LAST)}"
    return {
        "chequeNumber": cheque_no,
        "accountNumber": account,
        "routingNumber": routing,
        "bankName": rng.choice(BANKS),
        "payeeName": payee,
        "amountNumeric": f"{amount:.2f}",
        "amountWords": amount_to_words(amount),
        "chequeDate": d.isoformat(),
        "_drawer": f"{rng.choice(FIRST)} {rng.choice(LAST)}",
        "_street": f"{rng.randint(10, 9999)} {rng.choice(['Oak', 'Pine', 'Maple', 'Cedar', 'Elm'])} Street",
    }


def format_date(iso: str, style: str) -> str:
    y, m, d = (int(x) for x in iso.split("-"))
    return f"{m:02d}/{d:02d}/{y}" if style == "us" else f"{MONTHS[m - 1]} {d}, {y}"


# ---------------------------------------------------------------- drawing
class Canvas:
    def __init__(self, rng: random.Random, bg):
        self.rng = rng
        self.img = Image.new("RGB", (W, H), bg)
        self.draw = ImageDraw.Draw(self.img)
        self.boxes: dict[str, tuple[int, int, int, int]] = {}

    def text(self, xy, s, fname, size, fill=(25, 25, 30), tilt=0.0, max_w=None, anchor="l", field=None):
        """Draw text (optionally tilted). Shrinks to max_w. Records the field bbox. Returns bbox."""
        f = font(fname, size)
        while max_w and f.getlength(s) > max_w and size > 12:
            size -= 2
            f = font(fname, size)
        bb = f.getbbox(s)
        tw, th = int(f.getlength(s)) + 8, bb[3] + 10
        layer = Image.new("RGBA", (tw, th), (0, 0, 0, 0))
        ImageDraw.Draw(layer).text((4, 2), s, font=f, fill=fill + (255,))
        if tilt:
            layer = layer.rotate(tilt, resample=Image.BICUBIC, expand=True)
        x, y = xy
        if anchor == "c":
            x -= layer.width // 2
        self.img.paste(layer, (int(x), int(y)), layer)
        # tight bbox of the actual ink inside the layer
        alpha = np.array(layer.split()[-1])
        ys, xs = np.where(alpha > 20)
        if len(xs) == 0:
            box = (int(x), int(y), int(x) + 4, int(y) + 4)
        else:
            box = (int(x) + int(xs.min()), int(y) + int(ys.min()), int(x) + int(xs.max()) + 1, int(y) + int(ys.max()) + 1)
        if field:
            self.boxes[field] = box
        return box

    def line(self, p0, p1, fill=(90, 90, 100), w=2):
        self.draw.line([p0, p1], fill=fill, width=w)

    def scribble(self, box, strength):
        """Ink scribble/blot over part of a field: makes it difficult (but not impossible) to read."""
        x0, y0, x1, y1 = box
        r = self.rng
        n = int(2 + 4 * strength)
        layer = Image.new("RGBA", self.img.size, (0, 0, 0, 0))
        d = ImageDraw.Draw(layer)
        sx = r.uniform(x0, x0 + (x1 - x0) * 0.6)
        for _ in range(n):
            pts = [(sx + r.uniform(0, (x1 - x0) * 0.45), r.uniform(y0, y1)) for _ in range(5)]
            d.line(pts, fill=(20, 20, 40, int(160 + 70 * strength)), width=r.randint(3, 6))
        self.img.paste(layer, (0, 0), layer)

    def squiggle(self, x0, x1, y):
        r = self.rng
        pts, x = [], x0
        while x < x1:
            pts.append((x, y + r.uniform(-22, 22)))
            x += r.uniform(10, 28)
        self.draw.line(pts, fill=(30, 30, 90), width=3, joint="curve")


def security_pattern(c: Canvas, tint):
    """Faint wavy lines like the background of real cheques - extra visual clutter for OCR."""
    for k in range(0, H, 9):
        pts = [(x, k + 4 * math.sin(x / 38 + k / 17)) for x in range(0, W, 12)]
        c.draw.line(pts, fill=tint, width=1)


def render(values: dict, layout: str, tier: str, rng: random.Random, missing: set[str], hard: set[str]) -> tuple[Image.Image, dict, dict]:
    paper = (rng.randint(246, 255), rng.randint(246, 255), rng.randint(238, 250))
    c = Canvas(rng, paper)
    security_pattern(c, (paper[0] - 14, paper[1] - 12, paper[2] - 6))
    hand_pool = HARD_HAND_FONTS if tier != "clean" and rng.random() < 0.5 else HAND_FONTS
    hand = rng.choice(hand_pool)
    ink = rng.choice([(20, 20, 60), (15, 15, 15), (30, 40, 110), (10, 10, 30)])
    status: dict[str, str] = {f: "present" for f in FIELDS}

    def val(field, xy, fname, size, max_w, tilt_rng=1.4, fill=None, anchor="l"):
        if field in missing:
            status[field] = "missing"
            return None
        if field in hard:
            status[field] = "hard"
        s = format_date(values["chequeDate"], date_style) if field == "chequeDate" else values[field]
        fill = fill or ink
        box = c.text(xy, s, fname, size, fill=fill, tilt=rng.uniform(-tilt_rng, tilt_rng) if fname in HAND_FONTS else 0, max_w=max_w, field=field, anchor=anchor)
        if field in hard:
            c.scribble(box, 0.5 if tier == "moderate" else 1.0)
        return box

    c.text((int(W / 2), 12), "SYNTHETIC SPECIMEN - NOT A REAL CHEQUE", PRINT_FONT, 14, fill=(150, 150, 160), anchor="c")
    micr_font, micr_size = MONO_FONT, 34
    micr = f":{values['routingNumber']}:  {values['accountNumber']}|  {values['chequeNumber']}"
    date_style = "us"

    if layout == "A":
        c.text((40, 28), values["_drawer"], PRINT_FONT, 24)
        c.text((40, 58), values["_street"], PRINT_FONT, 20, fill=(70, 70, 80))
        c.text((40, 84), "Springfield, ST 00000", PRINT_FONT, 20, fill=(70, 70, 80))
        c.text((1010, 30), "No.", HEAD_FONT, 28)
        c.text((1066, 30), values["chequeNumber"], HEAD_FONT, 28, field="chequeNumber", max_w=110)
        c.text((780, 112), "DATE", PRINT_FONT, 16, fill=(80, 80, 90))
        c.line((840, 140), (1160, 140))
        val("chequeDate", (860, 96), hand, 34, 290)
        c.text((40, 178), "PAY TO THE ORDER OF", PRINT_FONT, 17, fill=(80, 80, 90))
        c.line((235, 214), (900, 214))
        val("payeeName", (250, 160), hand, 42, 630)
        c.draw.rectangle((930, 168, 1160, 226), outline=(90, 90, 100), width=2)
        c.text((940, 176), "$", PRINT_FONT, 32)
        val("amountNumeric", (978, 172), hand, 36, 170)
        c.line((40, 292), (1010, 292))
        val("amountWords", (50, 244), hand, 34, 950)
        c.text((1030, 268), "DOLLARS", PRINT_FONT, 18, fill=(80, 80, 90))
        c.text((40, 338), "MEMO", PRINT_FONT, 16, fill=(80, 80, 90))
        c.line((105, 358), (500, 358))
        c.squiggle(780, 1140, 340)
        c.line((760, 366), (1160, 366))
        c.text((40, 405), values["bankName"], HEAD_FONT, 30, field="bankName", max_w=520)
    elif layout == "B":
        date_style = "long"
        c.text((int(W / 2), 22), values["bankName"], SERIF_FONT, 40, field="bankName", anchor="c", max_w=640)
        c.text((40, 30), "No.", HEAD_FONT, 26)
        c.text((92, 30), values["chequeNumber"], HEAD_FONT, 26, field="chequeNumber", max_w=130)
        c.text((40, 82), values["_drawer"], PRINT_FONT, 22)
        c.text((40, 108), values["_street"], PRINT_FONT, 18, fill=(70, 70, 80))
        c.text((820, 118), "Date", PRINT_FONT, 18, fill=(80, 80, 90))
        c.line((880, 150), (1160, 150))
        val("chequeDate", (890, 108), PRINT_FONT, 30, 265, fill=(20, 20, 30)) if rng.random() < 0.5 else val("chequeDate", (890, 104), hand, 34, 265)
        c.text((40, 190), "Pay", PRINT_FONT, 20, fill=(80, 80, 90))
        c.text((40, 214), "to the order of", PRINT_FONT, 14, fill=(80, 80, 90))
        c.line((140, 236), (1000, 236))
        val("payeeName", (160, 186), hand, 42, 820)
        c.draw.rectangle((60, 278, 340, 340), outline=(90, 90, 100), width=2)
        c.text((70, 286), "$", PRINT_FONT, 32)
        val("amountNumeric", (112, 286), MONO_FONT if rng.random() < 0.5 else hand, 34, 210, fill=(20, 20, 30))
        c.line((370, 332), (1050, 332))
        val("amountWords", (380, 284), hand, 32, 660)
        c.text((1070, 310), "Dollars", PRINT_FONT, 20, fill=(80, 80, 90))
        c.text((40, 378), "Memo", PRINT_FONT, 16, fill=(80, 80, 90))
        c.line((100, 398), (460, 398))
        c.squiggle(760, 1120, 390)
        c.line((740, 414), (1160, 414))
    else:  # layout C: typed form, mixed fonts, tinted header band
        c.draw.rectangle((0, 0, W, 84), fill=(205, 218, 238))
        c.text((40, 26), values["bankName"], HEAD_FONT, 34, field="bankName", max_w=620)
        c.text((780, 30), "CHEQUE NO.", PRINT_FONT, 20, fill=(60, 60, 80))
        c.text((920, 24), values["chequeNumber"], HEAD_FONT, 32, field="chequeNumber", max_w=200)
        c.text((40, 100), f"{values['_drawer']}  -  {values['_street']}", PRINT_FONT, 20, fill=(70, 70, 80))
        c.text((40, 150), "Date:", PRINT_FONT, 24, fill=(60, 60, 80))
        val("chequeDate", (170, 146), PRINT_FONT, 30, 360, fill=(20, 20, 30))
        c.text((40, 210), "Pay:", PRINT_FONT, 24, fill=(60, 60, 80))
        val("payeeName", (170, 206), PRINT_FONT, 32, 700, fill=(20, 20, 30))
        c.text((40, 270), "Amount:", PRINT_FONT, 24, fill=(60, 60, 80))
        c.text((170, 268), "$", PRINT_FONT, 30)
        val("amountNumeric", (200, 266), MONO_FONT, 32, 250, fill=(20, 20, 30))
        c.text((40, 330), "Words:", PRINT_FONT, 24, fill=(60, 60, 80))
        val("amountWords", (170, 326), PRINT_FONT, 28, 960, fill=(20, 20, 30))
        c.squiggle(800, 1140, 410)
        c.line((780, 436), (1160, 436))
        c.text((40, 400), "Authorized signature:", PRINT_FONT, 16, fill=(80, 80, 90))

    # MICR line: three separately-boxed tokens so each field has its own ground-truth region.
    f = font(micr_font, micr_size)
    x = 80
    for field, token, trail in (("routingNumber", values["routingNumber"], ":  "), ("accountNumber", values["accountNumber"], "|  ")):
        c.text((x - f.getlength(":"), 480), ":", micr_font, micr_size)
        box = c.text((x, 480), token, micr_font, micr_size, field=field)
        x = box[2] + f.getlength(trail)
        c.text((box[2], 480), trail.strip(), micr_font, micr_size)
    c.text((x, 480), values["chequeNumber"], micr_font, micr_size)

    # Fields that are missing must have no ground-truth box
    for fld in missing:
        c.boxes.pop(fld, None)
    return c.img, c.boxes, status


# ---------------------------------------------------------------- degradations
TIER_PARAMS = {
    "clean": dict(rot=0.3, persp=0.0, blur=(0.0, 0.0), noise=(0, 0), contrast=(1.0, 1.0), jpeg=None, scale=1.0, shade=0.0, hard=0.0, missing=0.0, margin=False),
    "moderate": dict(rot=2.0, persp=0.012, blur=(0.6, 1.2), noise=(4, 8), contrast=(0.8, 0.92), jpeg=(70, 85), scale=0.9, shade=0.12, hard=0.15, missing=0.08, margin=True),
    "severe": dict(rot=6.0, persp=0.04, blur=(1.4, 2.4), noise=(10, 18), contrast=(0.5, 0.7), jpeg=(35, 55), scale=0.7, shade=0.3, hard=0.4, missing=0.3, margin=True),
}


def degrade(img: Image.Image, boxes: dict, tier: str, rng: random.Random, nprng: np.random.Generator):
    p = TIER_PARAMS[tier]
    arr = np.array(img)
    if p["margin"]:
        bed = int(rng.uniform(205, 235))
        canvas = np.full((H + 2 * MARGIN, W + 2 * MARGIN, 3), bed, np.uint8)
        canvas[MARGIN:MARGIN + H, MARGIN:MARGIN + W] = arr
        arr = canvas
        offs = MARGIN
    else:
        offs, bed = 0, 255
    h, w = arr.shape[:2]
    # rotation + perspective as one homography so ground-truth polygons transform exactly
    ang = rng.uniform(-p["rot"], p["rot"])
    R = np.vstack([cv2.getRotationMatrix2D((w / 2, h / 2), ang, 1.0), [0, 0, 1]])
    src = np.float32([[0, 0], [w, 0], [w, h], [0, h]])
    j = p["persp"]
    dst = src + np.float32([[rng.uniform(-j, j) * w, rng.uniform(-j, j) * h] for _ in range(4)])
    P = cv2.getPerspectiveTransform(src, dst) if j else np.eye(3)
    M = P @ R
    arr = cv2.warpPerspective(arr, M, (w, h), flags=cv2.INTER_LINEAR, borderMode=cv2.BORDER_CONSTANT, borderValue=(bed, bed, bed))
    s = p["scale"]
    if s != 1.0:
        arr = cv2.resize(arr, (int(w * s), int(h * s)), interpolation=cv2.INTER_AREA)
    polys = {}
    for fld, (x0, y0, x1, y1) in boxes.items():
        pts = np.float32([[[x0 + offs, y0 + offs], [x1 + offs, y0 + offs], [x1 + offs, y1 + offs], [x0 + offs, y1 + offs]]])
        t = cv2.perspectiveTransform(pts, M)[0] * s
        polys[fld] = [[round(float(a), 1), round(float(b), 1)] for a, b in t]
    arr = arr.astype(np.float32)
    if p["shade"]:  # uneven illumination
        gx = np.linspace(1 - p["shade"] * rng.random(), 1, arr.shape[1])[None, :, None]
        gy = np.linspace(1, 1 - p["shade"] * rng.random(), arr.shape[0])[:, None, None]
        arr = arr * gx * gy
    lo, hi = p["contrast"]
    if hi < 1.0:
        k = rng.uniform(lo, hi)
        arr = (arr - 128) * k + 128 + rng.uniform(-15, 15)
    arr = np.clip(arr, 0, 255).astype(np.uint8)
    if p["blur"][1] > 0:
        sg = rng.uniform(*p["blur"])
        arr = cv2.GaussianBlur(arr, (0, 0), sg)
    if p["noise"][1] > 0:
        sd = rng.uniform(*p["noise"])
        arr = np.clip(arr.astype(np.float32) + nprng.normal(0, sd, arr.shape), 0, 255).astype(np.uint8)
    q = rng.randint(*p["jpeg"]) if p["jpeg"] else None
    meta = dict(rotation_deg=round(ang, 2), perspective_jitter=j, scale=s, jpeg_quality=q, margin=p["margin"])
    return Image.fromarray(arr), polys, meta


# ---------------------------------------------------------------- main
def make_one(idx: int, seed: int, per_tier: int, out: Path) -> dict:
    tier = TIERS[idx // per_tier]
    layout = "ABC"[idx % 3]
    rng = random.Random(f"{seed}-{idx}")
    nprng = np.random.default_rng([seed, idx])
    values = make_values(rng)
    p = TIER_PARAMS[tier]
    droppable = ["payeeName", "chequeDate", "amountWords", "amountNumeric"]
    missing = {rng.choice(droppable)} if rng.random() < p["missing"] else set()
    hard = {f for f in droppable if f not in missing and rng.random() < p["hard"] / 2}
    img, boxes, status = render(values, layout, tier, rng, missing, hard)
    final, polys, meta = degrade(img, boxes, tier, rng, nprng)
    cid = f"SYN-{idx + 1:06d}"
    ext = "png" if meta["jpeg_quality"] is None else "jpg"
    path = out / "images" / f"{cid}.{ext}"
    if ext == "png":
        from PIL import PngImagePlugin
        info = PngImagePlugin.PngInfo()
        info.add_text("Comment", "SYNTHETIC cheque specimen generated for OCR evaluation - not a real document")
        final.save(path, pnginfo=info)
    else:
        final.save(path, quality=meta["jpeg_quality"], comment=b"SYNTHETIC cheque specimen - not a real document")
    truth = {f: (None if status[f] == "missing" else values[f]) for f in FIELDS}
    label = dict(id=cid, synthetic=True, notice="SYNTHETIC DATA - not a real cheque or customer", image=f"images/{cid}.{ext}",
                 tier=tier, layout=layout, seed=seed, index=idx, size=[final.width, final.height], degradation=meta,
                 fields=truth, field_status=status, field_polygons=polys)
    (out / "labels" / f"{cid}.json").write_text(json.dumps(label, indent=1), encoding="utf-8")
    return label


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--out", default="data")
    ap.add_argument("--seed", type=int, default=20261127)
    ap.add_argument("--per-tier", type=int, default=100)
    ap.add_argument("--stride", type=int, default=1, help="generate every Nth cheque only (reproducibility spot-checks)")
    a = ap.parse_args()
    out = Path(a.out)
    (out / "images").mkdir(parents=True, exist_ok=True)
    (out / "labels").mkdir(parents=True, exist_ok=True)
    labels = [make_one(i, a.seed, a.per_tier, out) for i in range(0, a.per_tier * len(TIERS), a.stride)]
    with open(out / "labels.csv", "w", newline="", encoding="utf-8") as fh:
        wr = csv.writer(fh)
        wr.writerow(["id", "synthetic", "tier", "layout", "image"] + FIELDS + [f"{f}_status" for f in FIELDS])
        for l in labels:
            wr.writerow([l["id"], True, l["tier"], l["layout"], l["image"]] + [l["fields"][f] or "" for f in FIELDS] + [l["field_status"][f] for f in FIELDS])
    fonts = {p.name: hashlib.sha256(p.read_bytes()).hexdigest() for p in sorted(FONT_DIR.glob("*.ttf"))}
    manifest = dict(synthetic=True, notice="ALL DATA IN THIS DIRECTORY IS SYNTHETIC. No real customer or cheque data.",
                    generator_version=GENERATOR_VERSION, seed=a.seed, per_tier=a.per_tier, total=len(labels),
                    tiers={t: sum(1 for l in labels if l["tier"] == t) for t in TIERS},
                    layouts={k: sum(1 for l in labels if l["layout"] == k) for k in "ABC"},
                    missing_fields=sum(1 for l in labels for s in l["field_status"].values() if s == "missing"),
                    hard_fields=sum(1 for l in labels for s in l["field_status"].values() if s == "hard"),
                    fonts_sha256=fonts, python=sys.version.split()[0], numpy=np.__version__, opencv=cv2.__version__)
    (out / "manifest.json").write_text(json.dumps(manifest, indent=1), encoding="utf-8")
    (out / "README_SYNTHETIC.txt").write_text(manifest["notice"] + "\nGenerated by ocr-eval/src/generate_dataset.py with a fixed seed.\n", encoding="utf-8")
    print(json.dumps({k: manifest[k] for k in ("total", "tiers", "layouts", "missing_fields", "hard_fields")}))


if __name__ == "__main__":
    main()
