#!/usr/bin/env python3
"""Generate launcher icons from the existing bot logo.

The exact V is never redrawn or replaced. Adaptive-icon
foregrounds are duotone recolours of the real logo's own pixels
(same anchors as LogoTheme.java): Light = royal-blue V on white
(drawable-<density>), Dark = blue-white V on black
(drawable-night-<density>), matching the light/dark launcher
backgrounds. The tile sits inside the adaptive-icon safe zone
so no mask crops it. Legacy (pre-adaptive) icons keep the
original logo exactly as-is: those Android versions have no
light/dark icon support. The monochrome/themed layer is the
traced exact-V vector in res/drawable/ic_launcher_monochrome.xml,
not generated here.
"""
import math
import os
import shutil
from PIL import Image, ImageDraw, ImageFilter

PROJECT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SOURCE = os.path.join(PROJECT, "..", "dist", "assets", "bot-avatar.jpg")
RES = os.path.join(PROJECT, "res")

logo = Image.open(SOURCE).convert("RGB")

# Duotone anchors, identical to LogoTheme.java: source green 38
# (dark backdrop) -> theme background, 205 (turquoise face) ->
# theme V colour. Shading/bevels/glow keep their values.
ROYAL = (37, 99, 235)        # #2563EB
LIGHT_BG, LIGHT_V = (255, 255, 255), ROYAL
DARK_BG, DARK_V = (0, 0, 0), (239, 246, 255)  # #EFF6FF


def duotone(img, bg, v):
    """Recolour the exact logo pixels by their green channel."""
    green = img.split()[1]
    channels = []
    for c in range(3):
        lut = []
        for g in range(256):
            t = (g - 38) / (205 - 38)
            lut.append(max(0, min(255, round(bg[c] + (v[c] - bg[c]) * t))))
        channels.append(green.point(lut))
    return Image.merge("RGB", channels)


logo_light = duotone(logo, LIGHT_BG, LIGHT_V)
logo_dark = duotone(logo, DARK_BG, DARK_V)


def save_icon(img, path):
    """Palette-quantized PNG: same look, a fraction of the size."""
    img.quantize(colors=256, method=Image.FASTOCTREE).save(path, optimize=True)


def rounded_tile(img, size, radius_frac=0.24):
    tile = img.resize((size, size), Image.LANCZOS).convert("RGBA")
    mask = Image.new("L", (size, size), 0)
    d = ImageDraw.Draw(mask)
    d.rounded_rectangle([0, 0, size - 1, size - 1],
                        radius=int(size * radius_frac), fill=255)
    tile.putalpha(mask)
    return tile


def brand_background(size):
    """Deep ink-teal vertical gradient, matching the app/Mini App bg."""
    top = (7, 16, 20)      # #071014
    mid = (4, 40, 43)      # #04282B
    bot = (5, 10, 14)      # #050A0E
    bg = Image.new("RGB", (size, size))
    px = bg.load()
    for y in range(size):
        t = y / max(1, size - 1)
        if t < 0.5:
            k = t * 2
            c = tuple(int(top[i] + (mid[i] - top[i]) * k) for i in range(3))
        else:
            k = (t - 0.5) * 2
            c = tuple(int(mid[i] + (bot[i] - mid[i]) * k) for i in range(3))
        for x in range(size):
            px[x, y] = c
    return bg.convert("RGBA")


def add_glow(canvas, cx, cy, radius, color=(53, 213, 207), strength=90):
    size = canvas.width
    glow = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    d = ImageDraw.Draw(glow)
    d.ellipse([cx - radius, cy - radius, cx + radius, cy + radius],
              fill=color + (strength,))
    glow = glow.filter(ImageFilter.GaussianBlur(radius * 0.45))
    canvas.alpha_composite(glow)


def compose(size, tile_frac, with_background, tile=None,
            glow_color=(53, 213, 207), glow_strength=90,
            shadow_alpha=110):
    if with_background:
        canvas = brand_background(size)
    else:
        canvas = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    add_glow(canvas, size // 2, int(size * 0.46), int(size * 0.34),
             color=glow_color, strength=glow_strength)
    inner = int(size * tile_frac)
    offset = (size - inner) // 2
    # Soft shadow under the tile.
    shadow = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    sd = ImageDraw.Draw(shadow)
    sd.rounded_rectangle(
        [offset, offset + int(size * 0.02), offset + inner,
         offset + inner + int(size * 0.02)],
        radius=int(inner * 0.24), fill=(0, 0, 0, shadow_alpha))
    shadow = shadow.filter(ImageFilter.GaussianBlur(size * 0.02))
    canvas.alpha_composite(shadow)
    canvas.alpha_composite(
        rounded_tile(tile if tile is not None else logo, inner),
        (offset, offset))
    return canvas


# Legacy launcher icons: smaller fitted tile on the brand background.
for density, size in [("mdpi", 48), ("hdpi", 72), ("xhdpi", 96),
                      ("xxhdpi", 144), ("xxxhdpi", 192)]:
    folder = os.path.join(RES, "mipmap-" + density)
    os.makedirs(folder, exist_ok=True)
    icon = compose(size, 0.72, with_background=True).convert("RGB")
    save_icon(icon, os.path.join(folder, "ic_launcher.png"))
    # Round variant: circular mask over the same composition.
    round_icon = compose(size, 0.72, with_background=True)
    mask = Image.new("L", (size, size), 0)
    ImageDraw.Draw(mask).ellipse([0, 0, size - 1, size - 1], fill=255)
    round_icon.putalpha(mask)
    save_icon(round_icon, os.path.join(folder, "ic_launcher_round.png"))

# Adaptive-icon foregrounds, light and dark: exact V well inside
# the safe zone (centre 66dp of 108dp is guaranteed visible under
# every mask). Light (default qualifier): royal V on a white tile
# with a soft royal glow. Dark (night qualifier): blue-white V on
# a black tile. Backgrounds are drawable[-night]/
# ic_launcher_background.xml; launchers that reload icons on a
# light/dark switch pick the matching pair.
for density, size in [("mdpi", 108), ("hdpi", 162), ("xhdpi", 216),
                      ("xxhdpi", 324), ("xxxhdpi", 432)]:
    folder = os.path.join(RES, "drawable-" + density)
    os.makedirs(folder, exist_ok=True)
    fg = compose(size, 0.58, with_background=False, tile=logo_light,
                 glow_color=ROYAL, glow_strength=36, shadow_alpha=56)
    save_icon(fg, os.path.join(folder, "ic_launcher_foreground.png"))
    folder = os.path.join(RES, "drawable-night-" + density)
    os.makedirs(folder, exist_ok=True)
    fg = compose(size, 0.58, with_background=False, tile=logo_dark,
                 glow_color=ROYAL, glow_strength=72, shadow_alpha=110)
    save_icon(fg, os.path.join(folder, "ic_launcher_foreground.png"))

# Logo shown inside the app (original file, unmodified).
os.makedirs(os.path.join(RES, "drawable-nodpi"), exist_ok=True)
shutil.copyfile(SOURCE, os.path.join(RES, "drawable-nodpi", "logo.jpg"))
print("icons generated from", SOURCE)
