#!/usr/bin/env python3
"""Generate the quality fixture set (core/fixtures/src/main/resources/quality/), drawn for the quality pass before M12.

Own work (MIT, like the repo). Like inpaint_pages.py, every page is drawn twice, with and without lettering. These are the cases
the first real chapter had trouble with and no earlier fixture showed: black bubbles with a ragged, splattered or hazy edge, light
text straight on dark artwork, text without a bubble on speckled and shaded ground, and thin bubbles whose English has long words.

Text is Noto Sans/Serif CJK (SIL OFL 1.1; the licence covers the fonts, not pictures made with them).

Usage:  python3 tools/fixtures/quality_pages.py <out dir> [seed shift]
        A seed shift gives new pages of the same kind. The held-out check uses 1000 and 2000 (ADR 0016).
Needs:  pillow (with WebP), numpy. Deterministic for a given seed, font files and library versions.
"""

import json
import random
import sys
from pathlib import Path

import numpy as np
from PIL import Image, ImageDraw, ImageFilter

sys.path.insert(0, str(Path(__file__).parent))
from detect_pages import SANS, SERIF_BOLD  # noqa: E402
from inpaint_pages import art, noise, shade  # noqa: E402
from ocr_pages import POOL, Lettering, block, extent, inside_free, wrap  # noqa: E402

# Lines whose English has long words (FixtureEnglish), for thin bubbles.
THIN = {
    "ja": ["それに、無理だよ", "信じられない！", "危ないところだった", "不思議な話だね", "全部大丈夫だ", "もちろん一緒に行く", "誰にも分からない", "突然いなくなった"],
    "zh-Hans": ["而且，这不可能", "难以置信！", "刚才真危险", "真是奇怪的故事", "一切都没问题", "当然一起去", "谁也不明白", "突然就不见了"],
}


def polar(rng, w, h, spikes, depth, rough):
    """A blob that fills w x h: an ellipse whose edge jumps in and out. Returned as an L mask, drawn at twice the size."""
    n = 360
    edge = np.ones(n)
    for k in range(3, 9):
        edge -= rough * 0.25 * rng.random() * (1 + np.sin(np.arange(n) * 2 * np.pi * k / n + rng.random() * 6)) / 2
    for _ in range(spikes):
        at, wide = rng.randrange(n), rng.randint(2, 6)
        for d in range(-wide, wide + 1):
            edge[(at + d) % n] -= depth * rng.uniform(0.5, 1) * (1 - abs(d) / (wide + 1))
    im = Image.new("L", (w * 2, h * 2), 0)
    t = np.arange(n) * 2 * np.pi / n
    ImageDraw.Draw(im).polygon([(w + w * edge[i] * np.cos(t[i]), h + h * edge[i] * np.sin(t[i])) for i in range(n)], fill=255)
    return im.resize((w, h), Image.LANCZOS)


def drops(rng, size, box, count, reach):
    """Ink drops flung outwards from the edge of `box`."""
    im = Image.new("L", size, 0)
    d = ImageDraw.Draw(im)
    cx, cy, rx, ry = (box[0] + box[2]) / 2, (box[1] + box[3]) / 2, (box[2] - box[0]) / 2, (box[3] - box[1]) / 2
    for _ in range(count):
        t, far = rng.uniform(0, 2 * np.pi), rng.uniform(0.9, 1 + reach)
        r = rng.choice([1, 1, 2, 2, 3, 5]) * (1.6 - far / 2)
        x, y = cx + rx * far * np.cos(t), cy + ry * far * np.sin(t)
        d.ellipse([x - r, y - r, x + r, y + r], fill=255)
    return im


