"""Spike G: compares detections with reference outlines judged correct by eye (real photos have no exact truth).
   scan_compare.py <reference.tsv> <results.tsv> [photo width height]
Both files are scan_harness output; the reference lists only photos whose outline was judged correct. Prints,
per reference photo, whether the new outline still overlaps it by 90% or more (IoU, clipped to the photo), and
lists photos that are not in the reference, to be judged by eye."""
import sys
import numpy as np
from PIL import Image, ImageDraw

ref_path, res_path = sys.argv[1:3]
W, H = (int(sys.argv[3]), int(sys.argv[4])) if len(sys.argv) > 4 else (3072, 4096)
K = 8  # compare on a 1/8 size grid


def rows(p):
    return {l.split("\t")[0]: l.rstrip("\n").split("\t") for l in open(p) if l.strip()}


def mask(r, w, h):
    m = Image.new("1", (w // K, h // K), 0)
    if r[3] != "none":
        c = [float(v) / K for v in r[3:11]]
        ImageDraw.Draw(m).polygon([(c[2 * i], c[2 * i + 1]) for i in range(4)], fill=1)
    return np.asarray(m)


ref, res = rows(ref_path), rows(res_path)
ok = 0
for name, r in ref.items():
    n = res.get(name)
    portrait = abs(float(r[4]) - float(r[8])) > abs(float(r[3]) - float(r[5])) if r[3] != "none" else True
    w, h = (W, H) if "landscape" not in name else (H, W)
    a, b = mask(r, max(W, H), max(W, H)), mask(n, max(W, H), max(W, H)) if n else None
    iou = 0.0 if b is None else (a & b).sum() / max(1, (a | b).sum())
    good = iou >= 0.90
    ok += good
    print(f"{name}\t{'same' if good else 'CHANGED'}\tIoU {iou:.3f}")
for name in res:
    if name not in ref:
        print(f"{name}\tjudge by eye\t{res[name][3] if res[name][3] == 'none' else 'outline'}")
print(f"still matching reference: {ok}/{len(ref)}")
