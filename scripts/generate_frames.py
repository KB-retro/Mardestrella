#!/usr/bin/env python3
"""Generate Solstice Gold & Celestial Midnight JRPG UI frames for Mardestrella.

Exact geometry constants (must match Estilo.java):
  Panel (marco_panel, marco_panel_169, marco_panel_43):
    size = 512x512, corner s = 72, border thickness g = 40,
    top/bottom tile period tx0..tx1 = 192..320 (128px),
    left/right tile period ly0..ly1 = 192..320 (128px)
  Row / Bar / Tab (ExtremosDrawable):
    marco_fila*:    size = 512x96,  cap = 48, chamferXRatio = 0.22, chamferYRatio = 0.28
    marco_barra*:   size = 512x64,  cap = 32, chamferXRatio = 0.22, chamferYRatio = 0.28
    marco_pestana*: size = 256x80,  cap = 36, chamferXRatio = 0.20, chamferYRatio = 0.24
"""
import math
import os
from PIL import Image, ImageDraw

OUT_DIR = os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))),
                       "launcher", "assets", "mardestrella")

# Solstice palette
MIDNIGHT_TOP = (12, 19, 38)
MIDNIGHT_BOT = (18, 28, 54)
BG_ALPHA_PANEL = 234
BG_ALPHA_ROW = 220
BG_ALPHA_BAR = 216
BG_ALPHA_TAB = 200
BG_ALPHA_TAB_ACTIVE = 242

GOLD_DARK = (122, 84, 28, 255)
GOLD_MID = (206, 156, 66, 255)
GOLD_BRIGHT = (246, 214, 126, 255)
GOLD_SPEC = (255, 240, 186, 255)
BRONZE = (84, 58, 22, 255)
TEAL_LINE = (86, 190, 214, 220)
TEAL_GLOW = (64, 168, 204, 120)
CYAN_BRIGHT = (138, 228, 255, 255)


def chamfer_poly(x0, y0, x1, y1, cx, cy):
    return [
        (x0 + cx, y0),
        (x1 - cx, y0),
        (x1, y0 + cy),
        (x1, y1 - cy),
        (x1 - cx, y1),
        (x0 + cx, y1),
        (x0, y1 - cy),
        (x0, y0 + cy),
    ]


def vertical_gradient(w, h, top_rgb, bot_rgb, alpha):
    img = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    px = img.load()
    for y in range(h):
        t = y / max(1, h - 1)
        r = int(top_rgb[0] + (bot_rgb[0] - top_rgb[0]) * t)
        g = int(top_rgb[1] + (bot_rgb[1] - top_rgb[1]) * t)
        b = int(top_rgb[2] + (bot_rgb[2] - top_rgb[2]) * t)
        for x in range(w):
            px[x, y] = (r, g, b, alpha)
    return img


def draw_star_diamond(d, cx, cy, r_outer, r_inner, color):
    pts = [
        (cx, cy - r_outer),
        (cx + r_inner, cy - r_inner),
        (cx + r_outer, cy),
        (cx + r_inner, cy + r_inner),
        (cx, cy + r_outer),
        (cx - r_inner, cy + r_inner),
        (cx - r_outer, cy),
        (cx - r_inner, cy - r_inner),
    ]
    d.polygon(pts, fill=color)


def draw_corner_medallion(d, cx, cy, radius, solar=True):
    # Dark recessed ring + antique gold bezel
    d.ellipse([cx - radius, cy - radius, cx + radius, cy + radius], fill=(16, 22, 42, 255), outline=GOLD_DARK, width=3)
    r2 = radius - 3
    d.ellipse([cx - r2, cy - r2, cx + r2, cy + r2], outline=GOLD_MID, width=2)
    r3 = radius - 6
    d.ellipse([cx - r3, cy - r3, cx + r3, cy + r3], outline=GOLD_SPEC, width=1)
    if solar:
        # Radiant 4-point solar emblem
        draw_star_diamond(d, cx, cy, r3 - 2, (r3 - 2) * 0.34, GOLD_BRIGHT)
        d.ellipse([cx - 3, cy - 3, cx + 3, cy + 3], fill=GOLD_SPEC)
    else:
        # Crescent moon emblem
        mr = r3 - 3
        d.ellipse([cx - mr, cy - mr, cx + mr, cy + mr], fill=CYAN_BRIGHT)
        d.ellipse([cx - mr + 5, cy - mr - 2, cx + mr + 5, cy + mr - 2], fill=(16, 22, 42, 255))