def ragged(im, rng, box, kind, core):
    """A black bubble: `splat` (torn edge and drops), `haze` (soft, grainy edge) or `burst` (many spikes). `core` is black for certain."""
    x0, y0, x1, y1 = box
    w, h = x1 - x0, y1 - y0
    full = Image.new("L", im.size, 0)
    if kind == "haze":
        full.paste(polar(rng, w, h, 0, 0, 0.3), (x0, y0))
        soft = np.asarray(full.filter(ImageFilter.GaussianBlur(9)), np.float32) / 255
        grain = np.random.default_rng(rng.randint(0, 1 << 30)).random(soft.shape)
        # Dense inside, breaking up into grain outwards.
        full = Image.fromarray((np.clip((soft * 1.9 - 0.25 - grain * 0.55) * 1.6, 0, 1) * 255).astype(np.uint8))
        # Dry brush: light streaks and dust reach into the bubble, up to the letters.
        dust = Image.new("L", im.size, 0)
        d = ImageDraw.Draw(dust)
        for _ in range(w * h // 260):
            t, far = rng.uniform(0, 2 * np.pi), 1 - abs(rng.gauss(0, 0.17))
            x, y, r = x0 + w / 2 * (1 + far * np.cos(t)), y0 + h / 2 * (1 + far * np.sin(t)), rng.choice([0.7, 1, 1, 1.6, 2.4])
            if not (core[0] + 6 < x < core[2] - 6 and core[1] + 6 < y < core[3] - 6):
                d.ellipse([x - r, y - r, x + r, y + r], fill=rng.randint(90, 230))
        full = Image.fromarray((np.asarray(full, np.float32) * (1 - np.asarray(dust, np.float32) / 255)).astype(np.uint8)).filter(ImageFilter.GaussianBlur(0.6))
    else:
        spikes, depth = (26, 0.16) if kind == "splat" else (70, 0.2)
        full.paste(polar(rng, w, h, spikes, depth, 0.25), (x0, y0))
        ImageDraw.Draw(full).rounded_rectangle(core, radius=14, fill=255)
        full = Image.fromarray(np.maximum(np.asarray(full), np.asarray(drops(rng, im.size, box, 90 if kind == "splat" else 25, 0.3))))
    im.paste((10, 10, 10), (0, 0), full)


def ground(rng, kind, w, h):
    """Artwork under text without a bubble, h x w x 3."""
    if kind in ("specks", "ash"):
        a = np.full((h, w, 3), 246 if kind == "specks" else 34, np.float32)
        a += (noise(rng, w, h, 120)[..., None] - 0.5) * (30 if kind == "specks" else 44)
        im = Image.fromarray(np.clip(a, 0, 255).astype(np.uint8))
        d = ImageDraw.Draw(im)
        for _ in range(w * h // (330 if kind == "specks" else 700)):
            x, y, r = rng.uniform(0, w), rng.uniform(0, h), rng.choice([0.7, 1, 1, 1.5, 2, 3])
            v = rng.randint(20, 130) if kind == "specks" else rng.randint(120, 235)
            d.ellipse([x - r, y - r, x + r, y + r], fill=(v, v, v))
        return np.asarray(im.filter(ImageFilter.GaussianBlur(0.5)), np.float32)
    if kind == "wash":  # soft grey washes, as in a dream or a memory
        a = shade(w, h, (250, 250, 250), (150, 150, 156))
        a += (noise(rng, w, h, 70)[..., None] - 0.5) * 90 + (noise(rng, w, h, 24)[..., None] - 0.5) * 26
        return np.clip(a, 0, 255)
    if kind == "night":
        a = shade(w, h, (12, 12, 20), (58, 56, 74))
        a += (noise(rng, w, h, 80)[..., None] - 0.5) * 36
        im = Image.fromarray(np.clip(a, 0, 255).astype(np.uint8))
        d = ImageDraw.Draw(im)
        for _ in range(w * h // 5000):
            x, y, r = rng.uniform(0, w), rng.uniform(0, h), rng.choice([0.6, 1, 1.4])
            d.ellipse([x - r, y - r, x + r, y + r], fill=(220, 220, 230))
        x = np.arange(w)
        ridge = h * 0.8 + 30 * np.sin(x / 70 + rng.random() * 6) + 9 * np.sin(x / 17)
        a = np.asarray(im, np.float32).copy()
        a[np.mgrid[0:h, 0:w][0] >= ridge] = (6, 6, 10)
        return a
    return art(rng, kind, w, h)


DARK = ("ash", "night", "dusk")
RAGGED = ("splat", "haze", "burst")


def make(spec, rng):
    w, h = spec["size"]
    lang, vertical = spec["lang"], spec["vertical"]
    clean = Image.new("RGB", (w, h), (255, 255, 255))
    objects, letters = [], []
    pools = {"thin": THIN[lang][:], "any": [s for s in POOL[lang] if len(s) <= 17]}
    for p in pools.values():
        rng.shuffle(p)
    m, g = 36, 20
    rows = spec["rows"]
    ph = (h - 2 * m - g * (len(rows) - 1)) // len(rows)
    for ri, row in enumerate(rows):
        pw = (w - 2 * m - g * (len(row) - 1)) // len(row)
        for ci, (kind, contents) in enumerate(row):
            px, py = m + ci * (pw + g), m + ri * (ph + g)
            clean.paste(Image.fromarray(np.clip(ground(rng, kind, pw, ph), 0, 255).astype(np.uint8)), (px, py))
            ImageDraw.Draw(clean).rectangle([px, py, px + pw, py + ph], outline=(0, 0, 0), width=4)
            placed = []
            for what in contents:
                pool = pools["thin" if what == "thin" else "any"]
                free = what in ("free", "free-edge")
                for _ in range(600):
                    text = pool[-1] if rng.random() < 0.7 else rng.choice(pool)
                    s, path = rng.randint(23, 36), rng.choice([SANS, SERIF_BOLD])
                    # A thin bubble holds one or two columns; Chinese in rows gets short ones.
                    lines = wrap(text, (rng.choice([4, 5, 5, 10]) if vertical else rng.randint(3, 4)) if what == "thin" else rng.randint(4, 7))
                    tw, th = extent(lines, s, vertical, False)
                    pad = (12, 10) if free else (13, 26) if what == "thin" else (int(tw * rng.uniform(0.12, 0.34)) + 22, int(th * rng.uniform(0.1, 0.26)) + 22)
                    bw, bh = tw + 2 * pad[0], th + 2 * pad[1]
                    if bw > pw - 60 or bh > ph - 50:
                        continue
                    bx, by = rng.randint(px + 28, px + pw - bw - 28), rng.randint(py + 24, py + ph - bh - 24)
                    box = [bx, by, bx + bw, by + bh]
                    if inside_free(box, placed, 26):
                        break
                else:
                    continue
                pool.remove(text)
                placed.append(box)
                if what in RAGGED:
                    ragged(clean, rng, box, what, [bx + pad[0] - 5, by + pad[1] - 5, bx + bw - pad[0] + 5, by + bh - pad[1] + 5])
                elif not free:
                    d = ImageDraw.Draw(clean)
                    d.rounded_rectangle(box, radius=bw // 2 - 2, fill=(255, 255, 255), outline=(0, 0, 0), width=3)
                light = what in RAGGED or (free and kind in DARK)
                mask, line_boxes = block((w, h), bx + pad[0], by + pad[1], lines, Lettering(path, s, lang), vertical, False)
                letters.append((mask, 255 if light else 0, (0 if light else 255) if what == "free-edge" else None))
                objects.append({
                    "kind": "free" if free else "dialogue", "fill": kind if free else what, "edge": what == "free-edge", "bubble": None if free else box,
                    "box": list(mask.point(lambda v: 255 if v >= 128 else 0).getbbox()), "lineBoxes": line_boxes, "text": "".join(lines), "vertical": vertical,
                })
    page = clean.copy()
    for mask, ink, edge in letters:
        if edge is not None:
            page.paste((edge,) * 3, (0, 0), mask.filter(ImageFilter.MaxFilter(5)))
        page.paste((ink,) * 3, (0, 0), mask)
    return (page.convert("L"), clean.convert("L"), objects) if spec["grey"] else (page, clean, objects)


SPECS = {
    "ja-ragged": {"ext": "png", "lang": "ja", "vertical": True, "grey": True, "size": (1080, 1528), "rows": [
        [("line", ["splat", "burst"])], [("line", ["haze"]), ("line", ["splat"])], [("line", ["burst", "haze"])]]},
    "zh-ragged": {"ext": "webp", "lang": "zh-Hans", "vertical": False, "grey": False, "size": (1080, 1528), "rows": [
        [("sky", ["splat", "haze"])], [("wash", ["burst"]), ("sky", ["splat"])], [("dusk", ["haze", "burst"])]]},
    "ja-dark": {"ext": "webp", "lang": "ja", "vertical": True, "grey": True, "size": (1080, 1528), "rows": [
        [("night", ["free", "free"])], [("ash", ["free"]), ("night", ["free-edge"])], [("ash", ["free-edge", "splat"])]]},
    "ja-specks": {"ext": "jpg", "lang": "ja", "vertical": True, "grey": True, "size": (1080, 1528), "rows": [
        [("specks", ["free", "free-edge"])], [("wash", ["free"]), ("specks", ["free"])], [("wash", ["free-edge", "free"])]]},
    "zh-specks": {"ext": "webp", "lang": "zh-Hans", "vertical": False, "grey": False, "size": (1080, 1528), "rows": [
        [("specks", ["free", "free"])], [("dusk", ["free"]), ("wash", ["free"])], [("specks", ["free-edge"]), ("night", ["free"])]]},
    "ja-thin": {"ext": "png", "lang": "ja", "vertical": True, "grey": True, "size": (1080, 1528), "rows": [
        [("line", ["thin", "thin"]), ("line", ["thin"])], [("line", ["thin", "thin", "thin"])]]},
    "zh-thin": {"ext": "png", "lang": "zh-Hans", "vertical": False, "grey": True, "size": (1080, 1528), "rows": [
        [("line", ["thin", "thin"]), ("line", ["thin"])], [("line", ["thin", "thin", "thin"])]]},
}
SAVE = {"png": {"compress_level": 9}, "jpg": {"quality": 88}, "webp": {"quality": 86, "method": 6}}


def main(out, shift=0):
    out = Path(out)
    out.mkdir(parents=True, exist_ok=True)
    index = []
    for i, (name, spec) in enumerate(SPECS.items()):
        page, clean, objects = make(spec, random.Random(16000 + shift + i))
        ext = spec["ext"]
        page.save(out / f"{name}.{ext}", **SAVE[ext])
        clean.save(out / f"{name}-clean.{ext}", **SAVE[ext])
        index.append({"file": f"{name}.{ext}", "clean": f"{name}-clean.{ext}", "width": page.width, "height": page.height, "lang": spec["lang"], "objects": objects})
        print(name, len(objects), "texts")
    (out / "annotations.json").write_text(json.dumps({"schema": 1, "pages": index}, ensure_ascii=False) + "\n", encoding="utf-8")


if __name__ == "__main__":
    main(sys.argv[1], int(sys.argv[2]) if len(sys.argv) > 2 else 0)
