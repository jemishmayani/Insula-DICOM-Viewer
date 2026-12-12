#!/usr/bin/env python3
# Insula DICOM Viewer
# Copyright (C) 2026 Jemish Mayani
# SPDX-License-Identifier: GPL-3.0-or-later
"""Makes the desktop app icons from the logo SVGs in docs/assets (needs rsvg-convert and Pillow):
  desktop/packaging/insula.png  512 px, transparent logo squared up (Linux, window icons, in-app logo)
  desktop/packaging/insula.ico  Windows, 16 to 256 px
  desktop/packaging/insula.icns macOS, rounded tile on the logo's background, 16 to 1024 px
"""
import os, subprocess, tempfile
from PIL import Image, ImageDraw

root = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
assets, out = os.path.join(root, "docs/assets"), os.path.join(root, "desktop/packaging")

def render(name, size):
    f = tempfile.NamedTemporaryFile(suffix=".png", delete=False).name
    subprocess.check_call(["rsvg-convert", "-w", str(size), "-h", str(size), os.path.join(assets, name), "-o", f])
    im = Image.open(f).convert("RGBA")
    os.unlink(f)
    return im

# Transparent logo, cropped to its drawing and centred in a square with a small margin.
big = render("insula-logo-transparent.svg", 2048)
box = big.getbbox()
logo = big.crop(box)
side = int(max(logo.size) * 1.06)
sq = Image.new("RGBA", (side, side), (0, 0, 0, 0))
sq.paste(logo, ((side - logo.width) // 2, (side - logo.height) // 2), logo)
sq.resize((512, 512), Image.LANCZOS).save(os.path.join(out, "insula.png"))
sq.resize((256, 256), Image.LANCZOS).save(os.path.join(out, "insula.ico"), sizes=[(s, s) for s in (16, 20, 24, 32, 40, 48, 64, 128, 256)])

# macOS: the full-background artwork in a rounded tile (824 of 1024 px, as Apple's icon grid uses).
full = render("insula-logo-full.svg", 1024)
tile = 824
art = full.resize((tile, tile), Image.LANCZOS)
mask = Image.new("L", (tile * 4, tile * 4), 0)
ImageDraw.Draw(mask).rounded_rectangle((0, 0, tile * 4 - 1, tile * 4 - 1), radius=185 * 4, fill=255)
mask = mask.resize((tile, tile), Image.LANCZOS)
mac = Image.new("RGBA", (1024, 1024), (0, 0, 0, 0))
mac.paste(art, (100, 100), mask)
mac.save(os.path.join(out, "insula.icns"))
print("icons written to", out)