def generate_panel(filename, variant="default"):
    S = 512
    g = 40
    # Slight tint variation per aspect variant so each has subtle character
    if variant == "43":
        top_rgb, bot_rgb = (10, 17, 36), (18, 30, 58)
        inner_accent = (102, 206, 232, 230)
    elif variant == "169":
        top_rgb, bot_rgb = (14, 20, 40), (20, 28, 54)
        inner_accent = (82, 184, 214, 220)
    else:
        top_rgb, bot_rgb = MIDNIGHT_TOP, MIDNIGHT_BOT
        inner_accent = TEAL_LINE

    img = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    # Inner fill clipped inside border
    fill = vertical_gradient(S, S, top_rgb, bot_rgb, BG_ALPHA_PANEL)
    mask = Image.new("L", (S, S), 0)
    md = ImageDraw.Draw(mask)
    md.polygon(chamfer_poly(14, 14, S - 15, S - 15, 22, 22), fill=255)
    img.paste(fill, (0, 0), mask)

    d = ImageDraw.Draw(img)

    # Outer dark shadow edge + bronze base band
    d.polygon(chamfer_poly(2, 2, S - 3, S - 3, 26, 26), outline=(4, 6, 14, 240), width=4)
    d.polygon(chamfer_poly(6, 6, S - 7, S - 7, 25, 25), outline=BRONZE, width=6)

    # Recessed midnight band between outer and inner gold rails
    d.polygon(chamfer_poly(12, 12, S - 13, S - 13, 23, 23), outline=(14, 20, 38, 255), width=18)

    # Outer hammered gold trim
    d.polygon(chamfer_poly(10, 10, S - 11, S - 11, 24, 24), outline=GOLD_DARK, width=4)
    d.polygon(chamfer_poly(12, 12, S - 13, S - 13, 23, 23), outline=GOLD_MID, width=3)
    d.polygon(chamfer_poly(13, 13, S - 14, S - 14, 23, 23), outline=GOLD_BRIGHT, width=1)

    # Inner gold rail
    d.polygon(chamfer_poly(28, 28, S - 29, S - 29, 14, 14), outline=GOLD_DARK, width=3)
    d.polygon(chamfer_poly(29, 29, S - 30, S - 30, 14, 14), outline=GOLD_MID, width=2)
    d.polygon(chamfer_poly(30, 30, S - 31, S - 31, 14, 14), outline=GOLD_SPEC, width=1)

    # Starlight teal inner hairline
    d.polygon(chamfer_poly(36, 36, S - 37, S - 37, 10, 10), outline=inner_accent, width=2)
    d.polygon(chamfer_poly(39, 39, S - 40, S - 40, 8, 8), outline=TEAL_GLOW, width=1)

    # Periodic filigree motifs in border groove (every 64px centered on 192..320 tile period)
    def draw_h_motif(cx, cy):
        d.line([(cx - 24, cy), (cx + 24, cy)], fill=GOLD_DARK, width=2)
        d.line([(cx - 18, cy), (cx + 18, cy)], fill=GOLD_MID, width=1)
        draw_star_diamond(d, cx, cy, 5.5, 2.2, GOLD_BRIGHT)
        d.ellipse([cx - 14, cy - 2, cx - 10, cy + 2], fill=inner_accent)
        d.ellipse([cx + 10, cy - 2, cx + 14, cy + 2], fill=inner_accent)

    def draw_v_motif(cx, cy):
        d.line([(cx, cy - 24), (cx, cy + 24)], fill=GOLD_DARK, width=2)
        d.line([(cx, cy - 18), (cx, cy + 18)], fill=GOLD_MID, width=1)
        draw_star_diamond(d, cx, cy, 5.5, 2.2, GOLD_BRIGHT)
        d.ellipse([cx - 2, cy - 14, cx + 2, cy - 10], fill=inner_accent)
        d.ellipse([cx - 2, cy + 10, cx + 2, cy + 14], fill=inner_accent)

    for pos in range(96, S - 80, 64):
        draw_h_motif(pos, 21)
        draw_h_motif(pos, S - 22)
        draw_v_motif(21, pos)
        draw_v_motif(S - 22, pos)

    # Alternating solar/lunar corner medallions
    draw_corner_medallion(d, 28, 28, 17, solar=True)
    draw_corner_medallion(d, S - 29, 28, 17, solar=False)
    draw_corner_medallion(d, 28, S - 29, 17, solar=False)
    draw_corner_medallion(d, S - 29, S - 29, 17, solar=True)

    # Subtle inner corner brackets
    for (x, y, sx, sy) in [(48, 48, 1, 1), (S - 49, 48, -1, 1), (48, S - 49, 1, -1), (S - 49, S - 49, -1, -1)]:
        d.line([(x, y), (x + sx * 18, y)], fill=GOLD_BRIGHT, width=2)
        d.line([(x, y), (x, y + sy * 18)], fill=GOLD_BRIGHT, width=2)

    out = os.path.join(OUT_DIR, filename)
    img.save(out, "PNG")
    print(f"Generated {filename} ({S}x{S})")


