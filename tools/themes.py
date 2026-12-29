#!/usr/bin/env python3
"""Draws the pictures of the built-in Ventoy boot menu themes (1024x768)."""
import os
from PIL import Image, ImageDraw, ImageFont

OUT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "app", "src", "main", "res", "raw")
FONT = "/usr/share/fonts/truetype/dejavu/DejaVuSans%s.ttf"
W, H = 1024, 768

# id: top colour, bottom colour, panel, border, accent, text, selection
THEMES = {
    "yawstar": ("#1F2547", "#10142A", "#1B2140", "#3B4270", "#22D3EE", "#FFFFFF", "#6366F1"),
    "midnight": ("#05070D", "#0B1220", "#0D1526", "#1E3A52", "#22D3EE", "#E5F9FF", "#155E75"),
    "terminal": ("#06120A", "#020703", "#081A0E", "#1F5C34", "#4ADE80", "#D7FFE3", "#166534"),
}

def rgb(c):
    return tuple(int(c[i:i + 2], 16) for i in (1, 3, 5))

for name, (top, bottom, panel, border, accent, text, select) in THEMES.items():
    img = Image.new("RGB", (W, H))
    d = ImageDraw.Draw(img)
    a, b = rgb(top), rgb(bottom)
    for y in range(H):
        d.line([(0, y), (W, y)], fill=tuple(int(a[i] + (b[i] - a[i]) * y / H) for i in range(3)))
    bold = ImageFont.truetype(FONT % "-Bold", 46)
    small = ImageFont.truetype(FONT % "", 18)
    x = 102
    d.text((x, 92), "YawStar", font=bold, fill=text)
    d.text((x + d.textlength("YawStar ", font=bold), 92), "Bootrix", font=bold, fill=accent)
    d.text((x, 154), "Create. Flash. Boot.", font=small, fill=rgb(accent))
    d.rectangle([x, 190, x + 96, 193], fill=accent)
    # Behind the menu, which covers 10%..90% across and 30%..80% down.
    d.rounded_rectangle([86, 214, 938, 630], radius=14, fill=panel, outline=border, width=2)
    img.save(os.path.join(OUT, "theme_%s_bg.png" % name), optimize=True)
    Image.new("RGB", (8, 8), select).save(os.path.join(OUT, "theme_%s_select.png" % name))
