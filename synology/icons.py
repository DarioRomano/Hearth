"""Draws Hearth's package icons (a steaming pot on aubergine) with Pillow.

Usage: python3 icons.py <spk-dir> <images-dir>
  <spk-dir>/PACKAGE_ICON.PNG and PACKAGE_ICON_256.PNG (Package Center), and
  <images-dir>/hearth-<size>.png (the DSM desktop shortcut).
"""
import os
import sys

from PIL import Image, ImageDraw

PLUM = (75, 33, 66)
BUTTER = (247, 201, 72)
TOMATO = (238, 106, 76)
INK = (43, 27, 36)


def icon(size: int) -> Image.Image:
    s = 4  # draw large, then shrink for smooth edges
    n = size * s
    img = Image.new("RGBA", (n, n), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    u = n / 96  # the doodles use a 96-unit grid
    d.rounded_rectangle([0, 0, n - 1, n - 1], radius=22 * u, fill=PLUM)
    w = max(1, round(2.6 * u))
    # steam
    for x in (38, 48, 58):
        d.arc([(x - 4) * u, 16 * u, (x + 4) * u, 26 * u], 90, 270, fill=BUTTER, width=w)
        d.arc([(x - 4) * u, 24 * u, (x + 4) * u, 34 * u], 270, 90, fill=BUTTER, width=w)
    # pot body, rim and handles
    d.rounded_rectangle([22 * u, 44 * u, 74 * u, 78 * u], radius=14 * u, fill=TOMATO, outline=INK, width=w)
    d.rectangle([22 * u, 44 * u, 74 * u, 56 * u], fill=TOMATO)
    d.line([22 * u, 44 * u, 22 * u, 60 * u], fill=INK, width=w)
    d.line([74 * u, 44 * u, 74 * u, 60 * u], fill=INK, width=w)
    d.rounded_rectangle([16 * u, 38 * u, 80 * u, 46 * u], radius=3 * u, fill=BUTTER, outline=INK, width=w)
    d.rounded_rectangle([10 * u, 50 * u, 22 * u, 56 * u], radius=3 * u, fill=BUTTER, outline=INK, width=w)
    d.rounded_rectangle([74 * u, 50 * u, 86 * u, 56 * u], radius=3 * u, fill=BUTTER, outline=INK, width=w)
    d.line([31 * u, 54 * u, 31 * u, 66 * u], fill=(255, 246, 238), width=w)
    return img.resize((size, size), Image.LANCZOS)


def main(out: str, images: str) -> None:
    icon(64).save(os.path.join(out, "PACKAGE_ICON.PNG"))
    icon(256).save(os.path.join(out, "PACKAGE_ICON_256.PNG"))
    os.makedirs(images, exist_ok=True)
    for size in (16, 24, 32, 48, 64, 72, 256):
        icon(size).save(os.path.join(images, f"hearth-{size}.png"))


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2])
