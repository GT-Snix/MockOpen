# MockOpen

A light, ad-free Android app for reading, marking up and making PDFs.

## Pages and marks

**Mark**:
Anything the user adds on top of a page: ink, a highlighter stroke, text, a box, a shape, a form mark, a cover, a signature or initials.
_Avoid_: Annot, annotation (when meaning what the user drew), drawing

**Text mark**:
A highlight, underline or strike-out made by dragging across the PDF's own words with Mark text. It follows the lines of text, unlike the Highlight pen, which is freehand.
_Avoid_: markup (in the UI), annotation

**Crop**:
Hiding the outside of a page by moving its crop box. Trim margins is a crop to the page's printed part. Nothing is deleted from the file.
_Avoid_: cut, trim (for a crop the user frames by hand)

**Shape**:
A line, arrow, oval, cloud or polygon drawn on a page. Form marks (tick, cross, dot, rounded box) are shapes too, made with the Marks tool.
_Avoid_: stamp (a stamp is a picture), figure

**Comment**:
A note left on a page with Comment, shown as a small speech bubble, with a thread of answers and optional voice clips. Saved as a real PDF comment.
_Avoid_: sticky note (in the UI), note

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

## Files

**Document**:
One PDF open in MockOpen: its pages in their current order, the user's **Marks**, what can be undone, and whether there are changes not yet saved. There is at most one at a time; opening another file closes it.
_Avoid_: file (when meaning what is open), editor

**Form field**:
A part of a PDF the file itself marks as fillable: a text box, a check box, a radio button or a list. Its value is stored in the file, unlike a **Mark**.
_Avoid_: input, widget (a widget is one place a field shows on a page)

**Digital ID**:
A private key and its certificate, kept in Android's key store, that makes **Digital signatures**. Made on the phone or imported from a .p12 / .pfx file.
_Avoid_: certificate (that is only the public half), key

**Digital signature**:
A cryptographic signature over the file's bytes that anyone can check, shown as a box with the signer's name. Different from a drawn **Signature**, which is a mark.
_Avoid_: e-signature, certified signature

**Edit text**:
Changing a line of the PDF's own text: its glyphs are taken out of the page and the new words added as a text box on the same baseline.
_Avoid_: replace (Find and replace is for text files), retype

**Find form fields**:
Turning a flat form's blanks (lines, empty boxes, small squares) into **Form fields**, found in the page's picture and named after the words beside them.
_Avoid_: detect, auto-form, OCR (no text is read from pictures)

**Form answers**:
What the user has typed into text **Form fields**, remembered on the phone and offered again in fields with the same name.
_Avoid_: autofill (that is Android's own service), history

**Library**:
Everything MockOpen knows about where files are and how to reach them again: **Recent**, the **Copies**, and access to the files the user opened or saved.
_Avoid_: storage, file manager, Folio files

**Recent**:
The files opened lately, newest first, as Home lists them. Removing an entry never deletes the file.
_Avoid_: history

**Copy**:
A file MockOpen keeps in Documents/MockOpen because it can't keep access to the file it was opened from, such as a PDF shared from WhatsApp. Listed under "MockOpen files", reused when the same file is opened again, and deleted only by the user.
_Avoid_: cache, FolioFiles, private copy (the kind earlier versions kept inside the app)

**Original**:
The file Save writes over: the file that was opened, or its **Copy**. Save never leaves it half-written; if it can't be replaced, it stays as it was and MockOpen offers Save as.

## Scanning

**Scan**:
Pages photographed with the phone's camera app, each with its **Corners** and **Filter**, saved together as one PDF in Documents/MockOpen. Lives until it's saved or discarded; its photos are temporary.
_Avoid_: capture, scan session (in the UI)

**Corners**:
The four points of a photo that become the corners of the straightened page. MockOpen suggests them; the user drags them. The suggestion is a starting point, not a promise.
_Avoid_: crop (a crop is a rectangle), detection (the user sees only corners)

**Filter**:
How a scanned page looks: Original, Auto, Grayscale, Whiteboard or B&W. Shadow removal is separate and applies under any filter.
_Avoid_: effect, mode

## Text files

**Text file**:
Any file MockOpen opens in its editor: plain text, code, Markdown or CSV. It is saved back as it came (same encoding and line endings), never as a PDF unless the user asks for one.
_Avoid_: note (a Markdown note is one kind of text file), document (a document here is a PDF)

**Save as PDF**:
Writes a text file, a Markdown preview, a Word document, or a CSV's or spreadsheet sheet's cells as a new PDF in Documents/MockOpen. The file itself doesn't change.
_Avoid_: export (in the UI, except the grid bars' "Export", which does the same), convert

**Word document**:
A .docx file. MockOpen edits it paragraph by paragraph; paragraphs it doesn't change are written back exactly as they were.
_Avoid_: doc (that is the older format), Google Doc (Google Docs downloads as .docx)

**Spreadsheet**:
An Excel .xlsx workbook: sheets of cells, some holding formulas. MockOpen saves only the cells that changed. A CSV is a text file shown in the same kind of grid.
_Avoid_: workbook (in the UI), Excel file, sheet (a sheet is one tab of a spreadsheet)

**Formula**:
What a cell works out, typed after "=" on the fx line. MockOpen works out the common functions; the rest keep the value Excel saved.
_Avoid_: function (a function is one part of a formula, like SUM)

**Older Word file**:
A .doc file (Word 97 to 2003). MockOpen shows only its text, read-only.
_Avoid_: legacy document

## Presentations

**Presentation**:
A PowerPoint .pptx or .ppsx file: a set of slides. MockOpen shows, presents and exports it, but doesn't edit it.
_Avoid_: deck (in the UI), PowerPoint (that is the app), slideshow

**Slide**:
One page of a presentation. A hidden slide is shown in MockOpen with "(hidden)" but skipped when presenting and exporting.
_Avoid_: page (a page belongs to a PDF)

**Present**:
Playing the slides full screen, one at a time, tapping to move on.
_Avoid_: slideshow, play, presentation mode

**Speaker notes**:
The text written under a slide for whoever is presenting it. It shows under the slide in MockOpen and never on the slide itself.
_Avoid_: notes (alone), comments
