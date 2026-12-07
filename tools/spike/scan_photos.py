#!/usr/bin/env python3
"""Spike G test photos: 20 rendered phone photos of a document, with the true page corners.

Needs numpy and Pillow (python3 -m venv v && v/bin/pip install numpy pillow).
Usage: scan_photos.py <outdir> [seed]    writes g01-....jpg ... g20-....jpg and truth.json
  seed 1000 (default) is the test set the detector was tuned on; any other seed gives a held-out set with
  the same situations but different page positions, angles, text, clutter and noise.

These are synthetic: a rendered A4 page (or receipt, or book) placed on a rendered desk with
perspective, lighting, shadow, curl, blur, noise and JPEG, so the true corners are known exactly.
They are not real camera photos. Deterministic (fixed seeds).
"""
import json, math, os, sys
import numpy as np
from PIL import Image, ImageDraw, ImageFilter

W, H = 1200, 1600  # portrait phone photo, 3:4


def page_image(w, h, rng, kind="a4"):
    """A document page as an RGB array: heading, text lines, a table. Off-white paper."""
    im = Image.new("RGB", (w, h), (247, 246, 241) if kind != "receipt" else (240, 240, 236))
    d = ImageDraw.Draw(im)
    m = int(w * 0.08)
    y = m
    if kind == "receipt":
        d.rectangle([m, y, w - m, y + h * 0.03], fill=(40, 40, 40)); y += int(h * 0.06)
        while y < h - m:
            lw = rng.uniform(0.3, 0.6) * (w - 2 * m)
            d.rectangle([m, y, m + lw, y + h * 0.008], fill=(70, 70, 70))
            d.rectangle([w - m - (w - 2 * m) * 0.18, y, w - m, y + h * 0.008], fill=(70, 70, 70))
            y += int(h * 0.022)
        return np.asarray(im, dtype=np.float32)
    d.rectangle([m, y, m + (w - 2 * m) * 0.55, y + h * 0.025], fill=(30, 30, 30)); y += int(h * 0.06)
    for para in range(3):
        for _ in range(int(rng.integers(4, 8))):
            lw = (w - 2 * m) * (rng.uniform(0.85, 1.0))
            d.rectangle([m, y, m + lw, y + h * 0.009], fill=(60, 60, 60)); y += int(h * 0.02)
        y += int(h * 0.025)
    ty = y; rows, cols = 5, 4
    for r in range(rows + 1):
        d.line([m, ty + r * h * 0.03, w - m, ty + r * h * 0.03], fill=(90, 90, 90), width=2)
    for c in range(cols + 1):
        x = m + c * (w - 2 * m) / cols
        d.line([x, ty, x, ty + rows * h * 0.03], fill=(90, 90, 90), width=2)
    y = ty + rows * h * 0.03 + h * 0.04
    while y < h - m:
        lw = (w - 2 * m) * rng.uniform(0.6, 1.0)
        d.rectangle([m, y, m + lw, y + h * 0.009], fill=(60, 60, 60)); y += int(h * 0.02)
    return np.asarray(im, dtype=np.float32)


def desk(kind, rng):
    yy, xx = np.mgrid[0:H, 0:W].astype(np.float32)
    grain = np.sin(xx * 0.02 + np.sin(yy * 0.004) * 6) * 0.5 + rng.normal(0, 1, (H, W)).astype(np.float32) * 0.3
    if kind == "white":
        base = np.array([228, 226, 222], np.float32); g = grain * 3
    elif kind == "dark":
        base = np.array([62, 48, 40], np.float32); g = grain * 6
    else:  # wood, mid
        base = np.array([150, 112, 78], np.float32); g = grain * 10
    img = base[None, None, :] + g[..., None]
    return img


def clutter(img, rng, keep_out):
    """Mug, pens, a phone and sticky notes around the page (not over [keep_out] polygon's centre)."""
    im = Image.fromarray(np.clip(img, 0, 255).astype(np.uint8))
    d = ImageDraw.Draw(im)
    cx, cy = np.mean(keep_out, axis=0)
    for _ in range(7):
        k = rng.integers(0, 4)
        x, y = rng.uniform(0, W), rng.uniform(0, H)
        if abs(x - cx) < W * 0.22 and abs(y - cy) < H * 0.22: continue
        if k == 0:
            r = rng.uniform(70, 120); d.ellipse([x - r, y - r, x + r, y + r], fill=tuple(int(v) for v in rng.integers(40, 220, 3)))
            d.ellipse([x - r * 0.75, y - r * 0.75, x + r * 0.75, y + r * 0.75], fill=(50, 30, 20))
        elif k == 1:
            a = rng.uniform(0, math.pi); L = rng.uniform(200, 380)
            d.line([x, y, x + L * math.cos(a), y + L * math.sin(a)], fill=tuple(int(v) for v in rng.integers(0, 255, 3)), width=14)
        elif k == 2:
            d.rounded_rectangle([x, y, x + 180, y + 360], 24, fill=(20, 20, 24))
        else:
            d.rectangle([x, y, x + 150, y + 150], fill=(250, 235, 120))
    return np.asarray(im, dtype=np.float32)


