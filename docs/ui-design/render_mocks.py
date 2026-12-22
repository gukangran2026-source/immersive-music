#!/usr/bin/env python3
"""Render static PNG mockups for the 沉浸播放 '夜航电台' UI design.

Uses only Pillow + the system Noto Sans CJK font. No HTML, no web assets.
Logical layout units are dp on a 872x393dp landscape phone canvas;
output is 2400x1080 (density 2.75).
"""
import math
import os
import sys
from functools import lru_cache

from PIL import Image, ImageDraw, ImageFilter, ImageFont

W, H = 2400, 1080
S = 2.75
FONT_PATH = "/system/fonts/NotoSansCJK-Regular.ttc"
FONT_INDEX = 2  # Noto Sans CJK SC
OUT_DIR = os.path.dirname(os.path.abspath(__file__))
ICON_DIR = os.path.join(OUT_DIR, "icons")
# Rendering helper comes from the user-provided icon pack (pure-Python SVG rasterizer).
# Override ICON_PACK_BUILD if the input pack is moved. The final SVG assets themselves
# live in docs/ui-design/icons and do not depend on this path.
ICON_PACK_BUILD = os.environ.get(
    "ICON_PACK_BUILD",
    "/data/user/0/ai.antigem/files/home/.dsh/workspaces/incoming/输入/music-player-icons/build",
)
if not os.path.isdir(ICON_PACK_BUILD):
    raise SystemExit("icon pack build dir not found: " + ICON_PACK_BUILD)
sys.path.insert(0, ICON_PACK_BUILD)
from raster_preview import render_icon  # noqa: E402

PANEL = (25, 21, 16)
PANEL_LIB = (29, 24, 18)
RAISE = (34, 28, 21)
FIELD = (42, 35, 27)
INK = (243, 234, 217)
INK2 = (185, 172, 153)
INK3 = (141, 129, 112)
ACC1 = (231, 178, 107)
INK_ACC1 = (27, 19, 10)
ACC2 = (185, 207, 164)
INK_ACC2 = (23, 32, 16)
SRC_BLUE = (46, 125, 255)


def mix(a, b, t):
    return tuple(round(a[i] + (b[i] - a[i]) * t) for i in range(3))


LINE = mix(PANEL, (255, 255, 255), 0.09)


@lru_cache(maxsize=256)
def _font(size_px):
    return ImageFont.truetype(FONT_PATH, size_px, index=FONT_INDEX)


def fpx(dp):
    return max(1, round(dp * S))


def fit(text, size, maxw, bold=False):
    f = _font(fpx(size))
    maxpx = maxw * S
    if f.getlength(text) <= maxpx:
        return text
    out = text
    while out and f.getlength(out + "…") > maxpx:
        out = out[:-1]
    return out + "…"


def text(d, x, y, s, size, color, bold=False, anchor="lm", maxw=None):
    if maxw is not None:
        s = fit(s, size, maxw, bold)
    f = _font(fpx(size))
    sw = max(1, round(fpx(size) * 0.025)) if bold else 0
    d.text((x * S, y * S), s, font=f, fill=color, anchor=anchor,
           stroke_width=sw, stroke_fill=color)
    return f.getlength(s) / S


def measure(s, size):
    return _font(fpx(size)).getlength(s) / S


# ─────────────────────────── game backdrop ───────────────────────────

