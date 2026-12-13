# Every file: the plan

Decided 13 Dec 2026 (see `ARTEFACT_NOTES.md`). MockOpen grows from a PDF app into one that opens almost
any document on the phone, with a scanner, and still has no internet permission.

## The rule for the engine

MockOpen's engine is its own, in Kotlin, using only what Android already has: zip and XML readers,
text layout, `PdfDocument` for writing PDFs, plus pdfbox, which MockOpen already uses. No Rust, no
large libraries. Target: the app stays **under 15 MB** (9.6 MB today; Artefact is 92 MB).

That works because most modern office files are zip folders of XML. A `.docx` is mostly
`word/document.xml`; a `.xlsx` is one XML file per sheet plus a shared list of texts; a `.pptx` is one
XML file per slide. Reading those is plain work, not magic. The old binary formats (`.doc`, `.xls`,
`.ppt` from before 2007) are the exception: they are hard to read, and Artefact only gets text out of
`.ppt` too.

Being honest about quality: our own engine will show ordinary documents well (text, headings, lists,
tables, pictures, simple charts as pictures). Complicated layouts, like text boxes floating over
pictures, columns, and SmartArt, will look simpler than in Word. Every viewer has a "Open with" button
for those.

## File types

| Kind | Files | Read | Edit | Save as | Order |
|---|---|---|---|---|---|
| Scans | camera | | crop, filters | PDF | 1 |
| Text and code | .txt .log .md .json .xml .html .css .js .ts .kt .java .py .c .cpp .h .rs .go .sh .yaml .toml .ini .sql and others | yes, with line numbers, colours for code, find and replace | yes, like a text editor; code is never run | same file, PDF | 2 |
| Markdown | .md | rendered or as text | as text, with a preview | .md, PDF | 2 |
| CSV | .csv .tsv | as a grid | cells, rows, columns | .csv, .xlsx, PDF | 2 |
| Word | .docx .docm .dotx .odt .rtf | paragraphs, headings, bold/italic, lists, tables, pictures, page breaks | paragraphs and their formatting | .docx, .odt, .rtf, .html, .md, .txt, PDF | 3 |
| Excel | .xlsx .xlsm .ods | grid, sheet tabs, frozen rows, number formats | values, common formulas (SUM, AVERAGE, MIN, MAX, COUNT, IF, ROUND, text joins and others), rows and columns | .xlsx, .csv, PDF | 4 |
| PowerPoint | .pptx .ppsx .odp | slides with their text, shapes and pictures; present full screen; speaker notes | not at first | .pptx (unchanged), PDF | 5 |
| Old Office | .doc .xls .ppt | text only, where it can be got out | no | .txt, PDF | later |
| Google Docs, Sheets, Slides | | see below | | | |

**Google Docs.** A Google Doc isn't a file on the phone, it lives in Google's servers, and MockOpen has
no internet. What does work: in Drive, "Download" or "Open with" saves it as .docx, .xlsx or .pptx,
and MockOpen opens those. A `.gdoc` shortcut file only holds a web link, so MockOpen will say that and
offer to open the link in the browser.

## PDF work taken from the notes (groups A, C, D, E, F)

- **A:** scanner (A1, A2, A3, A7), text to PDF (A5), combine up to 12 files of any kind (A6).
- **C:** highlight, underline and strike out by dragging across text; arrows, lines, ovals, clouds,
  polygons; comments with replies and a comment list; voice comments; opacity. Comments need marks
  saved as real PDF annotations, the v0.3 change already planned.
- **D:** ticks, crosses, dots, lines and boxes for flat forms; initials; a signature from a photo;
  remembered form words; digital-ID signatures (certificates) after the rest, since they are the
  largest piece; "find fields" on flat forms last.
- **E:** richer text boxes (font, size, bold, italic, colour, alignment, lists); crop and trim margins;
  editing a PDF's own existing text is the hardest item on this list and comes last, for simple PDFs
  first.
