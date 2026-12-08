# MockOpen

A light, ad-free Android app for reading, marking up and making PDFs.

## Pages and marks

**Mark**:
Anything the user adds on top of a page: ink, a highlighter stroke, text, a box, a cover or a signature.
_Avoid_: Annot, annotation (when meaning what the user drew), drawing

**Annotation**:
The form a **Mark** takes when it is stored inside a PDF file. Only used when talking about the file format.
_Avoid_: Mark (when meaning the stored PDF object)

## Rotation and space

**Built-in rotation**:
The rotation a PDF file itself asks for when showing a page.
_Avoid_: /Rotate, original rotation, PDF rotation

**Applied rotation**:
The rotation the user adds to a page in MockOpen, on top of its **Built-in rotation**; it becomes part of the file only when saved.
_Avoid_: MockOpen rotation, extra rotation, rot

**Mark space**:
The page as displayed with its **Built-in rotation** and without its **Applied rotation**. Every **Mark** is positioned in mark space.
_Avoid_: normalised space, page coordinates

**Screen space**:
The page as the user sees it on the phone, with both rotations shown.

**PDF user space**:
The page as the PDF file describes it: unrotated, measured from the corner of its visible area.
_Avoid_: page space, PDF coordinates
