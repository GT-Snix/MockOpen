# Artefact: what's in it, and what MockOpen could take

Notes from 13 Dec 2026, for deciding what goes into MockOpen before the new UI is designed.
Studied: Artefact's source (github.com/ArtefactApp/Artefact at e6367a5), all 1,419 of its English
interface texts, and version 3.0.0-beta.12 installed on the phone.

## Can we use their code?

Yes. Artefact is dual-licensed MIT or Apache-2.0, so we may copy, change and ship its code. In return we
must keep their copyright notice and licence text with whatever we take (a `NOTICE` file plus a line in
the app's About screen and the README). Some of their parts carry other licences: the Dancing Script
font is OFL, the text-recognition models are CC-BY-SA-4.0, and the Lucide icons are ISC. Each needs its
own credit if we take it.

What matters more than the licence is **what their code is made of**:

| Part | Size | Built with | Fits MockOpen? |
|---|---|---|---|
| The app (screens, notes, scanner screen, viewer UI) | about 50,000 lines | Kotlin + Jetpack Compose, same as MockOpen | Yes, piece by piece. Their screens assume their own view model and their glass look, so each piece gets reworked, not dropped in |
| The engine (PDF, Word, Excel, PowerPoint, photos, OCR) | about 226,000 lines plus patched libraries | Rust, joined to Kotlin through a native library | Only by adding a Rust toolchain to the build, and a much bigger app |

App size today: MockOpen 9.6 MB. Artefact for this phone (arm64): **92 MB**; the universal download is
330 MB. Most of that is the Rust engine, its fonts, and 12 MB of text-recognition models.

So, in short: Word, Excel and PowerPoint support means taking their Rust engine, and the app grows
roughly tenfold. Everything else can be taken as Kotlin and stays small.

## Feature list

Status: **Have** = MockOpen already does it. Size: **small** = under 1 MB added; **engine** = needs
Artefact's Rust engine (or a similar large library).

### A. Scan and create

| # | Feature | Status | Size | Notes |
|---|---|---|---|---|
| A1 | Scan with the camera: take pages one after another, retake, delete, name the file | No | small | Artefact uses the phone's own camera app for each shot, not a live camera screen. Simpler than my spike G and it works |
| A2 | Straighten a scan: drag four corners, with an Auto-detect button | No | small | Their auto-detect is a suggestion you correct, which is the fix spike G needed |
| A3 | Scan filters: Original, Auto colour, Grayscale, Whiteboard, Light text (black and white) | No | small | Spike G's filters (with shadow removal) can be redone in Kotlin |
| A4 | Photos to PDF | Have | | |
| A5 | Type or paste text into a new PDF | No | small | |
| A6 | Combine up to 12 files (PDFs and pictures) into one, drag to reorder | Partly | small | MockOpen inserts one PDF at a time |
| A7 | Insert pages from a scan | No | small | Comes with A1 |

### B. Reading

| # | Feature | Status | Size | Notes |
|---|---|---|---|---|
| B1 | Page thumbnails strip / grid | Partly | small | MockOpen has them only in Organize pages |
| B2 | Table of contents and your own bookmarks | No | small | Already planned for v0.2 |
| B3 | Go to page number, "back to page N" after a jump | No | small | v0.2 |
| B4 | Single page, continuous, or two pages side by side | Continuous only | small | |
| B5 | Night mode (dark pages) | No | small | |
| B6 | Reading mode: the page's text reflowed to fit the screen, bigger letters | No | small to medium | Only works on PDFs with real text |
| B7 | Read aloud with the phone's voice: speed, language, skip 15 s, keeps playing in the background | No | small | Uses Android's built-in text-to-speech |
| B8 | Select text by dragging, with copy and translate | No | small | v0.2 |
| B9 | Search shows "3 of 12" | Have | | |
| B10 | Keep the screen on while reading; keyboard shortcuts | No | small | |
| B11 | Attachments inside a PDF | No | small | |

### C. Marking up and comments

| # | Feature | Status | Size | Notes |
|---|---|---|---|---|
| C1 | Highlight, underline, strike out by dragging across the text | Highlight is freehand | small | Needs B8 first |
| C2 | Shapes: arrow, line, oval, cloud, polygon | Box only | small | |
| C3 | Sticky-note comments with replies, and a list of all comments | No | medium | Needs marks saved as real PDF annotations (v0.3) |
| C4 | Voice comments | No | small | Needs the microphone permission |
| C5 | Opacity and line thickness | Thickness only | small | |
| C6 | Your name on comments | No | small | Comes with C3 |
| C7 | Add a picture to a page (from photos or the camera) | No | small | |

### D. Fill and sign

| # | Feature | Status | Size | Notes |
|---|---|---|---|---|
| D1 | Fill PDF forms | Have | | |
| D2 | Quick marks on flat forms: tick, cross, dot, line, rounded box | No | small | Very useful on scanned forms |
| D3 | Drawn and typed signatures | Have | | |
| D4 | Initials, saved separately from the signature | No | small | |
| D5 | Signature from a photo of your signature | No | small | |
| D6 | Digital-ID signatures (.p12/.pfx certificates), create your own ID, check signatures in a PDF | No | medium to engine | Real legal signatures. Possible in Kotlin with pdfbox, but a big job to get right |
| D7 | Find fields: turns the blanks of a flat form into fillable fields | No | engine | |
| D8 | Remember words typed into forms and suggest them | No | small | |

### E. Editing

| # | Feature | Status | Size | Notes |
|---|---|---|---|---|
| E1 | Edit the PDF's own text (change words that are already there) | No | engine | The hardest PDF feature there is |
| E2 | Text boxes with font, size, bold/italic, colour, alignment, lists | Basic text only | small | |
| E3 | Crop pages / trim margins, with auto-detect | No | small | |

### F. Convert and protect

| # | Feature | Status | Size | Notes |
|---|---|---|---|---|
| F1 | Password: add, change, remove | Have | | |
| F2 | Compress | Have | | |
| F3 | Pages as JPEG/PNG | Have (JPEG) | | |
| F4 | PDF to plain text file | No | small | |
| F5 | PDF to Word, Excel, PowerPoint, RTF | No | engine | Results from PDF-to-Word conversions are rough in every app |

### G. Office files

| # | Feature | Status | Size | Notes |
|---|---|---|---|---|
| G1 | Open and read Word files (.docx .doc .odt .rtf .md .txt) | No | engine | Plain .txt and .md could be done small |
| G2 | Edit Word paragraphs: bold, italic, lists, headings, alignment; save as Word, ODT, RTF, HTML, Markdown, TXT or PDF | No | engine | |
| G3 | Excel: grid with frozen panes and sheet tabs, formulas that recalculate, insert rows/columns; save as Excel or CSV or PDF | No | engine | CSV alone could be done small |
| G4 | PowerPoint: slides, present full screen, speaker notes, export to PDF | No | engine | |

### H. Notes, lists, photos, voice ("the desk")

| # | Feature | Status | Size | Notes |
|---|---|---|---|---|
| H1 | Notes with bold and headings (Markdown underneath) | No | small | |
| H2 | To-do and shopping lists you tick, clear ticked items | No | small | |
| H3 | Photo notes (take or add a photo) | No | small | |
| H4 | Voice memos with a waveform | No | small | Microphone permission |
| H5 | Mind maps: six layouts, outline view, save as picture, PDF or OPML | No | medium | 2,200 lines in their app |
| H6 | Thought of the day; a "Today" greeting with what's left to do | No | small | |
| H7 | Pin, rename, filter the desk by kind (notes, lists, PDFs, pictures, audio), folders | No | small | |
| H8 | Home-screen widgets: to-do list, recent files, latest note | No | small | |

### I. Pictures

| # | Feature | Status | Size | Notes |
|---|---|---|---|---|
| I1 | Photo editor: exposure, contrast, highlights, shadows, whites, blacks, vibrance, saturation, clarity, sharpen, vignette | No | small to medium | Their maths is in Rust; it can be redone in Kotlin |
| I2 | Crop, straighten, rotate, mirror | No | small | |
| I3 | Draw, write text, blur or pixelate parts (hide faces, numbers) | No | small | |

### J. Files and Home

| # | Feature | Status | Size | Notes |
|---|---|---|---|---|
| J1 | Recent files | Have | | |
| J2 | Starred files | No | small | |
| J3 | "On device": list every PDF in folders you choose | No | small | |
| J4 | Search your files by name; sort by name or date; group by Today / This week / Earlier | No | small | |
| J5 | Rename, duplicate, delete, open with, print from the file list | Partly | small | |
| J6 | Tools tab: every tool in Read / Create / Edit / Convert groups, reorderable | No | small | A design question more than code |

### K. Whole app

| # | Feature | Status | Size | Notes |
|---|---|---|---|---|
| K1 | Quick Preview | Have | | Theirs also previews Word/Excel files and has "Save to Downloads" |
| K2 | Home-screen shortcuts | Have | | |
| K3 | Lock the app with fingerprint | No | small | |
| K4 | Text recognition (OCR) for scanned pages | No | about 12 MB | Breaks MockOpen's no-ML rule; decide separately |
| K5 | QR code scanner and maker | No | small | Not a document feature |
| K6 | Other languages (they ship ten) | No | small | |
| K7 | Welcome screens and What's new | No | small | |

### Not taking

- Liquid glass, the glass tuning screen, moving backdrops, the mascot: the user ruled these out.
- Web link previews: need internet; MockOpen has no internet permission, same as Artefact.

## My recommendation

1. **Take now, all small:** the scanner (A1, A2, A3, A7), text to PDF (A5), combine files (A6), quick
   marks and initials (D2, D4), night mode and page modes (B4, B5), read aloud (B7), go to page (B3),
   starred and on-device files with search (J2 to J5). These make MockOpen a complete PDF app without
   changing its size.
2. **Then the notes desk (H1 to H8)** if MockOpen should be your everyday notes app too. It is a second app
   inside the first, so the new UI needs to be designed around it from the start.
3. **Office files (G) last, and only as a deliberate choice:** it means Rust in the build and a 90 MB
   app. A middle road is TXT, Markdown and CSV only, which stays small.

## Decisions (13 Dec 2026)

- **Taking:** the scanner first, then groups A, C, D, E, F and G, plus more file types than Artefact
  opens (code and other text files as a plain editor). The plan is in `FILES_PLAN.md`.
- **Not taking for now:** B (reading), H (notes desk), I (pictures), J (files), K (whole app). Some of B
  is already on the roadmap as v0.2.
- **No copying of their engine.** MockOpen gets its own smaller one, in Kotlin, written after studying
  how theirs handles each format. Where a piece of their Kotlin app code is reused, it is credited as
  the licence asks.
