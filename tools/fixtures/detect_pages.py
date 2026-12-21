#!/usr/bin/env python3
"""Generate the M05 detection fixture set (core/fixtures/src/main/resources/detect/).

Every page is drawn from scratch by this script (own work, MIT like the repo): panels, line-art "scenery",
screentone, speech bubbles with Japanese or Chinese text, and free text (sound effects, narration). Because the
script draws every bubble and every text block, it also writes the exact ground-truth boxes.

Text uses Noto Sans/Serif CJK (SIL Open Font Licence 1.1). The OFL covers the fonts, not pictures made with them,
so the rendered pages carry no font licence. The fonts themselves are not copied into the repo.

Usage:  python3 tools/fixtures/detect_pages.py <out dir>
Needs:  pillow, numpy; Noto CJK fonts (Debian/Ubuntu: fonts-noto-cjk). Deterministic for a given seed.

Classes match the detector (ADR 0009): bubble, text_bubble (text inside a bubble), text_free (text outside).
"""

import json
import math
import random
import sys
from pathlib import Path

from PIL import Image, ImageDraw, ImageFont

FONT_DIR = Path("/usr/share/fonts/opentype/noto")
SANS = FONT_DIR / "NotoSansCJK-Regular.ttc"
SANS_BLACK = FONT_DIR / "NotoSansCJK-Black.ttc"
SERIF_BOLD = FONT_DIR / "NotoSerifCJK-Bold.ttc"
# Index inside the .ttc collections: 0 = JP, 2 = SC, 3 = TC (Noto CJK ordering).
FACE = {"ja": 0, "zh-Hans": 2, "zh-Hant": 3}

JA_LINES = [
    "おはよう", "どこへ行くの", "待って！", "本当にそう思う？", "ありがとう", "大丈夫だよ", "やめろ",
    "それは違う", "今日は雨だね", "早く来て", "知らないよ", "いいね", "なんで？", "行こう", "また明日",
]
ZH_HANS = ["你好", "你要去哪里", "等一下！", "真的吗？", "谢谢你", "没关系", "住手", "不是这样的", "快点来", "明天见"]
ZH_HANT = ["你好", "你要去哪裡", "等一下！", "真的嗎？", "謝謝你", "沒關係", "住手", "不是這樣的", "快點來", "明天見"]
SFX = ["ドン", "ゴゴゴ", "バン", "ザッ", "ドキドキ", "轰", "砰", "嗖"]
NARRATION_JA = ["その夜", "三年後", "翌朝"]
NARRATION_ZH = ["那天晚上", "三年后", "第二天早上"]


def font(path, size, lang):
    return ImageFont.truetype(str(path), size, index=FACE[lang])


def text_lines(rng, lang):
    pool = {"ja": JA_LINES, "zh-Hans": ZH_HANS, "zh-Hant": ZH_HANT}[lang]
    return [rng.choice(pool) for _ in range(rng.randint(1, 3))]


def measure_vertical(lines, f, size):
    """Columns right to left, one glyph per row (manga style). Returns (w, h)."""
    col_w = int(size * 1.25)
    rows = max(len(s) for s in lines)
    return col_w * len(lines), int(rows * size * 1.08)


