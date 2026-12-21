#!/usr/bin/env python3
"""Generate the M06 OCR fixture set (core/fixtures/src/main/resources/ocr/).

Own work (MIT, like the repo): original sentences, drawn on pages made of panels, line art, screentone, bubbles,
captions and sound effects. The script knows every line it draws, so it writes the exact text, the true boxes, the
panel layout and the reading order. Pages are harder than the M05 set on purpose: eight typefaces, furigana, vertical
punctuation, irregular panel layouts and two pages degraded like a poor scan (blur, noise, JPEG).

Fonts (all SIL OFL 1.1, not copied into the repo; the licence covers the fonts, not pictures made with them): Noto
Sans/Serif CJK (Debian fonts-noto-cjk) and, from github.com/google/fonts, Zen Antique, Zen Maru Gothic, Yusei Magic,
Klee One, ZCOOL KuaiLe, ZCOOL XiaoWei and LXGW WenKai TC.

Usage:  python3 tools/fixtures/ocr_pages.py <out dir> <google fonts dir> [seed shift]
        A seed shift gives new pages of the same kind: the held-out check in ADR 0010 uses 1000, 2000 and 3000.
Needs:  pillow, numpy. Deterministic for a given seed and font files.
"""

import json
import random
import sys
from pathlib import Path

import numpy as np
from PIL import Image, ImageDraw, ImageFilter, ImageFont

sys.path.insert(0, str(Path(__file__).parent))
from detect_pages import SANS, SANS_BLACK, SERIF_BOLD, scenery  # noqa: E402

JA = [
    "昨日の約束、忘れてないよね？", "まさか君が来るとは思わなかった", "この道をまっすぐ進めば駅に着くはずだ", "お腹すいたなあ…",
    "静かに！誰かいるみたい", "そんなこと言われても困ります", "ずっと前から気づいていたんだ", "もう一度だけチャンスをください",
    "先生、質問があります！", "雨が降りそうだから傘を持っていけ", "これで終わりだと思うなよ", "ねえ、あの星の名前知ってる？",
    "俺は絶対にあきらめない！", "コーヒーでも飲みながら話そうか", "窓の外に何か見えなかった？", "弟が熱を出したらしいの",
    "急がないと電車に遅れるぞ", "あなたのせいじゃないわ", "ここから先は危険だ、下がれ", "よし、作戦を考えよう",
    "え、本気で言ってるの？", "冷蔵庫のプリン食べたでしょ", "手紙には何と書いてあった？", "ふん、くだらん",
    "師匠、剣の修行をお願いします", "この町には古い言い伝えがある",
]
# Words that get furigana when they appear (kanji run -> reading).
RUBY = {"約束": "やくそく", "駅": "えき", "傘": "かさ", "危険": "きけん", "作戦": "さくせん", "師匠": "ししょう", "修行": "しゅぎょう", "剣": "けん", "窓": "まど", "熱": "ねつ"}
HANS = [
    "昨天的约定，你没忘记吧？", "没想到来的人竟然是你", "沿着这条路一直走就到车站了", "肚子好饿啊……", "安静！好像有人在里面",
    "你这么说我也很为难", "其实我早就发现了", "请再给我一次机会", "老师，我有问题！", "看样子要下雨，把伞带上",
    "别以为这样就结束了", "你知道那颗星星叫什么名字吗？", "我绝对不会放弃的！", "边喝咖啡边聊吧", "窗外刚才是不是有东西？",
    "弟弟好像发烧了", "再不快点就赶不上电车了", "这不是你的错", "前面很危险，快退后", "好，我们来想个对策",
    "咦，你是认真的吗？", "冰箱里的布丁是你吃的吧", "那封信上写了什么？", "哼，真无聊", "师父，请教我剑法", "这座小镇有个古老的传说",
]
HANT = [
    "昨天的約定，你沒忘記吧？", "沒想到來的人竟然是你", "沿著這條路一直走就到車站了", "肚子好餓啊……", "安靜！好像有人在裡面",
    "你這麼說我也很為難", "其實我早就發現了", "請再給我一次機會", "老師，我有問題！", "看樣子要下雨，把傘帶上",
    "別以為這樣就結束了", "你知道那顆星星叫什麼名字嗎？", "我絕對不會放棄的！", "邊喝咖啡邊聊吧", "窗外剛才是不是有東西？",
    "弟弟好像發燒了", "再不快點就趕不上電車了", "這不是你的錯", "前面很危險，快退後", "好，我們來想個對策",
    "咦，你是認真的嗎？", "冰箱裡的布丁是你吃的吧", "那封信上寫了什麼？", "哼，真無聊", "師父，請教我劍法", "這座小鎮有個古老的傳說",
]
POOL = {"ja": JA, "zh-Hans": HANS, "zh-Hant": HANT}
CAPTION = {"ja": ["翌日の放課後", "同じ頃、北の森では"], "zh-Hans": ["第二天放学后", "与此同时，北边的森林里"], "zh-Hant": ["第二天放學後", "與此同時，北邊的森林裡"]}
SFX = {"ja": ["ガタン", "ザワザワ", "ドン"], "zh-Hans": ["轰隆", "哗啦", "砰"], "zh-Hant": ["轟隆", "嘩啦", "砰"]}
FACE = {"ja": 0, "zh-Hans": 2, "zh-Hant": 3}
GF = {
    "ja": ["ZenAntique-Regular.ttf", "ZenMaruGothic-Bold.ttf", "YuseiMagic-Regular.ttf", "KleeOne-SemiBold.ttf"],
    "zh-Hans": ["ZCOOLKuaiLe-Regular.ttf", "ZCOOLXiaoWei-Regular.ttf"],
    "zh-Hant": ["LXGWWenKaiTC-Regular.ttf", "LXGWWenKaiTC-Bold.ttf"],
}
ROTATE = set("ー〜～…—「」『』（）")
CORNER = set("、。，")
SMALL = set("ぁぃぅぇぉっゃゅょァィゥェォッャュョ")


