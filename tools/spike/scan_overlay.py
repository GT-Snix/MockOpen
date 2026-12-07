"""Spike G: draws detected outlines on photos that have no ground truth (real camera photos), to judge by eye.
   scan_overlay.py <photos dir> <results.tsv from scan_harness> <out dir>
Writes ov-<name>.jpg per photo and sheet1.jpg, sheet2.jpg (10 photos each)."""
import os
import sys
from PIL import Image, ImageDraw, ImageFont

photos, results, out = sys.argv[1:4]
os.makedirs(out, exist_ok=True)
font = ImageFont.load_default(size=20)
tiles = []
for line in open(results):
    r = line.rstrip("\n").split("\t")
    name = r[0]
    im = Image.open(os.path.join(photos, name + ".jpg")).convert("RGB")
    s = 400 / im.width
    im = im.resize((400, int(im.height * s)))
    d = ImageDraw.Draw(im)
    label = name[-6:]
    if r[3] != "none":
        c = [float(v) * s for v in r[3:11]]
        pts = [(c[2 * i], c[2 * i + 1]) for i in range(4)]
        d.line(pts + [pts[0]], fill=(255, 40, 40), width=4)
        for x, y in pts:
            d.ellipse([x - 7, y - 7, x + 7, y + 7], fill=(255, 40, 40))
    else:
        label += "  NONE"
    d.rectangle([0, 0, 400, 30], fill=(0, 0, 0))
    d.text((6, 5), label, fill=(255, 255, 255), font=font)
    im.save(os.path.join(out, f"ov-{name}.jpg"), quality=80)
    tiles.append(im)
for k in range(0, len(tiles), 10):
    sheet = Image.new("RGB", (5 * 400, 2 * 533), "white")
    for i, t in enumerate(tiles[k:k + 10]):
        sheet.paste(t, ((i % 5) * 400, (i // 5) * 533))
    sheet.save(os.path.join(out, f"sheet{k // 10 + 1}.jpg"), quality=82)
