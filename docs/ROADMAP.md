# Roadmap notes

Decisions about later versions, recorded when they are made.

## Features from Artefact (reviewed 8 Dec 2026)

Every feature of Artefact (github.com/Chethan616/Artefact, formerly ClearPDF), sorted into
MockOpen's versions. **v0.4 is released (see its section); nothing else here is started.** Before any of it: spike G's fresh-photo scoring,
then the step (c) question round (`docs/REFACTOR_PLAN.md`).

**Verdicts:**
- **Must:** in that version.
- **Should:** in that version if time allows, otherwise the next one.
- **Later:** after v0.5.
- **Drop:** never.
- **ML:** needs machine learning, so it is skipped under the no-ML rule (`docs/MASTER_NOTE.md` 9.2).

**Hours** are rough estimates for building, testing on the emulator and the phone, and the doc
update, made before any design work. **Depends on** names the code that exists today (main,
`d9af4a5`) or the step or version that must land first.

Features MockOpen already has are not listed: drawn signature stamp, print, share, images to PDF,
blank pages, rotate, reorder, delete, duplicate, extract and insert pages, search.

Order of work: **v0.4 → Quick Preview → v0.2 → v0.5 (after spike G) → v0.3.**

### 1. v0.4: Forms, security, sharing

**Status (12 Dec 2026): released as 0.4.0** with every Must, plus flatten, export pages as images and
file info. Not done yet: typed signature, certificate signing (Later), merge in one step, crop pages.
Tests: `DocumentTest` (JVM) and `V04Test` (device, fixtures from `tools/fixtures/`).

| Feature | Verdict | Hours | Depends on |
|---|---|---|---|
| Fill form fields (text, checkbox, radio, dropdown) | Must | 16 | `PdfOps` (pdfbox; spike F PASS), the save path in `EditorVM`. Spike F's limit applies: standard-font fields take Latin-1 only |
| Flatten filled forms on save | Should | 3 | form filling; `PdfOps.export` |
| Open password-protected PDFs | Must | 8 | today `EditorVM.kt` refuses them ("can't open those yet"). PdfRenderer takes a password only from API 35, so on API 28 to 34 pdfbox decrypts to a private temp copy (spike F); `FolioFiles` rules for where copies live |
| Add or remove a password (AES-256) | Must | 6 | `PdfOps.export` (pdfbox `StandardProtectionPolicy`, spike F) |
| Compress (target size, grayscale) | Must | 12 | `PdfOps.export`; re-encoding images through pdfbox. Quality check against `testdata/` |
| Export pages as images | Should | 4 | `PdfSource.render`, `PageFrame` for page size |
| Typed signature (name in a script font) | Should | 4 | the signature stamp in `EditorVM` (`Signature`) and `Model` marks; font licence (OFL) |
| Certificate (digital-ID) signing and verifying | Later | 30 | pdfbox signing, Android Keystore, a certificate picker. No code yet |
| File info sheet (size, pages, producer, PDF version) | Should | 3 | `PdfSource`, pdfbox document info |
| Merge several PDFs in one step | Should | 3 | Organizer's "insert from another PDF" already does it page by page; this is a shortcut over it |
| Crop pages | Should | 6 | `PageFrame` (crop box maths stays there), Organizer |
| **Total** | | Must 42, Should 23, Later 30 | |

### 2. Quick Preview

