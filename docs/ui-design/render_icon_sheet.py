#!/usr/bin/env python3
"""Render icon-sheet.png for the 夜航电台 design from docs/ui-design/icons.

Needs the user-provided icon pack's pure-Python rasterizer (same as render_mocks.py).
"""
import glob
import os
import sys

from PIL import Image, ImageDraw, ImageFont

OUT_DIR = os.path.dirname(os.path.abspath(__file__))
PACK_BUILD = os.environ.get(
    "ICON_PACK_BUILD",
    "/data/user/0/ai.antigem/files/home/.dsh/workspaces/incoming/输入/music-player-icons/build",
)
sys.path.insert(0, PACK_BUILD)
from raster_preview import render_icon  # noqa: E402

PANEL = "#191510"
CARD = "#1e1913"
LINE = "#2e2922"
INK = "#f3ead9"
INK3 = "#8d8170"
ACC = "#e7b26b"


def main():
    icons = sorted(glob.glob(os.path.join(OUT_DIR, "icons", "outline", "*.svg")))
    icons += sorted(glob.glob(os.path.join(OUT_DIR, "icons", "solid", "*.svg")))
    cols, cw, ch, top = 6, 220, 210, 70
    rows = (len(icons) + cols - 1) // cols
    w, h = cols * cw, rows * ch + top
    img = Image.new("RGB", (w, h), PANEL)
    d = ImageDraw.Draw(img)
    font = ImageFont.truetype("/system/fonts/NotoSansCJK-Regular.ttc", 20, index=2)
    font_b = ImageFont.truetype("/system/fonts/NotoSansCJK-Regular.ttc", 30, index=2)
    d.text((30, 22), "夜航电台 · 图标使用清单", font=font_b, fill=INK)
    d.text((w - 330, 32), "来自输入图标集 + 3 个自绘", font=font, fill=INK3)
    for i, p in enumerate(icons):
        r, c = divmod(i, cols)
        x, y = c * cw, top + r * ch
        d.rounded_rectangle([x + 10, y + 8, x + cw - 10, y + ch - 10],
                            radius=16, fill=CARD, outline=LINE, width=2)
        data = render_icon(p, 64, fg=INK, bg=CARD)
        img.paste(Image.frombytes("RGB", (64, 64), data), (x + cw // 2 - 32, y + 34))
        name = os.path.basename(p)[:-4]
        variant = os.path.basename(os.path.dirname(p))
        label = name if variant == "outline" else name + " · solid"
        while d.textlength(label, font=font) > cw - 40:
            label = label[:-1]
        tw = d.textlength(label, font=font)
        d.text((x + cw // 2 - tw / 2, y + 124), label, font=font,
               fill=INK if variant == "outline" else ACC)
        d.text((x + cw // 2 - d.textlength(variant, font=font) // 2, y + 154),
               variant, font=font, fill=INK3)
    img.save(os.path.join(OUT_DIR, "icon-sheet.png"), optimize=True)
    print("icon-sheet.png", img.size)


if __name__ == "__main__":
    main()