def generate_bar_or_row(filename, w, h, top_rgb, bot_rgb, alpha, chamfer_x, chamfer_y, accent_rgb, ornaments=True):
    img = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    fill = vertical_gradient(w, h, top_rgb, bot_rgb, alpha)
    mask = Image.new("L", (w, h), 0)
    md = ImageDraw.Draw(mask)
    outer = chamfer_poly(3, 3, w - 4, h - 4, chamfer_x, chamfer_y)
    md.polygon(outer, fill=255)
    img.paste(fill, (0, 0), mask)

    d = ImageDraw.Draw(img)
    # Subtle top interior sheen
    sheen_top = chamfer_poly(8, 8, w - 9, h // 2, max(2, chamfer_x - 5), max(2, chamfer_y - 4))
    d.polygon(sheen_top, fill=(255, 244, 210, 14))

    # Outer bronze shadow + antique gold frame
    d.polygon(chamfer_poly(2, 2, w - 3, h - 3, chamfer_x + 1, chamfer_y + 1), outline=(5, 8, 16, 235), width=3)
    d.polygon(chamfer_poly(4, 4, w - 5, h - 5, chamfer_x, chamfer_y), outline=GOLD_DARK, width=4)
    d.polygon(chamfer_poly(5, 5, w - 6, h - 6, chamfer_x - 1, chamfer_y - 1), outline=GOLD_MID, width=2)
    d.polygon(chamfer_poly(6, 6, w - 7, h - 7, chamfer_x - 1, chamfer_y - 1), outline=GOLD_BRIGHT, width=1)

    # Inner starlight accent line
    inset = 10
    d.polygon(
        chamfer_poly(inset, inset, w - 1 - inset, h - 1 - inset, max(2, chamfer_x - 6), max(2, chamfer_y - 5)),
        outline=accent_rgb,
        width=1,
    )

    if ornaments:
        # Left & right cap diamond studs
        cy = h // 2
        lx = max(14, int(chamfer_x * 0.72))
        rx = w - 1 - lx
        draw_star_diamond(d, lx, cy, max(4.5, h * 0.08), max(1.8, h * 0.032), GOLD_SPEC)
        draw_star_diamond(d, rx, cy, max(4.5, h * 0.08), max(1.8, h * 0.032), GOLD_SPEC)

    out = os.path.join(OUT_DIR, filename)
    img.save(out, "PNG")
    print(f"Generated {filename} ({w}x{h})")


def main():
    os.makedirs(OUT_DIR, exist_ok=True)
    generate_panel("marco_panel.png", "default")
    generate_panel("marco_panel_169.png", "169")
    generate_panel("marco_panel_43.png", "43")

    # Rows (marco_fila*): 512x96, cap=48, chamferX=21 (0.22*96), chamferY=27 (0.28*96)
    generate_bar_or_row("marco_fila.png", 512, 96, (16, 25, 50), (11, 18, 36), BG_ALPHA_ROW, 21, 27, (86, 190, 214, 150))
    generate_bar_or_row("marco_fila_169.png", 512, 96, (17, 26, 52), (12, 19, 38), BG_ALPHA_ROW, 21, 27, (86, 190, 214, 165))
    generate_bar_or_row("marco_fila_43.png", 512, 96, (14, 24, 48), (10, 17, 35), BG_ALPHA_ROW, 21, 27, (108, 212, 236, 175))

    # Bars (marco_barra*): 512x64, cap=32, chamferX=14 (0.22*64), chamferY=18 (0.28*64)
    generate_bar_or_row("marco_barra.png", 512, 64, (14, 22, 44), (9, 14, 30), BG_ALPHA_BAR, 14, 18, (86, 190, 214, 145))
    generate_bar_or_row("marco_barra_169.png", 512, 64, (15, 23, 46), (10, 15, 32), BG_ALPHA_BAR, 14, 18, (86, 190, 214, 155))
    generate_bar_or_row("marco_barra_43.png", 512, 64, (13, 21, 44), (9, 14, 30), BG_ALPHA_BAR, 14, 18, (108, 212, 236, 165))

    # Tabs (marco_pestana*): 256x80, cap=36, chamferX=16 (0.20*80), chamferY=19 (0.24*80)
    generate_bar_or_row("marco_pestana.png", 256, 80, (14, 20, 40), (10, 15, 30), BG_ALPHA_TAB, 16, 19, (74, 128, 156, 120), ornaments=False)
    generate_bar_or_row("marco_pestana_activa.png", 256, 80, (38, 54, 96), (18, 28, 58), BG_ALPHA_TAB_ACTIVE, 16, 19, (138, 228, 255, 220), ornaments=True)


if __name__ == "__main__":
    main()