class Lettering:
    """One typeface. Characters a font lacks (some display fonts are incomplete) come from Noto Sans CJK."""

    def __init__(self, path, size, lang):
        ttc = str(path).endswith(".ttc")
        self.size = size
        self.main = ImageFont.truetype(str(path), size, index=FACE[lang] if ttc else 0)
        self.fallback = ImageFont.truetype(str(SANS), size, index=FACE[lang])
        self.missing = None if ttc else self.glyph(self.main, "\U0010fffd").tobytes()
        self.name = Path(path).stem

    def glyph(self, f, ch):
        im = Image.new("L", (self.size * 2, self.size * 2), 0)
        ImageDraw.Draw(im).text((self.size // 2, self.size), ch, font=f, fill=255, anchor="lm")
        return im

    def cell(self, ch, vertical):
        """A 2s x 2s tile with the character's em box centred."""
        im = self.glyph(self.main, ch)
        if self.missing is not None and (im.tobytes() == self.missing or im.getbbox() is None):
            im = self.glyph(self.fallback, ch)
        if vertical and ch in ROTATE:
            im = im.rotate(-90)
        elif vertical and ch in CORNER:
            bb = im.getbbox()
            mark = im.crop(bb)
            im = Image.new("L", im.size, 0)
            im.paste(mark, (int(self.size * 1.42) - mark.width, int(self.size * 0.56)))
        elif vertical and ch in SMALL:
            moved = Image.new("L", im.size, 0)
            moved.paste(im, (int(self.size * 0.1), -int(self.size * 0.08)))
            im = moved
        return im


def put(mask, tile, cx, cy):
    x, y = int(cx - tile.width / 2), int(cy - tile.height / 2)
    region = mask.crop((x, y, x + tile.width, y + tile.height))
    mask.paste(Image.fromarray(np.maximum(np.asarray(region), np.asarray(tile))), (x, y))


def wrap(text, limit):
    """Breaks a sentence into lines of at most `limit` characters; punctuation never starts a line."""
    lines, cur = [], ""
    for ch in text:
        if len(cur) >= limit and ch not in "、。，！？…ー」っゃゅょァィッャュョ":
            lines.append(cur)
            cur = ""
        cur += ch
    return lines + [cur] if cur else lines


def block(size_xy, x, y, lines, face, vertical, ruby):
    """Draws lines into a fresh mask with their top-left at (x, y). Returns (mask, base-line boxes)."""
    s = face.size
    pitch = int(s * (1.55 if ruby else 1.28))
    mask = Image.new("L", size_xy, 0)
    small = Lettering(SANS, max(10, int(s * 0.42)), "ja") if ruby else None
    boxes = []
    n = len(lines)
    for i, line in enumerate(lines):
        m = Image.new("L", size_xy, 0)
        for k, ch in enumerate(line):
            if vertical:
                cx, cy = x + (n - 1 - i) * pitch + s / 2, y + k * s * 1.06 + s / 2
            else:
                cx, cy = x + k * s * 1.03 + s / 2, y + i * pitch + s / 2
            put(m, face.cell(ch, vertical), cx, cy)
        boxes.append(list(m.point(lambda v: 255 if v >= 128 else 0).getbbox()))
        mask = Image.fromarray(np.maximum(np.asarray(mask), np.asarray(m)))
        if ruby and vertical:
            for word, reading in RUBY.items():
                at = line.find(word)
                if at < 0:
                    continue
                cx = x + (n - 1 - i) * pitch + s + small.size * 0.62
                mid = y + (at + len(word) / 2) * s * 1.06
                step = max(small.size * 1.0, len(word) * s * 1.0 / len(reading))
                for j, r in enumerate(reading):
                    put(mask, small.cell(r, True), cx, mid + (j - (len(reading) - 1) / 2) * step)
    return mask, boxes


def extent(lines, s, vertical, ruby):
    pitch = int(s * (1.55 if ruby else 1.28))
    along = max(len(v) for v in lines)
    if vertical:
        return pitch * len(lines), int(along * s * 1.06)
    return int(along * s * 1.03), pitch * len(lines)


def bubble(img, d, rng, box, shape):
    w = rng.choice([2, 3, 4])
    if shape == "ellipse":
        d.ellipse(box, fill=255, outline=0, width=w)
    elif shape == "round":
        d.rounded_rectangle(box, radius=min(box[2] - box[0], box[3] - box[1]) // 4, fill=255, outline=0, width=w)
    else:
        d.rectangle(box, fill=255, outline=0, width=w)


def panels_for(layout, w, h, rtl):
    """Panels in reading order, as fractions; `rtl` mirrors them."""
    m, g = 40, 22
    # (x0, y0, x1, y1) in a 0..1 frame for left-to-right reading
    frames = {
        "rows": [(0, 0, 1, 0.3), (0, 0.3, 0.52, 0.64), (0.52, 0.3, 1, 0.64), (0, 0.64, 1, 1)],
        # a full-height first column next to two stacked panels: sorting by rows alone reads this wrong
        "tall": [(0, 0, 0.42, 0.6), (0.42, 0, 1, 0.28), (0.42, 0.28, 1, 0.6), (0, 0.6, 1, 1)],
        "steps": [(0, 0, 0.6, 0.33), (0.6, 0, 1, 0.33), (0, 0.33, 0.42, 0.66), (0.42, 0.33, 1, 0.66), (0, 0.66, 1, 1)],
        "last-tall": [(0, 0, 1, 0.32), (0, 0.32, 0.55, 0.64), (0, 0.64, 0.55, 1), (0.55, 0.32, 1, 1)],
    }
    out = []
    for x0, y0, x1, y1 in frames[layout]:
        if rtl:
            x0, x1 = 1 - x1, 1 - x0
        fw, fh = w - 2 * m, h - 2 * m
        out.append([
            int(m + x0 * fw + (g / 2 if x0 > 0 else 0)), int(m + y0 * fh + (g / 2 if y0 > 0 else 0)),
            int(m + x1 * fw - (g / 2 if x1 < 1 else 0)), int(m + y1 * fh - (g / 2 if y1 < 1 else 0)),
        ])
    return out


def inside_free(box, placed, pad=12):
    return all(box[2] + pad < b[0] or b[2] + pad < box[0] or box[3] + pad < b[1] or b[3] + pad < box[1] for b in placed)


def make_page(rng, spec, gf):
    w, h = spec["size"]
    lang, vertical, rtl = spec["lang"], spec["vertical"], spec["rtl"]
    img = Image.new("L", (w, h), 255)
    d = ImageDraw.Draw(img)
    if spec["layout"] == "strip":
        n = spec["panels"]
        ph = (h - 80 - 60 * (n - 1)) // n
        panels = [[30, 40 + i * (ph + 60), w - 30, 40 + i * (ph + 60) + ph] for i in range(n)]
    else:
        panels = panels_for(spec["layout"], w, h, rtl)
    for p in panels:
        d.rectangle(p, outline=0, width=4)
        scenery(d, rng, [p[0] + 6, p[1] + 6, p[2] - 6, p[3] - 6])
    d.rectangle([0, 0, w, 30], fill=255)
    # scenery may spill over a panel edge; wipe the gutters the way an artist would
    keep = Image.new("L", (w, h), 0)
    kd = ImageDraw.Draw(keep)
    for p in panels:
        kd.rectangle(p, fill=255)
    img.paste(255, (0, 0), keep.point(lambda v: 255 - v))
    d = ImageDraw.Draw(img)

    objects, sentences, order = [], spec["sentences"], 0
    faces = [SANS, SERIF_BOLD] + [gf / f for f in GF[lang]]
    for pi, p in enumerate(panels):
        x0, y0, x1, y1 = p[0] + 12, p[1] + 12, p[2] - 12, p[3] - 12
        slots = 1 if x1 - x0 < 330 else 2 if x1 - x0 < 700 else 3
        placed = []
        for k in range(slots):
            if not sentences:
                break
            text = sentences[-1]
            s = rng.randint(26, 40)
            face = Lettering(rng.choice(faces), s, lang)
            ruby = lang == "ja" and vertical and any(r in text for r in RUBY)
            sw = (x1 - x0) // slots
            ok = None
            for _ in range(60):
                limit = rng.randint(4, 8) if vertical else rng.randint(4, 9)
                lines = wrap(text, limit)
                tw, th = extent(lines, s, vertical, ruby)
                shape = rng.choice(["ellipse", "ellipse", "round", "rect"])
                px, py = (int(tw * 0.3) + 18, int(th * 0.26) + 16) if shape == "ellipse" else (int(tw * 0.12) + 18, int(th * 0.1) + 18)
                bw, bh = tw + 2 * px, th + 2 * py
                if bw > sw - 8 or bh > y1 - y0:
                    continue
                # slot k in reading order; bubbles later in the panel sit no higher than earlier ones by much
                col = slots - 1 - k if rtl else k
                bx = x0 + col * sw + rng.randint(4, sw - bw - 4) if sw - bw - 4 > 4 else x0 + col * sw + 4
                top = y0 + int((y1 - y0 - bh) * (0.25 * k if slots > 1 else 0))
                by = rng.randint(top, max(top, min(y1 - bh, top + int((y1 - y0) * 0.25))))
                box = [bx, by, bx + bw, by + bh]
                if inside_free(box, placed):
                    ok = (lines, tw, th, px, py, shape, box)
                    break
            if not ok:
                continue
            sentences.pop()
            lines, tw, th, px, py, shape, box = ok
            bubble(img, d, rng, box, shape)
            mask, line_boxes = block((w, h), box[0] + px, box[1] + py, lines, face, vertical, ruby)
            img.paste(0, (0, 0), mask)
            ink = mask.point(lambda v: 255 if v >= 128 else 0).getbbox()
            placed.append(box)
            objects.append({
                "kind": "dialogue", "order": order, "panel": pi, "bubble": box, "box": list(ink), "lines": lines, "lineBoxes": line_boxes,
                "text": "".join(lines), "font": face.name, "size": s, "ruby": ruby,
            })
            order += 1
        if pi in spec.get("extras", {}):
            kind = spec["extras"][pi]
            text = CAPTION[lang][spec["caption"] % 2] if kind == "caption" else rng.choice(SFX[lang])
            s = 28 if kind == "caption" else rng.randint(58, 84)
            face = Lettering(SERIF_BOLD if kind == "caption" else SANS_BLACK, s, lang)
            tw, th = extent([text], s, False, False)
            for _ in range(300):
                if tw + 24 >= x1 - x0:
                    break
                bx, by = rng.randint(x0, x1 - tw - 20), rng.randint(y0, max(y0, y1 - th - 20))
                box = [bx, by, bx + tw + 16, by + th + 8]
                if inside_free(box, placed):
                    if kind == "caption":
                        d.rectangle(box, fill=255, outline=0, width=2)
                    mask, line_boxes = block((w, h), bx + 8, by + 4, [text], face, False, False)
                    if kind == "sfx":
                        img.paste(255, (0, 0), mask.filter(ImageFilter.MaxFilter(9)))
                    img.paste(0, (0, 0), mask)
                    placed.append(box)
                    objects.append({"kind": kind, "order": -1, "panel": pi, "bubble": None, "box": line_boxes[0], "lines": [text], "lineBoxes": line_boxes, "text": text, "font": face.name, "size": s, "ruby": False})
                    break
    if spec.get("degrade"):
        np_rng = np.random.default_rng(spec["seed"])
        a = np.asarray(img.filter(ImageFilter.GaussianBlur(0.9)), np.float32)
        a = 22 + a * (236 - 22) / 255 + np_rng.normal(0, 7, a.shape)
        img = Image.fromarray(np.clip(a, 0, 255).astype(np.uint8))
    return img, panels, objects


SPECS = [
    ("ja-a", "ja", True, True, "rows", {3: "caption"}, False),
    ("ja-b", "ja", True, True, "tall", {3: "sfx"}, False),
    ("ja-c", "ja", True, True, "steps", {4: "sfx"}, True),
    ("ja-d", "ja", True, True, "last-tall", {0: "caption"}, False),
    ("zh-hans-a", "zh-Hans", False, False, "rows", {3: "caption"}, False),
    ("zh-hans-b", "zh-Hans", False, False, "tall", {3: "sfx"}, True),
    ("zh-hans-c", "zh-Hans", False, False, "strip", {1: "caption", 4: "sfx"}, False),
    ("zh-hant-a", "zh-Hant", True, True, "last-tall", {0: "caption"}, False),
    ("zh-hant-b", "zh-Hant", True, True, "steps", {4: "sfx"}, False),
    ("zh-hant-c", "zh-Hant", False, False, "rows", {3: "sfx"}, False),
]


def main(out, gf, shift=0):
    out = Path(out)
    out.mkdir(parents=True, exist_ok=True)
    decks = {}
    for lang, pool in POOL.items():
        decks[lang] = pool[:]
        random.Random(6000 + shift).shuffle(decks[lang])
    index = []
    for i, (name, lang, vertical, rtl, layout, extras, degrade) in enumerate(SPECS):
        size = (800, 4800) if layout == "strip" else (1080, 1528)
        # every sentence of a language is used once before any repeats
        if len(decks[lang]) < 8:
            again = POOL[lang][:]
            random.Random(6100 + shift + i).shuffle(again)
            decks[lang] = again + decks[lang]
        spec = {
            "size": size, "lang": lang, "vertical": vertical, "rtl": rtl, "layout": layout, "extras": extras, "panels": 6,
            "degrade": degrade, "seed": 6500 + shift + i, "sentences": decks[lang], "caption": i,
        }
        img, panels, objects = make_page(random.Random(6200 + shift + i), spec, Path(gf))
        file = f"{name}.jpg" if degrade else f"{name}.png"
        if degrade:
            img.save(out / file, quality=55)
        else:
            img.quantize(16).save(out / file, optimize=False)
        index.append({"file": file, "width": size[0], "height": size[1], "lang": lang, "vertical": vertical, "rtl": rtl, "layout": layout, "panels": panels, "objects": objects})
        print(file, layout, len(panels), "panels", sum(o["kind"] == "dialogue" for o in objects), "bubbles", sum(len(o["text"]) for o in objects), "chars", (out / file).stat().st_size)
    (out / "annotations.json").write_text(json.dumps({"schema": 1, "pages": index}, ensure_ascii=False, indent=1) + "\n", encoding="utf-8")


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2], int(sys.argv[3]) if len(sys.argv) > 3 else 0)
