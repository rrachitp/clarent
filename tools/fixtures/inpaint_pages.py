#!/usr/bin/env python3
"""Generate the M09 text removal fixture set (core/fixtures/src/main/resources/inpaint/).

Own work (MIT, like the repo). Every page is drawn twice with the same artwork: once with lettering (`<name>.png`) and
once without (`<name>-clean.png`), so a test can compare what text removal painted with what really was there. The
backgrounds are the cases that matter: white, grey, black, tinted, shaded and screentone bubbles, and text straight on
artwork (hatching, screentone, speed lines, a painted sky and hills), with and without a white edge around the letters.

Text is Noto Sans/Serif CJK (SIL OFL 1.1; the licence covers the fonts, not pictures made with them).

Usage:  python3 tools/fixtures/inpaint_pages.py <out dir> [seed shift]
        A seed shift gives new pages of the same kind: the held-out check in ADR 0013 uses 1000 and 2000.
Needs:  pillow, numpy. Deterministic for a given seed and font files.
"""

import json
import random
import sys
from pathlib import Path

import numpy as np
from PIL import Image, ImageDraw, ImageFilter

sys.path.insert(0, str(Path(__file__).parent))
from detect_pages import SANS, SANS_BLACK, SERIF_BOLD  # noqa: E402
from ocr_pages import CAPTION, POOL, RUBY, SFX, Lettering, block, extent, inside_free, wrap  # noqa: E402