def homography(src, dst):
    A = []
    for (x, y), (u, v) in zip(src, dst):
        A.append([x, y, 1, 0, 0, 0, -u * x, -u * y, -u]); A.append([0, 0, 0, x, y, 1, -v * x, -v * y, -v])
    _, _, vt = np.linalg.svd(np.array(A))
    return vt[-1].reshape(3, 3) / vt[-1][-1]


def warp_onto(img, page, quad, curl=0.0, alpha_soft=1.2):
    """Draws [page] (h x w x 3) onto [img] so its corners land on [quad] (TL, TR, BR, BL), optional curl."""
    ph, pw = page.shape[:2]
    Hm = homography(quad, [(0, 0), (pw, 0), (pw, ph), (0, ph)])  # photo -> page
    yy, xx = np.mgrid[0:H, 0:W].astype(np.float64)
    pts = np.stack([xx, yy, np.ones_like(xx)], -1) @ Hm.T
    u = pts[..., 0] / pts[..., 2]; v = pts[..., 1] / pts[..., 2]
    if curl:
        # the bottom edge lifts and bows: content near the bottom is pulled, so the edge is curved
        t = np.clip(v / ph, 0, 1)
        v = v + curl * ph * np.sin(np.pi * np.clip(u / pw, 0, 1)) * t ** 4
    inside = (u >= 0) & (u < pw - 1) & (v >= 0) & (v < ph - 1)
    u0 = np.clip(np.floor(u).astype(int), 0, pw - 2); v0 = np.clip(np.floor(v).astype(int), 0, ph - 2)
    fu = (u - u0)[..., None]; fv = (v - v0)[..., None]
    s = (page[v0, u0] * (1 - fu) * (1 - fv) + page[v0, u0 + 1] * fu * (1 - fv) + page[v0 + 1, u0] * (1 - fu) * fv + page[v0 + 1, u0 + 1] * fu * fv)
    mask = Image.fromarray((inside * 255).astype(np.uint8)).filter(ImageFilter.GaussianBlur(alpha_soft))
    a = np.asarray(mask, np.float32)[..., None] / 255
    # soft drop shadow under the page
    sh = np.asarray(Image.fromarray((inside * 255).astype(np.uint8)).filter(ImageFilter.GaussianBlur(14)), np.float32)[..., None] / 255
    img = img * (1 - 0.35 * sh)
    return img * (1 - a) + s * a, inside


def shadow_band(img, rng):
    """A soft hand/phone shadow across the page."""
    m = Image.new("L", (W, H), 0); d = ImageDraw.Draw(m)
    x0 = rng.uniform(0.1, 0.4) * W
    d.polygon([(x0, -10), (x0 + W * 0.35, -10), (x0 + W * 0.75, H + 10), (x0 + W * 0.3, H + 10)], fill=255)
    a = np.asarray(m.filter(ImageFilter.GaussianBlur(60)), np.float32)[..., None] / 255
    return img * (1 - 0.5 * a)


def finger(img, corner, rng):
    """A thumb covering [corner] of the page, coming in from the nearest frame edge."""
    im = Image.fromarray(np.clip(img, 0, 255).astype(np.uint8)); d = ImageDraw.Draw(im)
    cx, cy = corner
    side = -1 if cx < W / 2 else 1
    skin = (int(rng.uniform(190, 215)), int(rng.uniform(140, 160)), int(rng.uniform(115, 130)))
    pts = [(cx - 70 * side, cy - 60), (W if side > 0 else 0, cy - 140), (W if side > 0 else 0, cy + 160), (cx - 60 * side, cy + 90)]
    d.polygon(pts, fill=skin)
    d.ellipse([cx - 95, cy - 70, cx + 95, cy + 100], fill=skin)
    d.ellipse([cx - 55 - 30 * side, cy - 40, cx + 35 - 30 * side, cy + 40], fill=(225, 185, 175))
    return np.asarray(im, np.float32)


def camera(img, rng, light_angle):
    yy, xx = np.mgrid[0:H, 0:W].astype(np.float32)
    grad = 1 + 0.12 * ((xx / W - 0.5) * math.cos(light_angle) + (yy / H - 0.5) * math.sin(light_angle))
    vign = 1 - 0.18 * (((xx / W - 0.5) ** 2 + (yy / H - 0.5) ** 2) / 0.5)
    img = img * (grad * vign)[..., None] + rng.normal(0, 3, img.shape)
    im = Image.fromarray(np.clip(img, 0, 255).astype(np.uint8)).filter(ImageFilter.GaussianBlur(0.9))
    return im