**Status (12 Dec 2026): done** with both Musts and both Shoulds, plus pinned PDF apps on the card (from
Artefact's 10 Dec changes, below). Checked by `tools/baseline/recent_flow.sh` step 4.

A card that floats over WhatsApp, Gmail or a file manager when a PDF is opened from there, with
"Open in MockOpen" to continue in the full viewer.

| Feature | Verdict | Hours | Depends on |
|---|---|---|---|
| Floating preview card for VIEW intents (scrolling pages, close, open in app) | Must | 24 | a new translucent activity next to `MainActivity` (its VIEW intent filters move there); `PdfSource.render`; **step (c)'s Document module** so the preview and the viewer open a file the same way |
| "Open in MockOpen" keeps the file after the other app's access ends | Must | 4 | `FolioFiles.create` and `RecentCopies` (the copy is made before the grant can expire) |
| Blur the app behind the card (Android 12+) | Should | 2 | window flags only |
| Share and Print from the card | Should | 2 | `EditorVM.share`, print |
| **Total** | | Must 28, Should 4 | |

### 3. v0.2: Read properly

| Feature | Verdict | Hours | Depends on |
|---|---|---|---|
| Page thumbnails sheet | Must | 6 | `PdfSource.render` and `BitmapCache` |
| Contents (the PDF's outline) and bookmarks | Must | 8 | pdfbox outline reading; bookmarks stored like Recent in `EditorVM` |
| Follow links inside a PDF, and Back after a link | Must | 10 | pdfbox link annotations; `PageFrame` to map link boxes to the screen |
| Reopen at the last page | Must | 3 | Recent entries in `EditorVM` |
| Select and copy text by dragging, with a magnifier | Must | 20 | `PageText` boxes from `PdfOps.extractText`, `PageFrame`; the "text layer" refactor step |
| Search results list | Should | 4 | `PageText.find` |
| Reading/night mode for pages | Should | 4 | `PageView` drawing (colour filter on the rendered bitmap) |
| Two pages side by side | Later | 6 | `Viewer` layout, `Zoom` |
| Read aloud | Later | 8 | Android TextToSpeech (system service, not our ML); `PdfOps.extractText` |
| Translate selected text (hands it to another app) | Later | 2 | text selection; the app keeps no internet permission |
| **Total** | | Must 47, Should 8, Later 16 | |

### 4. v0.5: Scan and images (after spike G)

Starts only when spike G passes on the fresh photos.

| Feature | Verdict | Hours | Depends on |
|---|---|---|---|
| Camera scan to PDF: auto page outline, auto capture, corner drag, multi-page | Must | 16 | spike G (`spike/g-scan`: `scan.cpp`, `AutoCapture`, `CornerDrag`), redone on main with tests; `PdfOps.imagesToPdf` |
| Scan filters: black and white, grayscale | Must | 4 | scan pipeline; no ML (plain thresholds) |
| Open images as images (JPEG, PNG, WebP, HEIC) | Should | 8 | step (d): the container seam with an image adapter |
| Crop and rotate a picture | Should | 8 | image adapter; `PageFrame`-style maths kept in one place |
| Draw and add text on a picture | Should | 6 | the existing marks (`Model`, `PageView`) over the image adapter |
| Photo adjustments (exposure, contrast, highlights, shadows, saturation) | Later | 20 | `ColorMatrix`, AGSL shaders from API 33 |
| **Total** | | Must 20, Should 22, Later 20 | |

### 5. v0.3: Mark up properly

| Feature | Verdict | Hours | Depends on |
|---|---|---|---|
| Marks saved as real PDF annotations, editable after reopening; flatten on export | Must | 40 | step (d)'s annotation module; spikes A and B; `Model`, `PdfOps.export`; Quick Look baseline (`docs/KNOWN_ISSUES.md`) |
| Highlight, underline, strike out from a text selection | Must | 10 | v0.2 text selection; annotations above |
| Shapes: line, arrow, oval | Should | 8 | `Model` marks, `PageView` drawing |
| Sticky notes and a list of comments | Should | 8 | annotations above |
| Fonts for Indian scripts and CJK in the text tool (today they save as "?") | Should | 6 | `PdfOps` text drawing (Noto subsets); APK size limit 20 MB |
| Edit the PDF's own text | Later | 60 | content-stream rewriting and font matching; nothing exists |
| **Total** | | Must 50, Should 22, Later 60 | |

### Not in any version

| Feature | Verdict | Hours | Depends on |
|---|---|---|---|
| OCR on scanned pages and photos | ML | – | skipped by the no-ML rule. Without it scanned PDFs stay unsearchable |
| Finding form fields on flat (non-fillable) forms | ML | – | skipped by the no-ML rule |
| Word documents: view, edit, export | Drop | – | out of scope (decided list, Office files) |
| Excel spreadsheets: view, edit, export | Drop | – | out of scope (decided list, Office files) |
| PowerPoint: view, present, export | Drop | – | out of scope (decided list, Office files) |
| Notes, to-do and shopping lists, voice memos, thought of the day, mind maps | Drop | – | not a PDF tool |
| Home-screen widgets and the quick to-do tile | Drop | – | they serve the notes above |
| Liquid-glass interface and its motion settings | Drop | – | MockOpen keeps its dark palette; the glass costs a lot of GPU per frame |
| App in other languages | Later | 6, plus a translator per language | every visible string in Kotlin moves to string resources first |

### Totals

| Version | Must | Should | Later |
|---|---|---|---|
| v0.4 | 42 | 23 | 30 |
| Quick Preview | 28 | 4 | – |
| v0.2 | 47 | 8 | 16 |
| v0.5 | 20 | 22 | 20 |
| v0.3 | 50 | 22 | 60 |
| Not in a version | – | – | 6 |
| **All** | **187** | **79** | **132** |

## Artefact again (reviewed 12 Dec 2026)

Artefact moved to github.com/ArtefactApp/Artefact and merged about 20 changes on 10 Dec. Studied for
behaviour only; MockOpen's code is its own.

| Feature | Verdict | Where |
|---|---|---|
| Typed signature (name in a script, serif or sans style) | Should | **Done 12 Dec.** Letters become filled outlines (`TypedSignature.kt`), so no font goes into the PDF |
| Choose which apps appear on the Quick Preview card | Should | **Done 12 Dec**, in Settings on Home |
| Copy a page as a picture | Should | **Done 12 Dec** (More menu) |
| Home-screen shortcuts | Should | **Done 12 Dec**: Open PDF, Images to PDF, Blank PDF |
| Export highlights and underlines as TXT or Markdown | Later | v0.3: needs marks stored as real annotations |
| Add web and page links while editing | Later | after v0.2's following links |
| Several PDFs open at once, in tabs | Drop | one document at a time is a deliberate choice (`GLOSSARY.md`, Document) |
| Link previews in notes and selected text | Drop | needs the internet permission MockOpen doesn't have |
| QR codes, Excel column resizing, to-do archive, notes library export | Drop | not PDF tools |
| Home folder filter, faster Home menus | Drop | Home has no folders; nothing to speed up |

## TIFF support (decide in v0.5)

- No TIFF library until then (spike E in `docs/SPIKE.md`).
- When we add it: TiffRenderer (libtiff, IJG libjpeg, libwebp; Apache-2.0 and permissive bundled
  licences), the only candidate that opened all 16 test files.
- **Vendor its source into the repo (or fork it), pinned to one version**, not a Maven dependency. It
  has a single maintainer, and Android-TiffBitmapFactory has already disappeared from every live
  repository.
- Its native library adds about 5.2 MB for all four CPU types. **Prefer one bundle per CPU type** (an
  Android App Bundle, so Play delivers only the matching library) over dropping x86 outright.
- Keep its licence notices, including the IJG line ("this software is based in part on the work of the
  Independent JPEG Group").
