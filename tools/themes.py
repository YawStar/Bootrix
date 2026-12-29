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

# Further designs. Each keeps the menu's place clear: 10%..90% across, 30%..80% down.
def gradient(top, bottom):
    img = Image.new("RGB", (W, H))
    d = ImageDraw.Draw(img)
    a, b = rgb(top), rgb(bottom)
    for y in range(H):
        d.line([(0, y), (W, y)], fill=tuple(int(a[i] + (b[i] - a[i]) * y / H) for i in range(3)))
    return img

def font(size, style="-Bold"):
    return ImageFont.truetype(FONT % style, size)

def serif(size, style="-Bold"):
    return ImageFont.truetype("/usr/share/fonts/truetype/dejavu/DejaVuSerif%s.ttf" % style, size)

def brand(d, x, y, first, second, face=None):
    face = face or font(46)
    d.text((x, y), "YawStar", font=face, fill=first)
    d.text((x + d.textlength("YawStar ", font=face), y), "Bootrix", font=face, fill=second)

def save(img, name, select):
    img.save(os.path.join(OUT, "theme_%s_bg.png" % name), optimize=True)
    Image.new("RGB", (8, 8), select).save(os.path.join(OUT, "theme_%s_select.png" % name))

def aubergine():
    img = gradient("#3D1030", "#1A0614")
    over = Image.new("RGBA", (W, H))
    o = ImageDraw.Draw(over)
    for i, alpha in enumerate((60, 44, 30, 20)):
        x = 640 + i * 110
        o.polygon([(x, 0), (x + 60, 0), (x - 160, 215), (x - 220, 215)], fill=(233, 84, 32, alpha + 40))
    img = Image.alpha_composite(img.convert("RGBA"), over).convert("RGB")
    d = ImageDraw.Draw(img)
    brand(d, 102, 100, "#FFFFFF", "#F58A52")
    d.text((102, 164), "Create. Flash. Boot.", font=font(18, ""), fill="#D8B4C8")
    d.rectangle([86, 214, 938, 630], fill="#2A0A20", outline="#6B2A55", width=2)
    save(img, "aubergine", "#C2491D")

def blueprint():
    img = gradient("#0B3A6E", "#072A52")
    d = ImageDraw.Draw(img)
    for x in range(0, W, 32):
        d.line([(x, 0), (x, H)], fill="#17548F" if x % 160 == 0 else "#10477E")
    for y in range(0, H, 32):
        d.line([(0, y), (W, y)], fill="#17548F" if y % 160 == 0 else "#10477E")
    d.rectangle([24, 24, W - 25, H - 25], outline="#9CD3FF", width=2)
    brand(d, 102, 92, "#FFFFFF", "#9CD3FF", font(44, "-Bold"))
    d.text((102, 156), "REV. A  /  CREATE . FLASH . BOOT", font=font(16, ""), fill="#9CD3FF")
    d.rectangle([86, 214, 938, 630], fill="#08315C", outline="#9CD3FF", width=2)
    for x, y in ((86, 214), (938, 214), (86, 630), (938, 630)):
        d.line([(x - 14, y), (x + 14, y)], fill="#FFFFFF", width=2)
        d.line([(x, y - 14), (x, y + 14)], fill="#FFFFFF", width=2)
    save(img, "blueprint", "#1D6FC0")

def console():
    img = gradient("#14100A", "#0A0805")
    d = ImageDraw.Draw(img)
    mono = ImageFont.truetype("/usr/share/fonts/truetype/dejavu/DejaVuSansMono-Bold.ttf", 34)
    small = ImageFont.truetype("/usr/share/fonts/truetype/dejavu/DejaVuSansMono.ttf", 18)
    d.text((102, 92), "root@bootrix:~# boot_", font=mono, fill="#FFB000")
    d.text((102, 148), "YawStar Bootrix  --  Create. Flash. Boot.", font=small, fill="#B98A2E")
    d.rectangle([86, 214, 938, 630], fill="#0D0A06", outline="#6B4E12", width=2)
    d.line([(86, 186), (938, 186)], fill="#6B4E12")
    save(img, "console", "#8A5A00")

def glacier():
    img = gradient("#0E2A47", "#06131F")
    d = ImageDraw.Draw(img)
    for base, color in ((768, "#14385A"), (768, "#0B2540")):
        step = 170 if color == "#14385A" else 130
        rise = 96 if color == "#14385A" else 52
        points = [(0, base)]
        for i, x in enumerate(range(0, W + step, step)):
            points.append((x, base - (rise if i % 2 else rise // 3)))
        d.polygon(points + [(W, base)], fill=color)
    face = font(38)
    title = "Y A W S T A R   B O O T R I X"
    d.text(((W - d.textlength(title, font=face)) / 2, 104), title, font=face, fill="#E6F6FF")
    line = "Create. Flash. Boot."
    d.text(((W - d.textlength(line, font=font(18, ""))) / 2, 166), line, font=font(18, ""), fill="#7FCBF5")
    d.rounded_rectangle([86, 214, 938, 630], radius=6, fill="#0A1E33", outline="#2D6A94", width=1)
    save(img, "glacier", "#1F6F9F")

def mint():
    img = gradient("#0D1F18", "#08140F")
    d = ImageDraw.Draw(img)
    d.rectangle([0, 0, 62, H], fill="#1C4A36")
    d.rectangle([62, 0, 65, H], fill="#6EE7B7")
    side = Image.new("RGBA", (460, 54))
    ImageDraw.Draw(side).text((0, 4), "BOOTRIX", font=font(40), fill="#B7F7DA")
    side = side.rotate(90, expand=True)
    img.paste(side, (6, H - 490), side)
    brand(d, 102, 96, "#ECFDF5", "#6EE7B7")
    d.text((102, 160), "Create. Flash. Boot.", font=font(18, ""), fill="#6EE7B7")
    d.rounded_rectangle([86, 214, 938, 630], radius=20, fill="#0F261C", outline="#24583F", width=2)
    save(img, "mint", "#1F7A55")

def paper():
    img = gradient("#F6F1E7", "#E7DFCE")
    d = ImageDraw.Draw(img)
    face = serif(46)
    title = "YawStar Bootrix"
    d.text(((W - d.textlength(title, font=face)) / 2, 90), title, font=face, fill="#2B2620")
    line = "Create. Flash. Boot."
    d.text(((W - d.textlength(line, font=serif(18, ""))) / 2, 152), line, font=serif(18, ""), fill="#8A3B12")
    d.line([(W / 2 - 70, 190), (W / 2 + 70, 190)], fill="#8A3B12", width=2)
    d.rectangle([92, 220, 944, 636], fill="#D9D0BC")
    d.rectangle([86, 214, 938, 630], fill="#FFFDF8", outline="#B9AD94", width=1)
    save(img, "paper", "#3B332A")

for draw in (aubergine, blueprint, console, glacier, mint, paper):
    draw()
