"""Draws Hearth's package icons (a cat by the fire) with Pillow.

Usage: python3 icons.py <spk-dir> <images-dir>
  <spk-dir>/PACKAGE_ICON.PNG and PACKAGE_ICON_256.PNG (Package Center), and
  <images-dir>/hearth-<size>.png (the DSM desktop shortcut).

The same drawing as the Android launcher's (ic_launcher_foreground.xml); the
smallest sizes show the cat's head alone, as the browser tab does (favicon.svg).
"""
import os
import sys

from PIL import Image, ImageDraw

PLUM = (75, 33, 66)
BUTTER = (247, 201, 72)
TOMATO = (238, 106, 76)

# Outlines as SVG has them: a start, then lines (2 numbers) and curves (6).
CAT = [(69.5, 80), (38.5, 80), (37.5, 71, 41, 65, 44.5, 61.5), (41.5, 58.5, 40.5, 55, 41, 51), (41.5, 40.5),
       (48.5, 45.5), (52, 44.5, 56, 44.5, 59.5, 45.5), (66.5, 40.5), (67, 51), (67.5, 55, 66.5, 58.5, 63.5, 61.5),
       (67, 65, 69.5, 70.5, 69.6, 75.4), (72.9, 75.4, 73.4, 71.6, 70.6, 69.4), (68, 67, 71, 63.7, 73.5, 65.6),
       (79.8, 70.4, 78, 80, 69.5, 80)]
ARCH = [(30, 80), (30, 55), (30, 39.5, 40.5, 29, 54, 29), (67.5, 29, 78, 39.5, 78, 55), (78, 80)]
HEAD = [(6, 32), (4, 28, 4, 23, 5, 19), (6, 8.5), (13, 13.5), (15, 12.9, 17, 12.9, 19, 13.5), (26, 8.5), (27, 19),
        (28, 23, 28, 28, 26, 32)]


def outline(path, origin: float, unit: float):
    """The path's points in pixels, with its curves cut into short lines."""
    points = [path[0]]
    for part in path[1:]:
        if len(part) == 2:
            points.append(part)
            continue
        (x0, y0), (x1, y1, x2, y2, x3, y3) = points[-1], part
        for i in range(1, 25):
            t = i / 24
            a, b, c, d = (1 - t) ** 3, 3 * t * (1 - t) ** 2, 3 * t * t * (1 - t), t ** 3
            points.append((a * x0 + b * x1 + c * x2 + d * x3, a * y0 + b * y1 + c * y2 + d * y3))
    return [((x - origin) * unit, (y - origin) * unit) for x, y in points]


def icon(size: int) -> Image.Image:
    s = 8  # draw large, then shrink for smooth edges
    n = size * s
    img = Image.new("RGB", (n, n), TOMATO)
    d = ImageDraw.Draw(img)
    if size <= 24:
        u = n / 32
        d.ellipse([2 * u, 2 * u, 30 * u, 30 * u], fill=BUTTER)
        d.rectangle([2 * u, 16 * u, 30 * u, n], fill=BUTTER)
        d.polygon(outline(HEAD, 0, u), fill=PLUM)
        for x in (11.5, 20.5):
            d.ellipse([(x - 2.2) * u, 18.8 * u, (x + 2.2) * u, 23.2 * u], fill=BUTTER)
    else:
        u = n / 72  # the middle 72 of the launcher icon's 108, which is what a phone shows
        d.polygon(outline(ARCH, 18, u), fill=BUTTER)
        d.rectangle([0, 60 * u, n, n], fill=PLUM)
        d.polygon(outline(CAT, 18, u), fill=PLUM)
    corners = Image.new("L", (n, n), 0)
    ImageDraw.Draw(corners).rounded_rectangle([0, 0, n - 1, n - 1], radius=0.23 * n, fill=255)
    img.putalpha(corners)
    return img.resize((size, size), Image.LANCZOS)


def main(out: str, images: str) -> None:
    icon(64).save(os.path.join(out, "PACKAGE_ICON.PNG"))
    icon(256).save(os.path.join(out, "PACKAGE_ICON_256.PNG"))
    os.makedirs(images, exist_ok=True)
    for size in (16, 24, 32, 48, 64, 72, 256):
        icon(size).save(os.path.join(images, f"hearth-{size}.png"))


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2])