def draw_vertical(d, x, y, lines, f, size, fill=0):
    col_w = int(size * 1.25)
    n = len(lines)
    for ci, s in enumerate(lines):
        cx = x + (n - 1 - ci) * col_w
        for ri, ch in enumerate(s):
            d.text((cx + (col_w - size) // 2, y + int(ri * size * 1.08)), ch, font=f, fill=fill)


def measure_horizontal(d, lines, f, size):
    w = max(int(d.textlength(s, font=f)) for s in lines)
    return w, int(len(lines) * size * 1.3)


def draw_horizontal(d, x, y, lines, f, size, w, fill=0):
    for i, s in enumerate(lines):
        lw = int(d.textlength(s, font=f))
        d.text((x + (w - lw) // 2, y + int(i * size * 1.3)), s, font=f, fill=fill)


def ink_layer(size, draw_fn):
    """Draws text alone on a blank mask; returns (mask, tight ink box). Scenery never counts as text."""
    mask = Image.new("L", size, 0)
    draw_fn(ImageDraw.Draw(mask))
    bb = mask.point(lambda v: 255 if v >= 128 else 0).getbbox()
    return mask, (list(bb) if bb else None)


def stamp(img, mask, fill=0):
    """Puts the text mask onto the page in ink colour."""
    img.paste(fill, (0, 0), mask)


def scenery(d, rng, panel):
    """Line art and screentone so the page is not a blank background (detectors must ignore it)."""
    x0, y0, x1, y1 = panel
    for _ in range(rng.randint(6, 14)):
        kind = rng.random()
        px, py = rng.randint(x0, x1), rng.randint(y0, y1)
        if kind < 0.35:
            d.line([(px, py), (rng.randint(x0, x1), rng.randint(y0, y1))], fill=0, width=rng.randint(1, 4))
        elif kind < 0.6:
            r = rng.randint(15, 90)
            d.ellipse([px - r, py - r, px + r, py + r], outline=0, width=rng.randint(1, 3))
        elif kind < 0.8:
            w, h = rng.randint(30, 200), rng.randint(30, 200)
            d.rectangle([px, py, px + w, py + h], outline=0, width=2)
        else:
            # screentone patch: dot grid
            w, h = rng.randint(80, 260), rng.randint(60, 200)
            step = rng.choice([6, 8, 10])
            for yy in range(py, min(py + h, y1), step):
                for xx in range(px, min(px + w, x1), step):
                    d.ellipse([xx, yy, xx + 2, yy + 2], fill=90)


def overlaps(box, placed, pad=14):
    for b in placed:
        if not (box[2] + pad < b[0] or b[2] + pad < box[0] or box[3] + pad < b[1] or b[3] + pad < box[1]):
            return True
    return False


def place_bubble(img, d, rng, panel, lang, vertical, placed, ann):
    x0, y0, x1, y1 = panel
    size = rng.randint(26, 38)
    f = font(SANS, size, lang)
    lines = text_lines(rng, lang)
    if vertical:
        tw, th = measure_vertical(lines, f, size)
    else:
        tw, th = measure_horizontal(d, lines, f, size)
    shape = rng.choice(["ellipse", "ellipse", "round", "rect"])
    padx = int(tw * (0.38 if shape == "ellipse" else 0.18)) + 18
    pady = int(th * (0.30 if shape == "ellipse" else 0.15)) + 18
    bw, bh = tw + 2 * padx, th + 2 * pady
    if bw >= x1 - x0 - 20 or bh >= y1 - y0 - 20:
        return False
    for _ in range(40):
        bx = rng.randint(x0 + 10, x1 - bw - 10)
        by = rng.randint(y0 + 10, y1 - bh - 10)
        box = [bx, by, bx + bw, by + bh]
        if not overlaps(box, placed):
            break
    else:
        return False
    outline = rng.choice([2, 3, 4])
    if shape == "ellipse":
        d.ellipse(box, fill=255, outline=0, width=outline)
    elif shape == "round":
        d.rounded_rectangle(box, radius=min(bw, bh) // 4, fill=255, outline=0, width=outline)
    else:
        d.rectangle(box, fill=255, outline=0, width=outline)
    # a tail for most bubbles
    if rng.random() < 0.7:
        cx = bx + bw // 2 + rng.randint(-bw // 4, bw // 4)
        tip = (cx + rng.randint(-40, 40), by + bh + rng.randint(20, 45))
        d.polygon([(cx - 12, by + bh - outline - 2), (cx + 12, by + bh - outline - 2), tip], fill=255)
        d.line([(cx - 12, by + bh - 2), tip, (cx + 12, by + bh - 2)], fill=0, width=outline)
    tx, ty = bx + padx, by + pady
    if vertical:
        mask, text = ink_layer(img.size, lambda m: draw_vertical(m, tx, ty, lines, f, size, fill=255))
    else:
        mask, text = ink_layer(img.size, lambda m: draw_horizontal(m, tx, ty, lines, f, size, tw, fill=255))
    stamp(img, mask)
    placed.append([box[0], box[1], box[2], box[3] + 45])
    ann.append({"cls": "bubble", "box": box})
    if text:
        ann.append({"cls": "text_bubble", "box": text, "text": "".join(lines), "lang": lang})
    return True


def place_free_text(img, d, rng, panel, lang, placed, ann, kind):
    x0, y0, x1, y1 = panel
    if kind == "sfx":
        s = rng.choice(SFX)
        size = rng.randint(56, 96)
        f = font(SANS_BLACK, size, "ja" if any("\u30a0" <= c <= "\u30ff" for c in s) else "zh-Hans")
        tw = int(d.textlength(s, font=f)) + 8
        th = int(size * 1.4)
        layer = Image.new("L", (tw + 40, th + 40), 0)
        ld = ImageDraw.Draw(layer)
        ld.text((20, 10), s, font=f, fill=255)
        layer = layer.rotate(rng.uniform(-18, 18), expand=True, resample=Image.BICUBIC)
        w, h = layer.size
    else:
        lines = [rng.choice(NARRATION_JA if lang == "ja" else NARRATION_ZH)]
        size = rng.randint(24, 32)
        f = font(SERIF_BOLD, size, lang)
        w, h = measure_horizontal(d, lines, f, size)
        w, h = w + 4, h + 4
    if w >= x1 - x0 - 20 or h >= y1 - y0 - 20:
        return False
    for _ in range(40):
        px, py = rng.randint(x0 + 10, x1 - w - 10), rng.randint(y0 + 10, y1 - h - 10)
        box = [px, py, px + w, py + h]
        if not overlaps(box, placed):
            break
    else:
        return False
    if kind == "sfx":
        # white halo then black glyphs, like lettered sound effects
        img.paste(255, (px, py), layer.point(lambda v: 255 if v > 0 else 0))
        glyphs = layer.point(lambda v: 255 if v > 140 else 0)
        img.paste(0, (px, py), glyphs)
        bb = glyphs.getbbox()
        tb = [px + bb[0], py + bb[1], px + bb[2], py + bb[3]] if bb else None
    else:
        mask, tb = ink_layer(img.size, lambda m: draw_horizontal(m, px, py, lines, f, size, w - 4, fill=255))
        stamp(img, mask)
    placed.append(box)
    if tb:
        ann.append({"cls": "text_free", "box": tb, "kind": kind})
    return True


def page(rng, width, height, lang, vertical, n_panels, bubbles_per_panel, free_per_page):
    img = Image.new("L", (width, height), 255)
    d = ImageDraw.Draw(img)
    margin, gutter = 40, 24
    panels = []
    py = margin
    ph = (height - 2 * margin - gutter * (n_panels - 1)) // n_panels
    for i in range(n_panels):
        split = rng.random() < 0.5 and width > 800
        if split:
            mid = rng.randint(width // 3, 2 * width // 3)
            panels.append([margin, py, mid - gutter // 2, py + ph])
            panels.append([mid + gutter // 2, py, width - margin, py + ph])
        else:
            panels.append([margin, py, width - margin, py + ph])
        py += ph + gutter
    for p in panels:
        d.rectangle(p, outline=0, width=4)
        scenery(d, rng, [p[0] + 6, p[1] + 6, p[2] - 6, p[3] - 6])
    ann, placed = [], []
    for p in panels:
        inner = [p[0] + 6, p[1] + 6, p[2] - 6, p[3] - 6]
        for _ in range(rng.randint(*bubbles_per_panel)):
            place_bubble(img, d, rng, inner, lang, vertical, placed, ann)
    for _ in range(free_per_page):
        p = rng.choice(panels)
        inner = [p[0] + 6, p[1] + 6, p[2] - 6, p[3] - 6]
        place_free_text(img, d, rng, inner, lang, placed, ann, rng.choice(["sfx", "sfx", "narration"]))
    return img, ann


SPECS = [
    # name, size, language, vertical text, panels, bubbles per panel, free texts
    ("ja-01", (1080, 1528), "ja", True, 3, (1, 2), 2),
    ("ja-02", (1080, 1528), "ja", True, 4, (1, 2), 1),
    ("ja-03", (960, 1360), "ja", True, 3, (1, 3), 2),
    ("ja-04", (1080, 1528), "ja", True, 2, (2, 3), 1),
    ("zh-hans-01", (1080, 1528), "zh-Hans", False, 3, (1, 2), 2),
    ("zh-hans-02", (1080, 1528), "zh-Hans", False, 4, (1, 2), 1),
    ("zh-hant-01", (1080, 1528), "zh-Hant", True, 3, (1, 2), 1),
    ("zh-hant-02", (1080, 1528), "zh-Hant", False, 3, (1, 2), 2),
    # a webtoon/manhua strip: tall, one column, horizontal text; split into tiles by the detector
    ("strip-01", (800, 6000), "zh-Hans", False, 8, (1, 2), 3),
]

# The M05 acceptance strip (1080 x 20000): kept out of the accuracy set; used for the memory/tiling checks.
TALL = ("strip-tall-1080x20000", (1080, 20000), "zh-Hans", False, 24, (1, 2), 6)


def main(out):
    out = Path(out)
    out.mkdir(parents=True, exist_ok=True)
    index = []
    for i, (name, (w, h), lang, vertical, panels, bpp, free) in enumerate(SPECS):
        rng = random.Random(5000 + i)
        img, ann = page(rng, w, h, lang, vertical, panels, bpp, free)
        file = f"{name}.png"
        img.save(out / file)
        index.append({"file": file, "width": w, "height": h, "lang": lang, "vertical": vertical, "objects": ann})
        counts = {c: sum(1 for a in ann if a["cls"] == c) for c in ("bubble", "text_bubble", "text_free")}
        print(name, counts)
    name, (w, h), lang, vertical, panels, bpp, free = TALL
    img, ann = page(random.Random(7000), w, h, lang, vertical, panels, bpp, free)
    img.save(out / f"{name}.png")
    tall = {"file": f"{name}.png", "width": w, "height": h, "lang": lang, "vertical": vertical, "objects": ann}
    (out / "tall-strip.json").write_text(json.dumps(tall, ensure_ascii=False, indent=1))
    print(name, {c: sum(1 for a in ann if a["cls"] == c) for c in ("bubble", "text_bubble", "text_free")})
    (out / "annotations.json").write_text(
        json.dumps({"schema": 1, "classes": ["bubble", "text_bubble", "text_free"], "pages": index}, ensure_ascii=False, indent=1)
    )


if __name__ == "__main__":
    main(sys.argv[1] if len(sys.argv) > 1 else "out")