- **F:** PDF to plain text; PDF to Word (text and paragraphs, rough layout, like every other app's).

## Order

**Status 13 Dec 2026:** step 1 shipped in v0.5.0 (scanner, combine, the new Home, Files, Tools and Settings
from the user's designs). Text to PDF is left for step 2, where it comes with the text editor.
Step 2 shipped in v0.6.0: text, code, Markdown and CSV open and edit, from the code editor, README.md and
grid designs, and any of them can be saved as a PDF. "Open a file" takes every kind of file now. Kinds that
aren't supported yet get the doc_unknown or doc_old_format screen with Open with.
Step 3 shipped in v0.7.0: .docx opens and edits (paragraph-at-a-time editing with the design's format bar,
headings, lists, alignment, tables, pictures), saves with unchanged paragraphs written back untouched, and
saves as PDF; Create makes new .docx files; Combine takes .docx; old .doc shows its text (own compound-file
reader). Not yet: headers and footers, table structure editing, comments, track changes, .odt and .rtf.
Step 4 shipped in v0.8.0: .xlsx opens and edits from the spreadsheet design (cell name and fx line, column
letters and row numbers, sheet tabs with +, Find / Sort / Export / Save). Number formats, bold, fills and
widths are shown. A small formula engine works out about 40 functions when their inputs change, in
dependency order, across sheets; unknown functions keep Excel's saved value. Saving rewrites only changed
cells, drops the calculation chain and asks Excel to recalculate on open. Export and Combine draw real
tables. Not yet: cell formatting, inserting rows and columns, merged cells, charts, .xls and .ods.
Step 5 shipped in v0.9.0: .pptx and .ppsx open view-only from the slides design (slide pager, speaker notes,
slide strip, Share / Export / Present). An own reader follows slide, layout, master and theme for positions,
text styles, colours, fills and backgrounds; an own renderer draws text, about 30 preset shapes and custom
paths, pictures with cropping, tables, groups, SmartArt's saved drawing and simple charts. Present is full
screen and landscape, skips hidden slides, and tap left / right moves. Export and Combine make a page per
slide (hidden ones left out, as PowerPoint does). Checked against my generated deck and 24 public sample
decks from the Apache POI tests (20 drawn, 4 cut-off files say they are damaged). Not yet: editing, animations, transitions, media, chart axes and legends,
effects, .ppt and .odp.
Step 6 goes out in parts. v0.10.0: group F, PDF to plain text and PDF to Word (F4, F5 for Word). pdfbox's
own paragraph split, runs with size, bold and italic, headings from size against the body size, broken words
rejoined, ligatures expanded, page breaks kept, textless pages as pictures. Excel, PowerPoint and RTF
output aren't planned: a PDF has no cells or slides to find. v0.11.0: C2 shapes (line, arrow, oval, cloud,
polygon), C5 opacity for pen, boxes and shapes, D2 form marks (tick, cross, dot, rounded box), D4 initials. One
Shape mark, drawn from shared polylines on screen and in the PDF. v0.12.0: C1, Mark text (highlight,
underline, strike out) by dragging across the page's text, picked from character boxes in the file's own
order so a drag stays in its column. v0.13.0: E2, text boxes with font (sans, serif, mono, all from the
phone's own font files so screen and PDF match), bold, italic, alignment and bullet lists; E3, crop and trim
margins, by moving the crop box in a new source so undo works and marks move with the page. v0.14.0: C3, C4, C6, comments with answers, voice comments and your name on them, saved as real annotations; other apps' annotations read as marks and kept as they were unless changed. v0.15.0: D5, signature from a photo (shadows evened out, the ink framed and traced into an outline); D8, form answers remembered on the phone and suggested in fields of the same name; D7, Find form fields, which finds lines, boxes and squares in the page's picture, names them from the nearby words, and adds real fields in a copy of the file. v0.16.0: D6, digital signatures: IDs made in or imported into Android's key store, CMS written and checked by MockOpen itself (no BouncyCastle, a small DER reader and writer instead), signed as an incremental update with a visible box, and every signature checked when a file opens. v0.17.0: E1, edit the PDF's own text a line at a time: glyphs read with their operators from the content stream, a line's glyphs taken out of a whole-file copy with TJ gaps of the same width so nothing else moves, and the new words put back as a text box in the closest font; text inside form XObjects is covered instead. Step 6 is done.

**Step 7, closing the gaps (from 13 Dec 2026, user: "begin the work"):** what the file table and the screens
list above promise and nothing has built yet, each part its own release:
v0.18.0, the Save as sheet (screen 8) with the missing formats: Word to .odt, .rtf, .html, .md and .txt; CSV
to .xlsx; Excel to .csv; Markdown to .html; the PDF's exports in the same sheet. v0.19.0, Quick Preview for every kind (screen 9). v0.20.0, rows and columns in Excel. Next: opening .odt, .rtf, .ods and .odp; old .xls and .ppt as text;
.gdoc shortcuts. (Was: C3, comments, after
marks become real PDF annotations).

1. **Scanner**: camera pages, corner drag with an auto suggestion, filters Original / Auto colour /
   Grayscale / Whiteboard / Black and white, each with shadow removal; save as PDF or insert into a PDF.
   Also text to PDF and combining files.
2. **Text, code, Markdown, CSV**: one text engine, one editor.
3. **Word**: read, then edit, then save in every format.
4. **Excel**: grid, then formulas.
5. **PowerPoint**: slides, present, export.
6. **PDF groups C, D, E, F**, in parallel with 3 to 5 where they are independent.

Each step ships as its own release, tested on the emulator and the phone, like v0.4.

## Screens the new UI needs

For the design, every screen this plan adds or changes:

1. **Home**: open any file, scan, create (blank PDF, text, combine, photos); recent files of every kind,
   each with its kind shown.
2. **Scanner**: the list of pages taken (add, retake, delete, reorder), corner drag on one page, the
   filter strip, name and save.
3. **PDF viewer**: as today, plus the new mark tools (C), form marks and initials (D), text box styling
   (E), comment list and replies.
4. **Text and code editor**: line numbers, find and replace, undo, save; a preview toggle for Markdown
   and HTML.
5. **Grid** (CSV and Excel): cells, a formula bar, sheet tabs, row and column headers.
6. **Word viewer and editor**: the pages, a formatting bar while editing (bold, italic, heading, list,
   alignment).
7. **Slides**: slide list and one slide, present mode, speaker notes.
8. **Save as / Export**: one sheet that lists the formats each kind can be saved as.
9. **Quick Preview**: the floating card for every kind, not only PDF.