def make_game():
    img = Image.new("RGB", (W, H))
    d = ImageDraw.Draw(img)

    # sky
    for y in range(0, 420):
        t = min(1.0, y / 380)
        d.line([(0, y), (W, y)], fill=mix((138, 182, 215), (205, 226, 235), t))

    # square sun + halo blocks
    d.rectangle([1490, 64, 1576, 150], fill=(255, 234, 180))
    d.rectangle([1448, 104, 1618, 122], fill=(255, 240, 200))
    d.rectangle([1500, 60, 1560, 68], fill=(255, 240, 200))

    # block clouds
    def cloud(x, y, unit):
        blocks = [(0, 0, 8, 2), (2, -2, 5, 2), (6, 1, 4, 2), (11, -1, 4, 2)]
        for bx, by, bw, bh in blocks:
            d.rectangle([x + bx * unit, y + by * unit, x + (bx + bw) * unit, y + (by + bh) * unit],
                        fill=(252, 248, 240))

    cloud(170, 190, 26)
    cloud(1760, 250, 18)

    # far hills (blocky)
    def hill(base_y, color, steps, unit=140):
        for i, (sx, sh) in enumerate(steps):
            d.rectangle([i * unit, base_y - sh, (i + 1) * unit, base_y], fill=color)

    hill(470, (122, 150, 132), [(0, 70), (1, 110), (2, 90), (3, 130), (4, 80), (5, 110),
                                (6, 60), (7, 100), (8, 120), (9, 70), (10, 95), (11, 120),
                                (12, 60), (13, 110), (14, 85), (15, 130), (16, 95), (17, 70)])
    hill(560, (96, 128, 86), [(0, 110), (1, 150), (2, 120), (3, 170), (4, 110), (5, 150),
                              (6, 100), (7, 160), (8, 130), (9, 90), (10, 140), (11, 180),
                              (12, 120), (13, 160), (14, 110), (15, 140), (16, 90), (17, 130)],
         unit=150)

    # grass ground
    for y in range(560, H):
        t = min(1.0, (y - 560) / 520)
        d.line([(0, y), (W, y)], fill=mix((124, 160, 88), (52, 82, 40), t))

    # faint block grid on the ground
    grid = mix((96, 130, 70), (255, 255, 255), 0.035)
    for y in range(600, H, 86):
        d.line([(0, y), (W, y)], fill=grid, width=2)
    for x in range(0, W + 1, 132):
        d.line([(x, 600), (x, H)], fill=grid, width=2)

    # a few blocky grass steps
    for (bx, by, bw, bh, col) in [(280, 640, 264, 60, (110, 146, 80)),
                                  (1820, 610, 220, 70, (104, 140, 76)),
                                  (1580, 760, 300, 74, (112, 148, 80)),
                                  (420, 820, 480, 88, (111, 148, 80))]:
        d.rectangle([bx, by, bx + bw, by + bh], fill=col)
        d.rectangle([bx, by, bx + bw, by + 12], fill=mix(col, (255, 255, 255), 0.10))

    # hotbar
    n, sw, gap = 9, 72, 5
    total = n * sw + (n - 1) * gap + 14
    x0 = (W - total) // 2
    y0 = H - 96
    d.rounded_rectangle([x0, y0, x0 + total, y0 + sw + 14], radius=6,
                        fill=mix((30, 36, 24), (0, 0, 0), 0.35))
    for i in range(n):
        sx = x0 + 7 + i * (sw + gap)
        d.rectangle([sx, y0 + 7, sx + sw, y0 + 7 + sw],
                    fill=mix((30, 36, 24), (255, 255, 255), 0.06), outline=(150, 156, 138))
        if i == 4:
            d.rectangle([sx, y0 + 7, sx + sw, y0 + 7 + sw], outline=(240, 238, 228), width=4)

    # left joystick + right touch buttons (abstract, low contrast)
    jx, jy, jr = 310, 800, 150
    d.ellipse([jx - jr, jy - jr, jx + jr, jy + jr], fill=mix((70, 96, 56), (255, 255, 255), 0.10))
    d.ellipse([jx - 70, jy - 70, jx + 70, jy + 70], fill=mix((70, 96, 56), (255, 255, 255), 0.22))
    for (bx, by, bw, bh) in [(2050, 560, 130, 130), (2210, 720, 130, 130), (1910, 730, 130, 130)]:
        d.rounded_rectangle([bx, by, bx + bw, by + bh], radius=14,
                            fill=mix((70, 96, 56), (255, 255, 255), 0.16),
                            outline=(200, 208, 190), width=3)
        d.line([(bx + bw // 2, by + 34), (bx + bw // 2, by + bh - 34)], fill=(235, 238, 226), width=8)
        d.line([(bx + 34, by + bh // 2), (bx + bw - 34, by + bh // 2)], fill=(235, 238, 226), width=8)

    # darken slightly so the overlay stands apart from the scene
    over = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    od = ImageDraw.Draw(over)
    for y in range(H):
        t = y / H
        a = round(34 + 36 * t)
        od.line([(0, y), (W, y)], fill=(6, 9, 6, a))
    img = Image.alpha_composite(img.convert("RGBA"), over).convert("RGB")

    d = ImageDraw.Draw(img)
    text(d, 14, 393 - 14, "游戏画面示意", 10, mix((60, 80, 50), (255, 255, 255), 0.48),
         anchor="lm")
    return img


# ─────────────────────────── primitives ───────────────────────────

def add_shadow(img, rect, radius=20, dy=10, blur=18, alpha=175):
    x, y, w, h = rect
    layer = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    d = ImageDraw.Draw(layer)
    d.rounded_rectangle([x * S, (y + dy) * S, (x + w) * S, (y + h + dy) * S],
                        radius=radius * S, fill=(0, 0, 0, alpha))
    layer = layer.filter(ImageFilter.GaussianBlur(blur * S))
    return Image.alpha_composite(img.convert("RGBA"), layer).convert("RGB")


def new_panel(rect, radius=20, fill=PANEL):
    x, y, w, h = rect
    layer = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    d = ImageDraw.Draw(layer)
    d.rounded_rectangle([x * S, y * S, (x + w) * S, (y + h) * S],
                        radius=radius * S, fill=fill)
    d.rounded_rectangle([x * S, y * S, (x + w) * S, (y + h) * S],
                        radius=radius * S, outline=(255, 255, 255, 22),
                        width=max(1, round(0.8 * S)))
    return layer, d


def rrect(d, x, y, w, h, radius, fill=None, outline=None, width=2):
    d.rounded_rectangle([x * S, y * S, (x + w) * S, (y + h) * S],
                        radius=radius * S, fill=fill, outline=outline, width=width)


def hbar(d, x0, x1, cy, h, color, radius=None):
    r = (radius if radius is not None else h / 2)
    d.rounded_rectangle([x0 * S, (cy - h / 2) * S, x1 * S, (cy + h / 2) * S],
                        radius=r * S, fill=color)


def progress(d, x0, x1, cy, frac, accent, ticks=False):
    base = mix(PANEL, (255, 255, 255), 0.14)
    hbar(d, x0, x1, cy, 4, base)
    if frac > 0:
        hbar(d, x0, x0 + (x1 - x0) * frac, cy, 4, accent)
    tx = x0 + (x1 - x0) * frac
    d.ellipse([(tx - 6) * S, (cy - 6) * S, (tx + 6) * S, (cy + 6) * S], fill=(255, 255, 255))
    if ticks:
        ink = mix(PANEL, INK3, 0.55)
        for f in (0.25, 0.5, 0.75):
            x = x0 + (x1 - x0) * f
            d.line([(x * S, (cy + 7) * S), (x * S, (cy + 10) * S)], fill=ink,
                   width=max(2, round(1 * S)))
    return tx


def tag(d, x, cy, label):
    tw = measure(label, 9)
    w = tw + 10
    rrect(d, x, cy - 8, w, 16, 4, fill=None, outline=LINE, width=2)
    text(d, x + 5, cy, label, 9, INK3, bold=True)


# ─────────────────────────── icons ───────────────────────────

def heart_shape(cx, cy, size, color, bg=None, filled=False):
    pts = []
    for i in range(100):
        t = 2 * math.pi * i / 100
        x = 16 * math.sin(t) ** 3
        y = -(13 * math.cos(t) - 5 * math.cos(2 * t) - 2 * math.cos(3 * t) - math.cos(4 * t))
        pts.append((x, y))
    unit = size * S * 0.62 / 24
    ys = [p[1] for p in pts]
    oy = (min(ys) + max(ys)) / 2

    def poly(scale):
        pp = []
        for x, y in pts:
            pp.append(((cx * S) + x * unit * scale, (cy * S) + (y - oy) * unit * scale))
        return pp

    d = ImageDraw.Draw(Image.new("RGB", (10, 10)))
    return poly


class Icon:
    """Draws the curated SVG icon set. Uses the design package in icons/."""

    FILES = {
        "play": ("solid", "play"),
        "pause": ("solid", "pause"),
        "prev": ("solid", "previous"),
        "next": ("solid", "next"),
        "heart": ("outline", "heart"),
        "heart-filled": ("solid", "heart-filled"),
        "queue": ("outline", "queue"),
        "lyrics": ("outline", "lyrics"),          # custom
        "settings": ("outline", "settings"),
        "equalizer": ("outline", "equalizer"),
        "volume": ("outline", "volume-high"),
        "volume-low": ("outline", "volume-low"),
        "volume-mute": ("outline", "volume-mute"),
        "library": ("outline", "playlist"),
        "expand": ("outline", "window-fullscreen"),
        "min": ("outline", "window-minimize"),
        "pin": ("outline", "window-pin"),
        "search": ("outline", "search"),
        "back": ("outline", "chevron-left"),
        "chevron": ("outline", "chevron-right"),
        "close": ("outline", "close"),
        "check": ("outline", "check"),
        "order": ("outline", "repeat"),
        "one": ("outline", "repeat-one"),
        "shuffle": ("outline", "shuffle"),
        "album": ("outline", "album"),
        "music-note": ("outline", "music-note"),
        "more": ("outline", "more-horizontal"),
        "sort": ("outline", "sort"),
        "user": ("outline", "user-circle"),
        "login": ("outline", "login"),
        "drag": ("outline", "drag-handle"),
        "drag-handle": ("outline", "drag-handle"),
        "cube": ("outline", "cube"),               # custom
        "qr": ("outline", "qr"),                   # custom
        "chevron-up": ("outline", "chevron-up"),
        "chevron-down": ("outline", "chevron-down"),
    }

    def __init__(self, layer, d):
        self.layer = layer
        self.d = d

    @staticmethod
    def hex(c):
        return "#%02x%02x%02x" % tuple(c)

    def draw(self, name, cx, cy, size, color, bg=PANEL):
        variant, fname = self.FILES[name]
        path = os.path.join(ICON_DIR, variant, fname + ".svg")
        px = max(2, round(size * S))
        key = (path, px, color, bg)
        img = _render_cache.get(key)
        if img is None:
            data = render_icon(path, px, fg=self.hex(color), bg=self.hex(bg))
            img = Image.frombytes("RGB", (px, px), data)
            _render_cache[key] = img
        self.layer.paste(img, (round(cx * S - px / 2), round(cy * S - px / 2)))


_render_cache = {}

def draw_heart(d, cx, cy, size, color, bg=PANEL):
    pts = []
    for i in range(100):
        t = 2 * math.pi * i / 100
        x = 16 * math.sin(t) ** 3
        y = -(13 * math.cos(t) - 5 * math.cos(2 * t) - 2 * math.cos(3 * t) - math.cos(4 * t))
        pts.append((x, y))
    unit = size * S * 0.60 / 24
    ys = [p[1] for p in pts]
    oy = (min(ys) + max(ys)) / 2

    def hp(scale):
        return [((cx * S) + x * unit * scale, (cy * S) + (y - oy) * unit * scale) for x, y in pts]

    d.polygon(hp(1.0), fill=color)
    if bg is not None:
        d.polygon(hp(0.82), fill=bg)


# ─────────────────────────── covers ───────────────────────────

def make_cover(px, art):
    img = Image.new("RGB", (px, px))
    pix = img.load()
    if art == "t1":
        c_top, c_bot = (27, 42, 68), (8, 11, 18)
    else:
        c_top, c_bot = (168, 184, 155), (57, 66, 47)
    for y in range(px):
        for x in range(px):
            t = (x + y) / (2 * px)
            pix[x, y] = mix(c_top, c_bot, t)
    d = ImageDraw.Draw(img)

    if art == "t1":
        # sun + halo
        cx, cy = px * 0.72, px * 0.28
        bg_near = mix(c_top, c_bot, (0.72 + 0.28) / 2)
        sun = (240, 198, 138)
        for ratio, amt in ((0.17, 0.10), (0.13, 0.16), (0.09, 0.26), (0.062, 0.45)):
            r = px * ratio
            d.ellipse([cx - r, cy - r, cx + r, cy + r], fill=mix(bg_near, sun, amt))
        r = px * 0.045
        d.ellipse([cx - r, cy - r, cx + r, cy + r], fill=sun)
        # concentric rings from lower-left
        ring_c = (px * 0.24, px * 0.98)
        for r_ratio in (0.16, 0.23, 0.30, 0.37, 0.44):
            r = px * r_ratio
            col = mix(c_bot, (255, 255, 255), 0.07)
            d.ellipse([ring_c[0] - r, ring_c[1] - r, ring_c[0] + r, ring_c[1] + r],
                      outline=col, width=max(2, round(px * 0.005)))
    else:
        # soft diagonal light
        band = mix(c_top, (255, 255, 255), 0.16)
        d.polygon([(px * 0.44, 0), (px * 0.48, 0), (px * 0.06, px), (px * 0.02, px)], fill=band)
        cx, cy = px * 0.26, px * 0.22
        r = px * 0.024
        d.ellipse([cx - r, cy - r, cx + r, cy + r], fill=(250, 248, 238))
        ring_c = (px * 0.78, px * 0.78)
        for r_ratio in (0.14, 0.21, 0.28):
            r = px * r_ratio
            col = mix(c_bot, (0, 0, 0), 0.08)
            d.ellipse([ring_c[0] - r, ring_c[1] - r, ring_c[0] + r, ring_c[1] + r],
                      outline=col, width=max(2, round(px * 0.005)))
    return img


def paste_cover(layer, d, x, y, size, art, radius=14):
    px = round(size * S)
    cover = make_cover(px, art)
    mask = Image.new("L", (px, px), 0)
    ImageDraw.Draw(mask).rounded_rectangle([0, 0, px - 1, px - 1],
                                           radius=round(radius * S), fill=255)
    layer.paste(cover, (round(x * S), round(y * S)), mask)
    rrect(d, x, y, size, size, radius, fill=None, outline=mix(PANEL, (255, 255, 255), 0.11),
          width=max(1, round(0.7 * S)))


# ─────────────────────────── chrome & controls ───────────────────────────

def draw_chrome(d, x, cy, w, ic):
    # grip: drag-handle from the icon pack
    ic.draw("drag-handle", x + 7, cy, 16, INK3)
    bx = x + 19
    ic.draw("library", bx + 7.5, cy, 15, INK2)
    lx = bx + 15 + 5
    tw = text(d, lx, cy, "音乐库", 11.5, INK2)
    # source chip
    sx = lx + tw + 12
    stw = measure("酷狗", 11)
    cw = 8 + 6 + 5 + stw + 8
    rrect(d, sx, cy - 14, cw, 28, 14, fill=None, outline=LINE, width=max(1, round(0.8 * S)))
    d.ellipse([(sx + 8) * S, (cy - 3) * S, (sx + 14) * S, (cy + 3) * S], fill=SRC_BLUE)
    text(d, sx + 8 + 6 + 5, cy, "酷狗", 11, INK2)
    # window actions
    ic.draw("min", x + w - 15, cy, 16, INK3)
    ic.draw("pin", x + w - 45, cy, 16, INK3)


def play_button(d, cx, cy, r, accent, ink, ic):
    d.ellipse([(cx - r) * S, (cy - r) * S, (cx + r) * S, (cy + r) * S], fill=accent)
    ic.draw("pause", cx, cy, 22, ink, bg=accent)


def mode_pill(d, x, cy, label, accent, ic, compact=False):
    if compact:
        rrect(d, x, cy - 16, 32, 32, 16, fill=RAISE, outline=LINE, width=2)
        ic.draw("order", x + 16, cy, 14, accent, bg=RAISE)
        return 32
    tw = measure(label, 11.5)
    w = 11 + 14 + 5 + tw + 11
    rrect(d, x, cy - 16, w, 32, 16, fill=RAISE, outline=LINE, width=2)
    ic.draw("order", x + 11 + 7, cy, 14, accent, bg=RAISE)
    text(d, x + 11 + 14 + 5, cy, label, 11.5, INK2)
    return w


def volume_block(d, x, y, w, pct, accent, ic, compact=False):
    if compact:
        # single row: mute (30) + slider; no top label
        ic.draw("volume", x + 15, y + 20, 16, INK2)
        x0, x1 = x + 34, x + w
        progress(d, x0, x1, y + 20, pct / 100, accent)
        return
    text(d, x, y + 7, "音量", 11, INK3)
    text(d, x + w, y + 7, str(pct), 11, INK2, anchor="rm")
    ic.draw("volume", x + 15, y + 29, 16, INK2)
    progress(d, x + 34, x + w, y + 29, pct / 100, accent)


def tools_row(d, x, y, w, accent, ic, compact=False):
    cells = 3
    gap = 4
    cell = (w - gap * (cells - 1)) / cells
    names = [("queue", "队列"), ("lyrics", "歌词"), ("settings", "设置")]
    for i, (icon_name, label) in enumerate(names):
        cx = x + cell / 2 + i * (cell + gap)
        if compact:
            ic.draw(icon_name, cx, y + 20, 18, INK2)
        else:
            ic.draw(icon_name, cx, y + 19, 18, INK2)
            text(d, cx, y + 35, label, 10.5, INK2, anchor="mm")


# ─────────────────────────── panels ───────────────────────────

def draw_deck(base):
    x, y, w, h = 96, 90.5, 680, 212
    img = add_shadow(base, (x, y, w, h), 20, dy=10, blur=16, alpha=175)
    layer, d = new_panel((x, y, w, h), 20)
    ic = Icon(layer, d)
    draw_chrome(d, x + 16, y + 27, w - 32, ic)

    body_y = y + 50
    paste_cover(layer, d, x + 16, body_y + 10, 128, "t1", 14)
    now_x, now_w = x + 160, 370

    # title row
    ty = body_y + 15
    text(d, now_x, ty, "夜航星", 22, INK, bold=True, maxw=now_w - 40)
    ic.draw("heart", now_x + now_w - 15, ty, 18, INK2)
    # meta
    my = body_y + 45
    aw = text(d, now_x, my, "不才", 13, INK2)
    tag(d, now_x + aw + 8, my, "FLAC")
    # seek row
    sy = body_y + 75
    text(d, now_x, sy, "01:12", 11, INK3)
    text(d, now_x + now_w, sy, "04:21", 11, INK3, anchor="rm")
    progress(d, now_x + 42, now_x + now_w - 42, sy, 72 / 261, ACC1, ticks=True)
    # transport
    tcy = body_y + 122
    mode_pill(d, now_x, tcy, "顺序", ACC1, ic)
    start = now_x + (now_w - 156) / 2
    ic.draw("prev", start + 22, tcy, 20, INK2)
    play_button(d, start + 78, tcy, 26, ACC1, INK_ACC1, ic)
    ic.draw("next", start + 134, tcy, 20, INK2)

    # rail
    rx, rw = now_x + now_w + 16, 118
    volume_block(d, rx, body_y, rw, 62, ACC1, ic)
    tools_row(d, rx, body_y + 96, rw, ACC1, ic)

    return Image.alpha_composite(img.convert("RGBA"), layer).convert("RGB")


def draw_pill(base):
    x, y, w, h = 16, 14, 336, 52
    img = add_shadow(base, (x, y, w, h), 26, dy=6, blur=12, alpha=170)
    layer, d = new_panel((x, y, w, h), 26)
    ic = Icon(layer, d)
    paste_cover(layer, d, x + 10, y + 10, 32, "t1", 9)
    text(d, x + 48, y + 25, "夜航星", 13, INK, bold=True, maxw=112)
    # 4 buttons from the right
    exp_x = x + w - 26
    next_x = x + w - 68
    play_x = x + w - 110
    prev_x = x + w - 152
    ic.draw("prev", prev_x, y + 26, 18, INK2)
    ic.draw("pause", play_x, y + 26, 18, ACC1)
    ic.draw("next", next_x, y + 26, 18, INK2)
    ic.draw("expand", exp_x, y + 26, 18, INK2)
    # 2dp progress at the bottom
    frac = 72 / 261
    base_col = mix(PANEL, (255, 255, 255), 0.12)
    hbar(d, x + 22, x + w - 22, y + h - 7, 2, base_col)
    hbar(d, x + 22, x + 22 + (w - 44) * frac, y + h - 7, 2, ACC1)
    return Image.alpha_composite(img.convert("RGBA"), layer).convert("RGB")


def draw_station(base):
    x, y, w, h = 43.5, 32.5, 785, 328
    img = add_shadow(base, (x, y, w, h), 20, dy=10, blur=18, alpha=185)
    layer, d = new_panel((x, y, w, h), 20)
    ic = Icon(layer, d)
    draw_chrome(d, x + 16, y + 27, w - 32, ic)

    body_y = y + 50
    body_h = 264

    # ── library card
    lib_x, lib_y, lib_w, lib_h = x + 16, body_y, 300, body_h
    rrect(d, lib_x, lib_y, lib_w, lib_h, 16, fill=PANEL_LIB, outline=LINE, width=2)
    ix, iy, iw = lib_x + 10, lib_y + 10, lib_w - 20

    tabs = ["搜索", "发现", "收藏", "我的"]
    cell = iw / 4
    for i, label in enumerate(tabs):
        cx = ix + cell / 2 + i * cell
        sel = i == 0
        text(d, cx, iy + 18, label, 11.5, INK if sel else INK3, bold=sel, anchor="mm")
        if sel:
            d.rounded_rectangle([(ix + i * cell + cell * 0.26) * S, (iy + 31) * S,
                                 (ix + i * cell + cell * 0.74) * S, (iy + 33) * S],
                                radius=1 * S, fill=ACC2)

    # search field
    fy = iy + 44
    rrect(d, ix, fy, iw, 38, 10, fill=FIELD, outline=None)
    ic.draw("search", ix + 16.5, fy + 19, 15, INK3, bg=FIELD)
    text(d, ix + 34, fy + 19, "搜索歌曲、歌手", 13, INK3)

    # chips
    cy = fy + 38 + 14
    chip_x = ix
    for i, label in enumerate(["单曲", "专辑", "歌手"]):
        cw = measure(label, 11) + 20
        rrect(d, chip_x, cy - 13, cw, 26, 13, fill=RAISE if i == 0 else None,
              outline=None if i == 0 else LINE, width=2)
        text(d, chip_x + cw / 2, cy, label, 11, ACC2 if i == 0 else INK3, anchor="mm")
        chip_x += cw + 6

    # list rows
    rows = [
        (0, "夜航星", "不才 · FLAC", "04:21"),
        (1, "冬日倾斜", "房东的猫 · MP3", "03:47"),
        (2, "缓慢的告别", "示例曲目 · FLAC", "04:12"),
    ]
    list_y = iy + 120
    for i, (idx, title, sub, dur) in enumerate(rows[:2]):
        ry = list_y + i * 48
        cur = idx == 1
        if cur:
            rrect(d, ix - 2, ry, iw + 4, 46, 10, fill=mix(PANEL_LIB, (255, 255, 255), 0.055))
            d.rounded_rectangle([(ix - 2) * S, (ry + 10) * S, (ix) * S, (ry + 36) * S],
                                radius=1 * S, fill=ACC2)
        text(d, ix + 17, ry + 23, str(idx + 1), 10.5, ACC2 if cur else INK3, anchor="mm")
        text(d, ix + 36, ry + 16, title, 13, INK, bold=False, maxw=iw - 86)
        text(d, ix + 36, ry + 31, sub, 10.5, INK3, maxw=iw - 86)
        text(d, ix + iw - 8, ry + 23, dur, 10.5, INK3, anchor="rm")

    # thin scroll thumb on the right edge of the library card
    sb_x = lib_x + lib_w - 6
    sb_top, sb_bot = list_y, lib_y + lib_h - 12
    d.rounded_rectangle([sb_x * S, sb_top * S, (sb_x + 2) * S, sb_bot * S],
                        radius=1 * S, fill=mix(PANEL_LIB, (255, 255, 255), 0.06))
    thumb_h = (sb_bot - sb_top) * 0.56
    d.rounded_rectangle([sb_x * S, sb_top * S, (sb_x + 2) * S, (sb_top + thumb_h) * S],
                        radius=1 * S, fill=mix(PANEL_LIB, (255, 255, 255), 0.17))

    # ── right pane (compact player)
    rx = x + 16 + 300 + 14
    rw = w - 16 - 300 - 14 - 16  # 439
    paste_cover(layer, d, rx, body_y + 30, 84, "t2", 12)
    now_x = rx + 84 + 12
    now_w = rw - 84 - 12

    ty = body_y + 15
    text(d, now_x, ty, "冬日倾斜", 18, INK, bold=True, maxw=now_w - 40)
    ic.draw("heart", now_x + now_w - 15, ty, 16, INK2)
    my = body_y + 45
    aw = text(d, now_x, my, "房东的猫", 13, INK2)
    tag(d, now_x + aw + 8, my, "MP3")
    sy = body_y + 75
    text(d, now_x, sy, "01:27", 11, INK3)
    text(d, now_x + now_w, sy, "03:47", 11, INK3, anchor="rm")
    progress(d, now_x + 42, now_x + now_w - 42, sy, 87 / 227, ACC2, ticks=True)

    tcy = body_y + 120
    group_w = 180
    start = now_x + (now_w - group_w) / 2
    mode_pill(d, start, tcy, "顺序", ACC2, ic, compact=True)
    ic.draw("prev", start + 58, tcy, 20, INK2)
    play_button(d, start + 108, tcy, 24, ACC2, INK_ACC2, ic)
    ic.draw("next", start + 158, tcy, 20, INK2)

    # rail row (compact): volume + tools, no labels
    rail_y = body_y + 152
    tools_w = 124
    volume_block(d, rx, rail_y, rw - tools_w - 8, 62, ACC2, ic, compact=True)
    tools_row(d, rx + rw - tools_w, rail_y, tools_w, ACC2, ic, compact=True)

    # lyrics strip (2 lines)
    ly_y = body_y + 202
    text(d, rx, ly_y + 8, "歌词", 11, INK3)
    text(d, rx + rw, ly_y + 8, "逐字歌词 · MP3", 11, INK3, anchor="rm")
    text(d, rx, ly_y + 30, "雪落在窗台 像一封迟到的信", 13, INK3, maxw=rw)
    text(d, rx, ly_y + 51, "你说冬天总会过去", 13, ACC2, bold=True, maxw=rw)

    return Image.alpha_composite(img.convert("RGBA"), layer).convert("RGB")


def main():
    os.makedirs(OUT_DIR, exist_ok=True)
    base = make_game()
    out = [
        ("01-pill.png", draw_pill(base.copy())),
        ("02-deck.png", draw_deck(base.copy())),
        ("03-station.png", draw_station(base.copy())),
    ]
    for name, img in out:
        img.save(os.path.join(OUT_DIR, name), optimize=True)
        print(name, img.size)


if __name__ == "__main__":
    main()
