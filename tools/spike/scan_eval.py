#!/usr/bin/env python3
"""Spike G: scores detection results against truth.json and draws the grids.

  scan_eval.py <photos dir> <results.tsv> <outdir>
results.tsv: lines "name  ms_frame  ms_photo  x0 y0 x1 y1 x2 y2 x3 y3  score" (or "none"), from the desktop
harness or the Android harness. A detection succeeds when its overlap with the true page (both clipped to the
frame) is at least 90% (intersection over union). Needs numpy and Pillow.
"""
import json, os, sys
import numpy as np
from PIL import Image, ImageDraw, ImageFont

W, H = 1200, 1600
IOU_OK = 0.90


def mask(poly):
    m = Image.new("1", (W, H), 0)
    ImageDraw.Draw(m).polygon([tuple(p) for p in poly], fill=1)
    return np.asarray(m)


def main(photos, results, out):
    os.makedirs(out, exist_ok=True)
    truth = {t["file"][:-4]: t for t in json.load(open(os.path.join(photos, "truth.json")))}
    rows = []
    for line in open(results):
        f = line.rstrip("\n").split("\t")
        if len(f) < 4 or f[0] not in truth: continue
        name, ms_frame, ms_photo = f[0], float(f[1]), float(f[2])
        t = truth[name]
        tm = mask(t["corners"])
        if f[3] == "none":
            rows.append((name, t["case"], ms_frame, ms_photo, 0.0, None)); continue
        q = [(float(f[3 + 2 * i]), float(f[4 + 2 * i])) for i in range(4)]
        dm = mask(q)
        iou = (tm & dm).sum() / max(1, (tm | dm).sum())
        rows.append((name, t["case"], ms_frame, ms_photo, iou, q))
    ok = sum(1 for r in rows if r[4] >= IOU_OK)
    with open(os.path.join(out, "summary.txt"), "w") as s:
        for r in rows:
            s.write(f"{r[0]}\t{r[1]}\t{'PASS' if r[4] >= IOU_OK else 'FAIL'}\tIoU {r[4]:.3f}\tframe {r[2]:.2f} ms\tphoto {r[3]:.2f} ms\n")
        fr = sorted(r[2] for r in rows)
        s.write(f"detected {ok}/{len(rows)}; ms per 640x480 frame: median {fr[len(fr) // 2]:.2f}, max {fr[-1]:.2f}\n")
    print(open(os.path.join(out, "summary.txt")).read())
    # overlay sheet of the failures: truth green, detection red
    fails = [r for r in rows if r[4] < IOU_OK]
    if fails:
        tiles = []
        for r in fails:
            im = Image.open(os.path.join(photos, r[0] + ".jpg")).convert("RGB")
            d = ImageDraw.Draw(im)
            d.polygon([tuple(p) for p in truth[r[0]]["corners"]], outline=(0, 200, 0), width=8)
            if r[5]: d.polygon(r[5], outline=(230, 0, 0), width=8)
            d.rectangle([0, 0, W, 70], fill=(0, 0, 0)); d.text((16, 14), f"{r[0]}  IoU {r[4]:.2f}", fill=(255, 255, 255), font=font(40))
            tiles.append(im.resize((300, 400)))
        sheet = Image.new("RGB", (300 * len(tiles), 400), (255, 255, 255))
        for i, t in enumerate(tiles): sheet.paste(t, (300 * i, 0))
        sheet.save(os.path.join(out, "failures.jpg"), quality=85)


def font(n):
    for p in ["/System/Library/Fonts/Supplemental/Arial.ttf", "/System/Library/Fonts/Helvetica.ttc"]:
        if os.path.exists(p): return ImageFont.truetype(p, n)
    return ImageFont.load_default()


def grid(photos, filtered, names, out):
    """Before/after grid: one row per photo; the photo, then each filter."""
    cols = ["before", "original", "auto", "bw", "grayscale", "boost"]
    labels = ["Photo", "Original", "Auto", "B&W", "Grayscale", "Colour boost"]
    tw, th = 300, 400
    g = Image.new("RGB", (tw * len(cols), (th + 40) * len(names)), (255, 255, 255))
    d = ImageDraw.Draw(g)
    for r, n in enumerate(names):
        for c, col in enumerate(cols):
            p = os.path.join(photos, n + ".jpg") if col == "before" else os.path.join(filtered, f"{n}-{col}.jpg")
            im = Image.open(p).convert("RGB"); im.thumbnail((tw - 8, th - 8))
            g.paste(im, (c * tw + (tw - im.width) // 2, r * (th + 40) + 40 + (th - im.height) // 2))
            d.text((c * tw + 8, r * (th + 40) + 8), f"{n if c == 0 else labels[c]}", fill=(0, 0, 0), font=font(20))
    g.save(out, quality=85)


if __name__ == "__main__":
    if sys.argv[1] == "grid":
        grid(sys.argv[2], sys.argv[3], sys.argv[5].split(","), sys.argv[4])
    else:
        main(*sys.argv[1:4])
