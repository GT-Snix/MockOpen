#!/usr/bin/env python3
"""Spike fixtures (throwaway branch only). Writes spike_b.pdf and spike_d.pdf.

spike_b.pdf: one annotation per page, magenta, at [200 300 400 500]. Every combination of
  subtype (Square, Ink, FreeText, Highlight, Stamp) x appearance stream (yes/no) x flags.
  A black 40x40 square at [20 20 60 60] proves the page itself rendered.
spike_d.pdf: rotation and box combinations for page-size checks.
"""
import json
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "baseline"))
from make_fixtures import Pdf, page_content  # noqa: E402

SUBTYPES = ["Square", "Ink", "FreeText", "Highlight", "Stamp"]
FLAGS = [("none", 0), ("Print", 4), ("Hidden", 2), ("NoView", 32), ("Print+Hidden", 6), ("Print+NoView", 36)]
RECT = (200, 300, 400, 500)


def spike_b(path):
    pdf = Pdf()
    font = pdf.add("<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>")
    pages_num = pdf.reserve()
    kids, index = [], []
    x0, y0, x1, y1 = RECT
    for sub in SUBTYPES:
        for has_ap in (True, False):
            for fname, f in FLAGS:
                label = f"{sub} ap={'yes' if has_ap else 'no'} flags={fname}"
                content = pdf.stream(f"0 0 0 rg 20 20 40 40 re f BT /F1 14 Tf 80 30 Td ({label}) Tj ET")
                a = f"/Type /Annot /Subtype /{sub} /Rect [{x0} {y0} {x1} {y1}] /F {f} /C [1 0 1]"
                if sub == "Square":
                    a += " /BS << /W 12 >> /IC [1 0 1]"
                elif sub == "Ink":
                    a += f" /BS << /W 12 >> /InkList [[{x0+10} {y0+10} {x1-10} {y1-10} {x1-10} {y0+10}]]"
                elif sub == "FreeText":
                    a += " /DA (/Helv 40 Tf 1 0 1 rg) /Contents (MMMM MMMM MMMM)"
                    a += " /DR << /Font << /Helv " + f"{font} 0 R >> >>"
                elif sub == "Highlight":
                    a += f" /QuadPoints [{x0} {y1} {x1} {y1} {x0} {y0} {x1} {y0}]"
                elif sub == "Stamp":
                    a += " /Name /Draft"
                if has_ap:
                    ap = pdf.stream(
                        "1 0 1 rg 0 0 200 200 re f",
                        f"/Type /XObject /Subtype /Form /BBox [0 0 200 200] ",
                    )
                    a += f" /AP << /N {ap} 0 R >>"
                annot = pdf.add("<<" + a + " >>")
                kids.append(pdf.add(
                    f"<< /Type /Page /Parent {pages_num} 0 R /MediaBox [0 0 612 792] "
                    f"/Resources << /Font << /F1 {font} 0 R >> >> /Contents {content} 0 R /Annots [{annot} 0 R] >>"
                ))
                index.append({"page": len(kids), "subtype": sub, "ap": has_ap, "flags": fname})
    pdf.set(pages_num, "<< /Type /Pages /Kids [%s] /Count %d >>" % (" ".join(f"{k} 0 R" for k in kids), len(kids)))
    pdf.write(path, pdf.add(f"<< /Type /Catalog /Pages {pages_num} 0 R >>"))
    return index


ROTATIONS = [0, 90, 180, 270, -90, 450]
BOXES = [
    ("plain", (0, 0, 612, 792), None),
    ("crop-inset", (0, 0, 612, 792), (40, 60, 552, 732)),
    ("crop-outside", (0, 0, 612, 792), (-50, 100, 500, 900)),
    ("media-offset", (100, 100, 712, 892), None),
]


def spike_d(path):
    pdf = Pdf()
    font = pdf.add("<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>")
    pages_num = pdf.reserve()
    kids, index = [], []
    for bname, media, crop in BOXES:
        for rot in ROTATIONS:
            mx, my, mx1, my1 = media
            # pattern drawn relative to the MediaBox origin so the offset case shows the same picture
            body = f"q 1 0 0 1 {mx} {my} cm\n" + page_content(f"{bname} rot {rot}", 612, 792) + "\nQ"
            content = pdf.stream(body)
            d = f"<< /Type /Page /Parent {pages_num} 0 R /MediaBox [{mx} {my} {mx1} {my1}] /Rotate {rot}"
            if crop:
                d += " /CropBox [%s]" % " ".join(map(str, crop))
            d += f" /Resources << /Font << /F1 {font} 0 R >> >> /Contents {content} 0 R >>"
            kids.append(pdf.add(d))
            index.append({"page": len(kids), "box": bname, "rotate": rot, "media": media, "crop": crop})
    pdf.set(pages_num, "<< /Type /Pages /Kids [%s] /Count %d >>" % (" ".join(f"{k} 0 R" for k in kids), len(kids)))
    pdf.write(path, pdf.add(f"<< /Type /Catalog /Pages {pages_num} 0 R >>"))
    return index


if __name__ == "__main__":
    out = Path(sys.argv[1])
    out.mkdir(parents=True, exist_ok=True)
    json.dump(spike_b(out / "spike_b.pdf"), open(out / "spike_b.json", "w"), indent=1)
    json.dump(spike_d(out / "spike_d.pdf"), open(out / "spike_d.json", "w"), indent=1)
    print("written to", out)
