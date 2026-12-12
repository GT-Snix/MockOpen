#!/usr/bin/env python3
"""Writes form.pdf, a one-page AcroForm with a text field, a checkbox, a two-button radio group and a
dropdown, each with appearance streams, into the given directory. Used by the v0.4 device tests
(app/src/androidTest/assets). First written for spike F.

    python3 tools/fixtures/forms.py outdir
"""
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "baseline"))
from make_fixtures import Pdf  # noqa: E402


def box_ap(pdf, w, h, body, res="<< >>"):
    return pdf.stream(body, f"/Type /XObject /Subtype /Form /BBox [0 0 {w} {h}] /Resources {res} ")


def main():
    out = Path(sys.argv[1]); out.mkdir(parents=True, exist_ok=True)
    pdf = Pdf()
    helv = pdf.add("<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>")
    zadb = pdf.add("<< /Type /Font /Subtype /Type1 /BaseFont /ZapfDingbats >>")
    pages = pdf.reserve()
    page = pdf.reserve()
    blank = "0.6 G 0.5 0.5 %d %d re S"
    # text field
    t_ap = box_ap(pdf, 250, 24, blank % (249, 23))
    text = pdf.add(f"<< /Type /Annot /Subtype /Widget /FT /Tx /T (name) /V () /DA (/Helv 12 Tf 0 g) "
                   f"/Rect [150 600 400 624] /F 4 /P {page} 0 R /MK << /BC [0.6] >> /AP << /N {t_ap} 0 R >> >>")
    # checkbox
    # spike F's file left ZapfDingbats out of these resources, so the tick showed as "4"
    on = box_ap(pdf, 18, 18, (blank % (17, 17)) + " BT 0 g /ZaDb 14 Tf 3 4 Td (4) Tj ET", f"<< /Font << /ZaDb {zadb} 0 R >> >>")
    off = box_ap(pdf, 18, 18, blank % (17, 17))
    check = pdf.add(f"<< /Type /Annot /Subtype /Widget /FT /Btn /T (agree) /V /Off /AS /Off /DA (/ZaDb 0 Tf 0 g) "
                    f"/Rect [150 550 168 568] /F 4 /P {page} 0 R /MK << /BC [0.6] /CA (4) >> "
                    f"/AP << /N << /Yes {on} 0 R /Off {off} 0 R >> >> >>")
    # radio group with two buttons, export values /small and /large
    radio = pdf.reserve()
    kids = []
    for i, val in enumerate(("small", "large")):
        r_on = box_ap(pdf, 18, 18, (blank % (17, 17)) + " 0 g 9 9 m 4 9 l 9 4 l 14 9 l 9 14 l f")
        r_off = box_ap(pdf, 18, 18, blank % (17, 17))
        kids.append(pdf.add(f"<< /Type /Annot /Subtype /Widget /Parent {radio} 0 R /AS /Off /F 4 /P {page} 0 R "
                            f"/Rect [{150 + i * 60} 500 {168 + i * 60} 518] /MK << /BC [0.6] >> "
                            f"/AP << /N << /{val} {r_on} 0 R /Off {r_off} 0 R >> >> >>"))
    pdf.set(radio, f"<< /FT /Btn /Ff 49152 /T (size) /V /Off /Kids [{kids[0]} 0 R {kids[1]} 0 R] >>")
    # dropdown
    c_ap = box_ap(pdf, 150, 22, blank % (149, 21))
    combo = pdf.add(f"<< /Type /Annot /Subtype /Widget /FT /Ch /Ff 131072 /T (colour) /Opt [(Red) (Green) (Blue)] "
                    f"/V () /DA (/Helv 12 Tf 0 g) /Rect [150 450 300 472] /F 4 /P {page} 0 R /MK << /BC [0.6] >> "
                    f"/AP << /N {c_ap} 0 R >> >>")
    labels = ("BT /F1 12 Tf 60 606 Td (Name) Tj ET BT /F1 12 Tf 60 555 Td (Agree) Tj ET "
              "BT /F1 12 Tf 60 505 Td (Size) Tj ET BT /F1 10 Tf 172 505 Td (small) Tj ET "
              "BT /F1 10 Tf 232 505 Td (large) Tj ET BT /F1 12 Tf 60 456 Td (Colour) Tj ET")
    content = pdf.stream("BT /F1 20 Tf 60 700 Td (Spike F form) Tj ET " + labels)
    annots = " ".join(f"{a} 0 R" for a in (text, check, kids[0], kids[1], combo))
    pdf.set(page, f"<< /Type /Page /Parent {pages} 0 R /MediaBox [0 0 612 792] /Resources << /Font << /F1 {helv} 0 R >> >> "
                  f"/Contents {content} 0 R /Annots [{annots}] >>")
    pdf.set(pages, f"<< /Type /Pages /Kids [{page} 0 R] /Count 1 >>")
    acro = pdf.add(f"<< /Fields [{text} 0 R {check} 0 R {radio} 0 R {combo} 0 R] "
                   f"/DR << /Font << /Helv {helv} 0 R /ZaDb {zadb} 0 R >> >> /DA (/Helv 0 Tf 0 g) >>")
    root = pdf.add(f"<< /Type /Catalog /Pages {pages} 0 R /AcroForm {acro} 0 R >>")
    pdf.write(out / "form.pdf", root)
    print(out / "form.pdf")


if __name__ == "__main__":
    main()
