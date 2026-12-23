#!/usr/bin/env python3
"""Pages with dense line drawings under the text (leaves, hair, folds, bricks, rain on tone), with and without lettering.

Own work (MIT, like the repo). quality_pages.py has clouds and specks behind its texts, where a blur looks right; here it is seen at once.
The format is the same, so QualityPagesTest reads them (-Pmtl.qualityDir), and ADR 0017 has the numbers.

The repo holds two of the pages (core/fixtures/src/main/resources/drawing: `--repo`); the others are for measuring.

Usage:  python3 tools/fixtures/drawing_pages.py <out dir> [seed shift | --repo]
Needs:  pillow, numpy, cairocffi.
"""

import math
import random
import sys
from pathlib import Path

import cairocffi as cairo
import numpy as np

sys.path.insert(0, str(Path(__file__).parent))
import quality_pages as q  # noqa: E402


def canvas(w, h, grey=1.0):
    s = cairo.ImageSurface(cairo.FORMAT_RGB24, w, h)
    c = cairo.Context(s)
    c.set_source_rgb(grey, grey, grey)
    c.paint()
    c.set_line_cap(cairo.LINE_CAP_ROUND)
    return s, c


def pixels(s, w, h):
    s.flush()
    return np.frombuffer(s.get_data(), np.uint8).reshape(h, s.get_stride(), 1)[:, : w * 4].reshape(h, w, 4)[:, :, :3].astype(np.float32).copy()


def tone(c, w, h, pitch, r, v=0.35):
    c.set_source_rgb(v, v, v)
    for j in range(int(h / pitch) + 1):
        for i in range(int(w / pitch) + 1):
            c.arc(i * pitch + (j % 2) * pitch / 2, j * pitch, r, 0, 7)
            c.fill()


def stroke(c, rng, x, y, a, n, step, bend, wide, v=0.05):
    """A tapering pen stroke that wanders."""
    turn = rng.uniform(-bend, bend)
    c.set_source_rgb(v, v, v)
    for k in range(n):
        nx, ny = x + step * math.cos(a), y + step * math.sin(a)
        c.set_line_width(max(0.7, wide * math.sin(math.pi * (k + 1) / (n + 1))))
        c.move_to(x, y)
        c.line_to(nx, ny)
        c.stroke()
        x, y, a = nx, ny, a + turn + rng.uniform(-bend, bend) / 3


