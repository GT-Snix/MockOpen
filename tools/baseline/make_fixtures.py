#!/usr/bin/env python3
"""Writes Folio's baseline test PDFs into testdata/ using only the standard library.

Every page is deliberately lopsided (coloured corner squares, a big F, a grid,
labels) so a wrong rotation, flip or crop is obvious in a rendered image.
Output is byte-for-byte identical on every run: no timestamps, fixed seed.

    python3 tools/baseline/make_fixtures.py [outdir]
"""
import random
import sys
import zlib
from pathlib import Path

SEED = 20261206
LETTER = (612, 792)


class Pdf:
    def __init__(self):
        self.objs = []  # bytes per object, index = number - 1

    def add(self, body):
        self.objs.append(body if isinstance(body, bytes) else body.encode("latin-1"))
        return len(self.objs)

    def reserve(self):
        self.objs.append(None)
        return len(self.objs)

    def set(self, num, body):
        self.objs[num - 1] = body if isinstance(body, bytes) else body.encode("latin-1")

    def stream(self, data, extra=""):
        if isinstance(data, str):
            data = data.encode("latin-1")
        return self.add(b"<< /Length %d %s>>\nstream\n" % (len(data), extra.encode()) + data + b"\nendstream")

    def write(self, path, root):
        out = bytearray(b"%PDF-1.7\n%\xe2\xe3\xcf\xd3\n")
        offsets = []
        for i, body in enumerate(self.objs, 1):
            offsets.append(len(out))
            out += b"%d 0 obj\n" % i + body + b"\nendobj\n"
        xref = len(out)
        out += b"xref\n0 %d\n0000000000 65535 f \n" % (len(self.objs) + 1)
        for o in offsets:
            out += b"%010d 00000 n \n" % o
        out += b"trailer\n<< /Size %d /Root %d 0 R >>\nstartxref\n%d\n%%%%EOF\n" % (len(self.objs) + 1, root, xref)
        Path(path).write_bytes(bytes(out))


def esc(s):
    return s.replace("\\", "\\\\").replace("(", "\\(").replace(")", "\\)")


def page_content(label, w, h, extra=""):
    """Asymmetric test pattern in PDF user space."""
    c = []
    # light grid every 72pt with numbered ticks along the bottom and left
    c.append("0.85 0.85 0.85 RG 0.5 w")
    for x in range(0, w + 1, 72):
        c.append(f"{x} 0 m {x} {h} l S")
    for y in range(0, h + 1, 72):
        c.append(f"0 {y} m {w} {y} l S")
    # corner squares: red top-left, green top-right, blue bottom-left, nothing bottom-right
    c.append(f"1 0 0 rg 0 {h - 60} 60 60 re f")
    c.append(f"0 0.6 0 rg {w - 60} {h - 60} 60 60 re f")
    c.append("0 0 1 rg 0 0 60 60 re f")
    # a big F: tells up from down and left from right
    c.append("0.2 0.2 0.2 rg")
    c.append(f"150 250 40 300 re f 190 510 160 40 re f 190 400 110 40 re f")
    # text, so search and copy have something to find
    c.append("0 0 0 rg BT /F1 28 Tf 150 620 Td (" + esc(label) + ") Tj ET")
    c.append("BT /F1 14 Tf 150 200 Td (The quick brown fox jumps over the lazy dog.) Tj ET")
    c.append("BT /F1 14 Tf 150 180 Td (Folio baseline fixture. Top left is red.) Tj ET")
    for i, x in enumerate(range(0, w + 1, 72)):
        c.append(f"BT /F1 9 Tf {x + 2} 64 Td ({i}) Tj ET")
    c.append(extra)
    return "\n".join(c)


def simple_pdf(path, pages, rotate=None, crop=None, media=LETTER):
    pdf = Pdf()
    font = pdf.add("<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>")
    pages_num = pdf.reserve()
    kids = []
    for label in pages:
        content = pdf.stream(page_content(label, *media))
        d = f"<< /Type /Page /Parent {pages_num} 0 R /MediaBox [0 0 {media[0]} {media[1]}]"
        if crop:
            d += " /CropBox [%s]" % " ".join(str(v) for v in crop)
        if rotate is not None:
            d += f" /Rotate {rotate}"
        d += f" /Resources << /Font << /F1 {font} 0 R >> >> /Contents {content} 0 R >>"
        kids.append(pdf.add(d))
    pdf.set(pages_num, "<< /Type /Pages /Kids [%s] /Count %d >>" % (" ".join(f"{k} 0 R" for k in kids), len(kids)))
    root = pdf.add(f"<< /Type /Catalog /Pages {pages_num} 0 R >>")
    pdf.write(path, root)


def noise_image(rng, w, h):
    """Smooth colour gradient plus seeded noise: compresses to roughly 100-150 KB."""
    r0, g0, b0 = rng.randrange(256), rng.randrange(256), rng.randrange(256)
    rows = bytearray()
    for y in range(h):
        for x in range(w):
            n = rng.randrange(48)
            rows += bytes(((r0 + x // 2 + n) & 255, (g0 + y // 2 + n) & 255, (b0 + (x + y) // 4 + n) & 255))
    return zlib.compress(bytes(rows), 9)


def big_pdf(path, count=200):
    rng = random.Random(SEED)
    pdf = Pdf()
    font = pdf.add("<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>")
    pages_num = pdf.reserve()
    kids = []
    iw, ih = 320, 240
    for i in range(1, count + 1):
        img = pdf.stream(
            noise_image(rng, iw, ih),
            f"/Type /XObject /Subtype /Image /Width {iw} /Height {ih} /ColorSpace /DeviceRGB "
            f"/BitsPerComponent 8 /Filter /FlateDecode ",
        )
        extra = f"q 360 0 0 270 126 260 cm /Im1 Do Q"
        content = pdf.stream(page_content(f"Page {i} of {count}", *LETTER, extra))
        kids.append(pdf.add(
            f"<< /Type /Page /Parent {pages_num} 0 R /MediaBox [0 0 612 792] "
            f"/Resources << /Font << /F1 {font} 0 R >> /XObject << /Im1 {img} 0 R >> >> "
            f"/Contents {content} 0 R >>"
        ))
    pdf.set(pages_num, "<< /Type /Pages /Kids [%s] /Count %d >>" % (" ".join(f"{k} 0 R" for k in kids), len(kids)))
    root = pdf.add(f"<< /Type /Catalog /Pages {pages_num} 0 R >>")
    pdf.write(path, root)


def main():
    out = Path(sys.argv[1] if len(sys.argv) > 1 else Path(__file__).resolve().parents[2] / "testdata")
    out.mkdir(parents=True, exist_ok=True)
    two = ["plain p1", "plain p2"]
    simple_pdf(out / "plain.pdf", two)
    simple_pdf(out / "rotate90.pdf", ["rotate90 p1", "rotate90 p2"], rotate=90)
    simple_pdf(out / "cropbox.pdf", ["cropbox p1", "cropbox p2"], crop=(40, 60, 552, 732))
    simple_pdf(out / "marks.pdf", ["marks p1", "marks p2"])
    simple_pdf(out / "rotated-marks.pdf", ["rotated-marks p1", "rotated-marks p2"], rotate=90)
    big_pdf(out / "big200.pdf")
    for p in sorted(out.glob("*.pdf")):
        print(f"{p.name:20} {p.stat().st_size:>10,} bytes")


if __name__ == "__main__":
    main()