def quad_for(rng, scale, angle_deg, cx=0.5, cy=0.5, aspect=297 / 210, persp=0.06):
    h = H * scale; w = h / aspect
    pts = np.array([(-w / 2, -h / 2), (w / 2, -h / 2), (w / 2, h / 2), (-w / 2, h / 2)])
    # perspective: far (top) edge shorter
    pts[0, 0] *= 1 - persp; pts[1, 0] *= 1 - persp
    a = math.radians(angle_deg)
    R = np.array([[math.cos(a), -math.sin(a)], [math.sin(a), math.cos(a)]])
    pts = pts @ R.T + np.array([cx * W, cy * H])
    return [tuple(map(float, p)) for p in pts]


CASES = [
    # name, desk, scale, angle, extras
    ("white-desk", "white", 0.70, 3, {}),
    ("white-desk", "white", 0.62, -6, {"persp": 0.12}),
    ("dark-desk", "dark", 0.72, 2, {}),
    ("dark-desk", "dark", 0.60, 8, {"persp": 0.14}),
    ("cluttered-desk", "wood", 0.55, -4, {"clutter": True}),
    ("cluttered-desk", "white", 0.55, 5, {"clutter": True}),
    ("tilted-30", "wood", 0.55, 30, {}),
    ("tilted-30", "dark", 0.52, -30, {"persp": 0.1}),
    ("shadow", "wood", 0.70, 2, {"shadow": True}),
    ("shadow", "white", 0.68, -3, {"shadow": True}),
    ("curled", "dark", 0.66, 1, {"curl": 0.05}),
    ("curled", "wood", 0.64, -5, {"curl": 0.08}),
    ("partial", "wood", 0.82, 4, {"cx": 0.68, "cy": 0.58}),
    ("partial", "dark", 0.85, -3, {"cx": 0.40, "cy": 0.70}),
    ("book", "wood", 0.62, 2, {"book": True}),
    ("book", "dark", 0.58, -4, {"book": True}),
    ("receipt", "dark", 0.80, 3, {"receipt": True}),
    ("receipt", "wood", 0.75, -8, {"receipt": True}),
    ("finger", "wood", 0.68, 2, {"finger": 3}),
    ("finger", "dark", 0.66, -4, {"finger": 2}),
]


def main(out, seed=1000):
    os.makedirs(out, exist_ok=True)
    truth = []
    for i, (name, desk_kind, scale, angle, ex) in enumerate(CASES, 1):
        rng = np.random.default_rng(seed + i)
        if seed != 1000:  # held-out: move, turn and resize the page a little, differently each time
            scale = scale * rng.uniform(0.92, 1.06); angle = angle + rng.uniform(-6, 6)
            ex = dict(ex, cx=ex.get("cx", 0.5) + rng.uniform(-0.05, 0.05), cy=ex.get("cy", 0.5) + rng.uniform(-0.05, 0.05))
        img = desk(desk_kind, rng)
        aspect = 3.2 if ex.get("receipt") else 297 / 210
        quad = quad_for(rng, scale, angle, ex.get("cx", 0.5), ex.get("cy", 0.5), aspect, ex.get("persp", 0.06))
        if ex.get("clutter"): img = clutter(img, rng, quad)
        if ex.get("book"):
            # left page of the spread first, sharing the spine edge, mostly out of frame on the left
            TL, TR, BR, BL = [np.array(p) for p in quad]
            left = [tuple(TL - (TR - TL) * 1.02), tuple(TL), tuple(BL), tuple(BL - (BR - BL) * 1.02)]
            img, _ = warp_onto(img, page_image(840, 1188, rng), left)
        kind = "receipt" if ex.get("receipt") else "a4"
        page = page_image(560 if kind == "receipt" else 840, 1792 if kind == "receipt" else 1188, rng, kind)
        if ex.get("book"):
            # spine shading on the page's left edge
            g = np.linspace(0.55, 1, 120, dtype=np.float32)
            page[:, :120] *= g[None, :, None]
        img, _ = warp_onto(img, page, quad, curl=ex.get("curl", 0.0))
        if ex.get("shadow"): img = shadow_band(img, rng)
        if ex.get("finger"): img = finger(img, quad[ex["finger"]], rng)
        im = camera(img, rng, rng.uniform(0, 2 * math.pi))
        fn = f"g{i:02d}-{name}.jpg"
        im.save(os.path.join(out, fn), quality=85)
        truth.append({"file": fn, "case": name, "corners": quad,
                      "note": {"partial": "page runs out of the frame; truth is the full page",
                               "book": "truth is the right-hand page of the spread",
                               "curled": "truth is the flat corners; the bottom edge bows"}.get(name, "")})
    with open(os.path.join(out, "truth.json"), "w") as f: json.dump(truth, f, indent=1)


if __name__ == "__main__":
    main(sys.argv[1], int(sys.argv[2]) if len(sys.argv) > 2 else 1000)