def leaves(c, rng, w, h):
    tone(c, w, h, 7, 1.5, 0.5)
    for _ in range(w * h // 420):
        x, y, a, n = rng.uniform(0, w), rng.uniform(0, h), rng.uniform(0, 6.3), rng.uniform(9, 24)
        c.save()
        c.translate(x, y)
        c.rotate(a)
        c.move_to(0, 0)
        c.curve_to(n * 0.3, -n * 0.4, n * 0.8, -n * 0.3, n, 0)
        c.curve_to(n * 0.8, n * 0.3, n * 0.3, n * 0.4, 0, 0)
        v = rng.choice([1, 1, 0.85, 0.15])
        c.set_source_rgb(v, v, v)
        c.fill_preserve()
        c.set_source_rgb(0.05, 0.05, 0.05)
        c.set_line_width(1.3)
        c.stroke()
        c.restore()


def hair(c, rng, w, h):
    x0 = rng.uniform(0.2, 0.8) * w
    for _ in range(w * h // 900):
        x = rng.uniform(-40, w + 40)
        stroke(c, rng, x, rng.uniform(-60, h), 1.57 + (x - x0) / w * 0.9, rng.randint(12, 34), 7, 0.05, rng.uniform(1, 4))


def folds(c, rng, w, h):
    tone(c, w, h, 8, 1.7, 0.4)
    for _ in range(w * h // 11000):
        stroke(c, rng, rng.uniform(0, w), rng.uniform(0, h), rng.uniform(0.7, 2.4), rng.randint(10, 26), 10, 0.09, rng.uniform(2, 7))
    for _ in range(w * h // 9000):
        x, y, a = rng.uniform(0, w), rng.uniform(0, h), rng.uniform(0, 3.1)
        for k in range(rng.randint(6, 16)):
            stroke(c, rng, x + k * 5 * math.cos(a + 1.57), y + k * 5 * math.sin(a + 1.57), a, 5, rng.uniform(4, 7), 0.02, 1.5)


def bricks(c, rng, w, h):
    y, row = -10.0, 0
    while y < h:
        rh = 22 + 16 * y / h
        x = -rng.uniform(0, 60)
        while x < w:
            bw = rh * rng.uniform(1.7, 2.6)
            v = rng.choice([1, 0.96, 0.8, 0.68])
            c.rectangle(x, y + rng.uniform(-1, 1), bw - 3, rh - 3)
            c.set_source_rgb(v, v, v)
            c.fill_preserve()
            c.set_source_rgb(0.1, 0.1, 0.1)
            c.set_line_width(1.8)
            c.stroke()
            for _ in range(rng.randint(0, 5)):
                stroke(c, rng, x + rng.uniform(4, bw - 6), y + rng.uniform(4, rh - 6), rng.uniform(0, 6), 3, 3, 0.4, 1.4)
            x += bw
        y += rh
        row += 1


def storm(c, rng, w, h):
    """Dark, with light scratches: for white text."""
    for _ in range(w * h // 1500):
        v = rng.uniform(0.2, 0.75)
        stroke(c, rng, rng.uniform(-40, w), rng.uniform(-60, h), 1.2, rng.randint(6, 20), 9, 0.03, rng.uniform(1, 3), v)
    for _ in range(w * h // 9000):
        stroke(c, rng, rng.uniform(0, w), rng.uniform(0, h), rng.uniform(0, 6.3), rng.randint(6, 14), 9, 0.25, rng.uniform(4, 16), 0.02)


DRAW = {"leaves": (leaves, 1), "hair": (hair, 1), "folds": (folds, 1), "bricks": (bricks, 1), "storm": (storm, 0.1)}
known = q.ground


def ground(rng, kind, w, h):
    if kind not in DRAW:
        return known(rng, kind, w, h)
    draw, paper = DRAW[kind]
    s, c = canvas(w, h, paper)
    draw(c, rng, w, h)
    return pixels(s, w, h)


SPECS = {
    "ja-drawing-a": {"ext": "jpg", "lang": "ja", "vertical": True, "grey": True, "size": (1080, 1528), "rows": [
        [("leaves", ["free", "free-edge"])], [("hair", ["free"]), ("folds", ["free-edge"])], [("bricks", ["free-edge", "free"])]]},
    "ja-drawing-b": {"ext": "webp", "lang": "ja", "vertical": True, "grey": True, "size": (1080, 1528), "rows": [
        [("storm", ["free", "free-edge"])], [("folds", ["free", "free-edge"])], [("hair", ["free-edge"]), ("leaves", ["free"])]]},
    "zh-drawing": {"ext": "jpg", "lang": "zh-Hans", "vertical": False, "grey": True, "size": (1080, 1528), "rows": [
        [("folds", ["free", "free-edge"])], [("storm", ["free"]), ("hair", ["free-edge"])], [("bricks", ["free"]), ("leaves", ["free-edge"])]]},
    "ja-drawing-black": {"ext": "webp", "lang": "ja", "vertical": True, "grey": True, "size": (1080, 1528), "rows": [
        [("hair", ["burst", "haze"])], [("folds", ["splat", "haze"])], [("leaves", ["burst", "splat"])]]},
}

if __name__ == "__main__":
    q.ground, q.SPECS, q.DARK = ground, SPECS, (*q.DARK, "storm")
    shift = sys.argv[2] if len(sys.argv) > 2 else "0"
    if shift == "--repo":
        q.SPECS = {k: {**SPECS[k], "ext": "webp"} for k in ("ja-drawing-b", "zh-drawing")}
        shift = "0"
    q.main(sys.argv[1], 700 + int(shift))