def noise(rng, w, h, cell):
    """Smooth value noise, 0..1."""
    a = np.asarray([[rng.random() for _ in range(w // cell + 3)] for _ in range(h // cell + 3)], np.float32)
    im = Image.fromarray((a * 255).astype(np.uint8)).resize((w, h), Image.BICUBIC)
    return np.asarray(im, np.float32) / 255


def shade(w, h, top, bottom):
    t = np.linspace(0, 1, h, dtype=np.float32)[:, None, None]
    return np.broadcast_to(np.asarray(top, np.float32) * (1 - t) + np.asarray(bottom, np.float32) * t, (h, w, 3)).copy()


def tone(a, x0, y0, x1, y1, step, r, value):
    """Screentone: a 45 degree dot grid."""
    yy, xx = np.mgrid[y0:y1, x0:x1]
    u, v = (xx + yy) % step - step / 2, (xx - yy) % step - step / 2
    dots = np.clip(r + 0.5 - np.sqrt((u * u + v * v) / 2), 0, 1)[..., None]
    a[y0:y1, x0:x1] = a[y0:y1, x0:x1] * (1 - dots) + value * dots


def art(rng, kind, w, h):
    """One panel's artwork as an h x w x 3 float array."""
    if kind == "sky":
        a = shade(w, h, (96, 150, 214), (214, 232, 246))
        cloud = np.clip((noise(rng, w, h, 90) * 0.7 + noise(rng, w, h, 34) * 0.3 - 0.52) * 6, 0, 1)[..., None]
        a = a * (1 - cloud) + 250 * cloud
        x = np.arange(w)
        for base, colour in ((0.68, (112, 158, 120)), (0.82, (70, 116, 84))):
            ridge = h * base + 26 * np.sin(x / rng.uniform(60, 110) + rng.random() * 6) + 10 * np.sin(x / 23)
            below = np.mgrid[0:h, 0:w][0] >= ridge
            a[below] = colour
        return a
    if kind == "dusk":
        a = shade(w, h, (44, 38, 82), (226, 138, 104))
        a += (noise(rng, w, h, 60)[..., None] - 0.5) * 34
        return a
    a = np.full((h, w, 3), 255, np.float32)
    if kind == "tone":
        cut = int(h * rng.uniform(0.3, 0.45))
        tone(a, 0, cut, w, h, rng.choice([8, 10]), rng.uniform(1.6, 2.2), 40)
    elif kind == "shadetone":
        for i in range(6):
            tone(a, 0, i * h // 6, w, (i + 1) * h // 6, 10, 0.9 + 0.45 * i, 30)
    im = Image.fromarray(a.astype(np.uint8))
    d = ImageDraw.Draw(im)
    if kind == "hatch":
        for x in range(-h, w, 13):
            d.line([(x, h), (x + h, 0)], fill=(60, 60, 60), width=2)
        for x in range(w // 2, w + h, 13):
            d.line([(x - h, 0), (x, h)], fill=(60, 60, 60), width=1)
    elif kind == "speed":
        cx, cy = w * rng.uniform(0.35, 0.65), h * rng.uniform(0.35, 0.65)
        for _ in range(110):
            t = rng.uniform(0, 2 * np.pi)
            r = rng.uniform(0.28, 0.5) * min(w, h)
            d.line([(cx + r * np.cos(t), cy + r * np.sin(t)), (cx + 2000 * np.cos(t), cy + 2000 * np.sin(t))], fill=(0, 0, 0), width=rng.randint(1, 4))
    for _ in range({"tone": 5, "shadetone": 4, "hatch": 3, "speed": 0, "line": 12}.get(kind, 0)):
        x, y, r = rng.randint(0, w), rng.randint(0, h), rng.randint(30, 130)
        if rng.random() < 0.5:
            d.ellipse([x - r, y - r, x + r, y + r], outline=(0, 0, 0), width=rng.randint(2, 4))
        else:
            d.line([(x, y), (rng.randint(0, w), rng.randint(0, h))], fill=(0, 0, 0), width=rng.randint(2, 5))
    return np.asarray(im, np.float32)


FILLS = {
    "white": ((255, 255, 255), 0), "grey": ((214, 214, 214), 0), "black": ((12, 12, 12), 255), "tint": ((253, 243, 205), 20),
    "shade": ((255, 255, 255), 0), "tone": ((255, 255, 255), 0),
}


def bubble(im, rng, box, fill):
    x0, y0, x1, y1 = box
    shape = Image.new("L", im.size, 0)
    sd = ImageDraw.Draw(shape)
    if rng.random() < 0.65:
        sd.ellipse(box, fill=255)
    else:
        sd.rounded_rectangle(box, radius=30, fill=255)
    paint = np.full((im.height, im.width, 3), FILLS[fill][0], np.float32)
    if fill == "shade":
        paint[y0:y1, x0:x1] = shade(x1 - x0, y1 - y0, (255, 255, 255), (176, 200, 232))
    elif fill == "tone":
        tone(paint, x0, y0, x1, y1, 8, 1.5, 120)
    im.paste(Image.fromarray(paint.astype(np.uint8)), (0, 0), shape)
    edge = Image.fromarray(np.asarray(shape) - np.asarray(shape.filter(ImageFilter.MinFilter(7))))
    im.paste((255, 255, 255) if fill == "black" else (0, 0, 0), (0, 0), edge)


def make(name, spec, rng):
    w, h = spec["size"]
    clean = Image.new("RGB", (w, h), (255, 255, 255))
    objects, letters = [], []
    sentences = POOL[spec["lang"]][:]
    rng.shuffle(sentences)
    m, g = 36, 20
    rows = spec["rows"]
    ph = (h - 2 * m - g * (len(rows) - 1)) // len(rows)
    for ri, row in enumerate(rows):
        pw = (w - 2 * m - g * (len(row) - 1)) // len(row)
        for ci, (kind, contents) in enumerate(row):
            px, py = m + ci * (pw + g), m + ri * (ph + g)
            clean.paste(Image.fromarray(np.clip(art(rng, kind, pw, ph), 0, 255).astype(np.uint8)), (px, py))
            ImageDraw.Draw(clean).rectangle([px, py, px + pw, py + ph], outline=(0, 0, 0), width=4)
            placed = []
            for what in contents:
                free = what in ("sfx", "sfx-plain", "caption")
                for _ in range(400):
                    if what == "caption":
                        text, s, path = rng.choice(CAPTION[spec["lang"]]), 34, SERIF_BOLD
                    elif free:
                        text, s, path = rng.choice(SFX[spec["lang"]]), rng.randint(70, 96), SANS_BLACK
                    else:
                        text, s, path = sentences[-1], rng.randint(27, 36), rng.choice([SANS, SERIF_BOLD])
                    vertical = spec["vertical"] and not free
                    lines = [text] if free else wrap(text, rng.randint(4, 7))
                    ruby = spec["lang"] == "ja" and vertical and any(r in text for r in RUBY)
                    tw, th = extent(lines, s, vertical, ruby)
                    pad = (14, 10) if free else (int(tw * 0.28) + 18, int(th * 0.25) + 16)
                    bw, bh = tw + 2 * pad[0], th + 2 * pad[1]
                    if bw > pw - 24 or bh > ph - 24:
                        continue
                    bx, by = rng.randint(px + 12, px + pw - bw - 12), rng.randint(py + 12, py + ph - bh - 12)
                    box = [bx, by, bx + bw, by + bh]
                    if inside_free(box, placed, 10):
                        break
                else:
                    continue
                placed.append(box)
                if not free:
                    sentences.pop()
                    bubble(clean, rng, box, what)
                mask, line_boxes = block((w, h), bx + pad[0], by + pad[1], lines, Lettering(path, s, spec["lang"]), vertical, ruby)
                dark = free and kind == "dusk"
                ink = 255 if dark else FILLS[what][1] if not free else 0
                letters.append((mask, ink, (0 if dark else 255) if what in ("sfx", "caption") else None, 9 if what == "sfx" else 5))
                objects.append({
                    "kind": "free" if free else "dialogue", "fill": kind if free else what, "edge": what in ("sfx", "caption"), "bubble": None if free else box,
                    "box": list(mask.point(lambda v: 255 if v >= 128 else 0).getbbox()), "lineBoxes": line_boxes, "text": "".join(lines), "vertical": vertical,
                })
    page = clean.copy()
    for mask, ink, edge, width in letters:
        if edge is not None:
            page.paste((edge,) * 3, (0, 0), mask.filter(ImageFilter.MaxFilter(width)))
        page.paste((ink,) * 3, (0, 0), mask)
    if spec.get("scan"):  # a poor scan: the same blur and grain on both, so the clean page is still the truth
        grain = np.random.default_rng(rng.randint(0, 1 << 30)).normal(0, 4, (h, w, 1))
        page, clean = (Image.fromarray(np.clip(np.asarray(p.filter(ImageFilter.GaussianBlur(0.8)), np.float32) * 0.87 + 18 + grain, 0, 255).astype(np.uint8)) for p in (page, clean))
    grey = spec["grey"]
    return (page.convert("L"), clean.convert("L"), objects) if grey else (page, clean, objects)


SPECS = {
    "ja-tone": {"lang": "ja", "vertical": True, "grey": True, "size": (1080, 1528), "rows": [
        [("tone", ["white", "sfx"]), ("line", ["white", "grey"])], [("speed", ["black", "white", "sfx-plain"])], [("hatch", ["white", "sfx"]), ("shadetone", ["tone", "caption"])]]},
    "ja-scan": {"lang": "ja", "vertical": True, "grey": True, "scan": True, "size": (1080, 1528), "rows": [
        [("line", ["white", "white", "caption"])], [("shadetone", ["white", "sfx"]), ("tone", ["grey"])], [("line", ["black", "white", "sfx-plain"])]]},
    "zh-colour": {"lang": "zh-Hans", "vertical": False, "grey": False, "size": (1080, 1528), "rows": [
        [("sky", ["tint", "sfx", "caption"])], [("dusk", ["black", "sfx"]), ("sky", ["shade"])], [("dusk", ["white", "shade", "caption"])]]},
    "zh-strip": {"lang": "zh-Hant", "vertical": False, "grey": False, "size": (800, 4000), "rows": [
        [("sky", ["white", "sfx"])], [("line", ["tint", "shade"])], [("dusk", ["black", "sfx"])], [("tone", ["white", "sfx"])], [("sky", ["shade", "caption"])]]},
}


def main(out, shift=0):
    out = Path(out)
    out.mkdir(parents=True, exist_ok=True)
    index = []
    for i, (name, spec) in enumerate(SPECS.items()):
        page, clean, objects = make(name, spec, random.Random(9000 + shift + i))
        ext, how = ("jpg", {"quality": 88}) if spec.get("scan") else ("png", {"compress_level": 9})
        page.save(out / f"{name}.{ext}", **how)
        clean.save(out / f"{name}-clean.{ext}", **how)
        index.append({"file": f"{name}.{ext}", "clean": f"{name}-clean.{ext}", "width": page.width, "height": page.height, "lang": spec["lang"], "objects": objects})
    (out / "annotations.json").write_text(json.dumps({"schema": 1, "pages": index}, ensure_ascii=False) + "\n", encoding="utf-8")


if __name__ == "__main__":
    main(sys.argv[1], int(sys.argv[2]) if len(sys.argv) > 2 else 0)
