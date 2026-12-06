# Folio Master Note: what Preview does, and what Folio should become

Status: draft for review. Nothing in here is built yet beyond what's marked "Done".
Studied: Preview 11.0 (`/System/Applications/Preview.app`) on macOS, 6 Dec 2026.

---

## 0. The short version

Preview is not one app. It is a thin shell around seven Apple system frameworks, plus a
"container" layer that lets one window show PDFs, images, and 3D files the same way.
Roughly a third of its features are Mac-only plumbing (scanners, ColorSync, AppleScript,
Touch Bar, Vision Pro, 3D/USD). Another handful are machine learning (background removal,
Live Text, form auto-fill).

**Do we need to build the Mac app on Android? No.** We need the half of Preview that people
actually use on a phone, done better than Preview does it, plus three things Preview never
needed because a Mac has a keyboard, a scanner and no upload limits:

1. Camera scanning straight to PDF.
2. Compress to a target size (portals that say "max 200 KB").
3. Fast "open, sign, send back" from WhatsApp, Gmail and Downloads.

Folio already covers about 40% of the Preview features worth porting. The rest fits in four
releases (section 8).

---

## 1. How this was studied (and how sure I am)

Static study only. Preview was never run or attached to.

| Source | What it gave |
|---|---|
| `Info.plist` | All 49 file types Preview claims, viewer vs editor role, the class that handles each, exportable types, Services, custom file types |
| `MainMenu.loctable` | Every menu item (156): the complete user-facing feature list |
| Panel string tables (`PV*.loctable`) | Preferences, Inspector tabs, Adjust Colour, Adjust Size, Import, Undo action names (66), sidebar and banner text |
| `Localizable.loctable` | 779 UI strings: encryption, redaction, signatures, form filling, compression, export errors |
| `Metadata.appintents` | 18 Shortcuts actions: Preview's "verbs" in their simplest form |
| Linked frameworks (`otool -L`) | Which features are Apple's system libraries vs Preview's own code |
| Class names (532, from the binary) | The internal architecture: containers, elements, inspectors, sidebar, tools |
| `/System/Library/Filters` | The Quartz filters behind "Reduce File Size" and colour effects |

Limits:
- No disassembler is installed (Ghidra, Hopper, IDA, Kuna), so no code was decompiled.
  Statements about *how* something works internally are **inferences** from names and
  strings, and are marked (inferred).
- Things marked (observed) come straight from the shipped files.

---

## 2. Anatomy of Preview

### 2.1 The core idea: containers and elements (observed)

Every open file becomes a **container**, and a container holds **elements**:

| Container class | Opens | Element = |
|---|---|---|
| `PVPDFPageContainer` | PDF, Adobe Illustrator `.ai`, OFD, localized PDF bundles, PostScript (converted) | a PDF page (`PVPDFPageElement`) |
| `PVImageContainer` | ~33 image formats | an image, or one frame of a multi-image file (`PVImageElement`) |
| `PVQuickLookContainer` | PICT and anything Quick Look can draw | a rendered preview |
| `PVC3DContainer` | generic 3D (SceneKit) | a scene |
| `PVHydraContainer` / `PVUSDContainer` | USD, glTF/GLB, MaterialX, OpenVDB, Alembic, STL, OBJ, PLY | a 3D stage |
| `PVBlankMediaContainer` | "New from Clipboard", blank documents | — |
| `PaperKitPDFPageContainer`, `PaperKitImageContainer` | the newer markup layer over PDFs and images | — |

The sidebar, thumbnails, search, inspector, export and printing all talk to the container
interface, not to the format. That's why one window can hold a PDF and three JPEGs together.

**For Folio:** our `PdfSource` + `PageRef` model is already a one-format version of this.
Generalising it into containers is the main refactor before we open other file types.

### 2.2 What does the real work (observed, from linked frameworks)

| Framework | Used for | Android equivalent |
|---|---|---|
| PDFKit / CorePDF | PDF rendering, text, search, annotations, outline, encryption | PdfRenderer (pdfium) + pdfbox-android |
| ImageIO | reading and writing all image formats, metadata, GPS | ImageDecoder / BitmapFactory, ExifInterface, plus libraries for TIFF etc. |
| CoreImage | Adjust Colour (exposure, contrast, saturation, temperature, tint, sepia, sharpness, levels) | ColorMatrix, RenderEffect, AGSL shaders |
| AnnotationKit, PaperKit | markup tools, shapes, signatures, the markup toolbar | our own Compose layer (already started) |
| Quartz (Quartz filters) | Reduce File Size, Black & White, Sepia, PDF/X-3 | our own recompression in pdfbox |
| ImageCaptureCore | scanners and cameras over USB/network | CameraX (phone camera) |
| ColorSync | colour profiles, soft proofing | drop |
| Security | keychain-encrypted saved signatures | Android Keystore |
| VisionKitCore | Live Text, background removal, form-field detection | ML: skip (see 9.2) |
| SceneKit, ModelIO, Hydra, Metal | 3D viewing | Filament (later, maybe) |
| QuickLook | fallback viewer for odd formats | none needed |
| SpatialPreview, Synapse, TipKit, CoreAnalytics | Vision Pro, Quick Note links, tips, analytics | drop |

### 2.3 Preview's own subsystems (observed class families)

| Subsystem | Classes | What it is |
|---|---|---|
| Document & windows | `PVDocument`, `PVDocumentController`, `PVDocumentWindow`, `PVFullScreenController` | opening, saving, versions, full screen |
| Sidebar | `PVSidebar*`: Thumbnails, Outline (Table of Contents), Bookmarks, Highlights & Notes, Search Results, Contact Sheet | navigation |
| Inspector | `PVInspector*`: File Info, Metrics (media/crop box), Keywords, Encryption, Annotations, Image Metadata/GPS, Crop | properties |
| Search | `PVTextSearchQuery`, `PVSearchResults*`, `PVPDFSearchRegularExpression`, `PVPDFSearchScope` | find across documents, grouped by section |
| Image editing | `PVImageEditOperation` Crop/Flip/LassoCrop/Mask/Overlay/Resize/Rotate, `PVAdjustColor`, `PVCIFilterStack`, `PVHistogramSlider`, `PVImageSizer` | the image editor |
| Export | `PVSizeCalculator*` (output type, compression quality, depth, alpha, TIFF compression), `PVConvertToPDFOperation`, `PVFileConversionService` | Export As with live file-size estimate |
| Selection | `PVIVSelectionRect/Ellipse`, lasso, `PVMarchingAntsOpenGLLayer`, Instant Alpha | selecting image regions |
| Markup | `PVMarkupToolbarItem`, `PVAKModelReceptionist*`, `PVSignatureCaptureWindow`, `PVSignatureMenuController`, `PVPDFPopupStickyNoteView` | annotations, signatures, notes |
| Printing | `PVPrintingController`, `PVPrintPanel`, image N-up and scale-to-fit settings | print |
| Import | `PVImageImportWindow`, `PVInlineScanView`, `PVScreenCapture*` | scanner, camera, screenshot |
| Loupe | `PVLoupe*` | magnifier |

---

## 3. Every Preview feature, judged for a phone

Key. **Verdict**: Must (core to a phone PDF app), Should (clearly useful), Later (nice, not
now), Drop (Mac-only or not worth it), AI (machine learning, skipped by your rule).
**Folio**: Done, Partial, Missing.

### 3.1 Opening and viewing

| Preview feature | Evidence | Verdict | Folio |
|---|---|---|---|
| Open PDF, Open Recent | menu | Must | Done |
| Continuous scroll / Single page / Two pages | menu, prefs | Must (continuous), Should (single page, swipe like a book) | Partial (continuous only) |
| Zoom in/out/fit/actual size/zoom to selection | menu | Must | Done (pinch, double-tap) |
| Go to page, Back/Forward history | menu, `PVPDFPageNumberPanel` | Must (go to page), Should (back after following a link) | Missing |
| Thumbnails sidebar | menu, `PVSidebarThumbnails` | Must | Partial (only in Organizer) |
| Table of Contents (PDF outline) | menu, `PVSidebarOutline` | Must | Missing |
| Bookmarks (Preview's own, per page) | menu, Shortcuts | Should | Missing |
| Highlights and Notes list | menu, `PVSidebarHighlightsAndNotes` | Should | Missing |
| Contact sheet (grid of pages) | menu | Drop (Organizer grid already does this) | Done in spirit |
| Slideshow | menu | Later (presentation mode for slides) | Missing |
| Loupe / magnifier | menu | Drop (pinch zoom covers it) | n/a |
| Dark appearance for PDF (invert pages) | menu "Use Dark Appearance for PDF" | Should (night reading) | Missing |
| Start on last viewed page | prefs | Must | Missing |
| Logical page numbers ("iv") | prefs | Should | Missing |
| Links inside PDFs (TOC links, URLs) | strings "Link Annotation" | Must | Missing |
| Full screen | menu | Should (hide bars on tap) | Missing |
| Speech (read aloud) | menu | Later (Android TextToSpeech, not ML on our side) | Missing |

### 3.2 Text and search

| Preview feature | Evidence | Verdict | Folio |
|---|---|---|---|
| Text selection and copy | menu "Text Selection" | Must | Missing (whole-page copy only) |
| Find, next/previous, results sidebar grouped by section | menu, `PVSearchResults*` | Must | Partial (no results list) |
| Search across all open documents | `PVPDFSearchScope` | Drop (one document at a time on a phone) | n/a |
| Regex search | `PVPDFSearchRegularExpression` (inferred: setting) | Drop | n/a |
| Live Text on images and scans | VisionKitCore | AI, skip | n/a |

### 3.3 Markup and annotations

| Preview feature | Evidence | Verdict | Folio |
|---|---|---|---|
| Highlight / Underline / Strike Through **text** | menu | Must | Missing (freehand highlighter only) |
| Sketch / draw | AnnotationKit | Must | Done |
| Shapes: line, arrow, rectangle, oval, star, polygon, speech bubble | menu | Must (line, arrow, rect, oval), Later (star, polygon, bubble) | Partial (rect) |
| Text box with font, size, colour, alignment | undo strings | Must | Partial (no font, no alignment, Latin only) |
| Note (sticky note popup) | menu, `PVPDFPopupStickyNoteView` | Should | Missing |
| Signature: draw, saved, reused, encrypted at rest | strings | Must | Done (not encrypted yet) |
| Signature via camera (sign on paper, hold it up) | "An iSight or other camera is required to capture a signature." | Should | Missing |
| Redact (permanent removal) | menu, "Redacted content is permanently removed." | Must | Missing (Cover only hides) |
| Mask, Instant Alpha, lasso | menu, classes | Later (image tools) | Missing |
| Annotations inspector: author, date, type, page | `PVInspectorAnnotations` | Should | Missing |
| "Add name to annotations" | prefs | Should | Missing |
| Border style, dashes, fill, shadow, arrow style | undo strings | Should | Missing |
| Annotations stay real annotations, editable later | inferred from inspector, sidebar, undo names | **Must** (see 6.2) | Missing (we burn them in) |
| Stamp | strings | Later | Missing |

### 3.4 Forms

| Preview feature | Evidence | Verdict | Folio |
|---|---|---|---|
| Fill AcroForm fields (text, checkbox, radio, dropdown) | "Form Filling", toolbar toggle | Must | Missing |
| Form AutoFill (detects fields on flat forms) | coaching banner, VisionKit | AI, skip | n/a |
| Convert image to PDF to fill it | "Form Filling requires that the image document is converted to a PDF." | Should | Missing |

### 3.5 Pages and documents

| Preview feature | Evidence | Verdict | Folio |
|---|---|---|---|
| Rotate, delete, reorder, move between documents | menu, Shortcuts | Must | Done (within one document) |
| Insert page from file / blank page | menu | Must | Done |
| Insert page from scanner | menu | Must, as **camera scan** | Missing |
| Crop page (crop box; "hides content without removing it") | strings | Should | Missing |
| Merge by dragging thumbnails between windows | inferred | Drop (Insert PDF covers it) | Done in spirit |
| New from clipboard | menu | Later | Missing |
| Revert to saved, Original/Latest version banners | menu, banner strings | Should (keep original, one-tap revert) | Missing |
| Duplicate / Export as PDF | menu | Done | Done |

### 3.6 Security and properties

| Preview feature | Evidence | Verdict | Folio |
|---|---|---|---|
| Open password-protected PDF | "Enter Password…" | Must | Missing |
| Encrypt with password, set permissions (print, copy) | "Edit Permissions…", Encryption inspector | Must | Missing |
| Respect permissions (no copy, no print) | strings | Must | Missing |
| File info: title, author, subject, producer, version, dates, page size, file size | `PVInspectorPDFFileInfo` | Should | Missing |
| Keywords | inspector | Later | Missing |
| Media box / crop box metrics | `PVInspectorPDFMetrics` | Drop | n/a |
| Image metadata, GPS, "Remove Location Info" | inspector, undo | Must (privacy, one tap) | Missing |

### 3.7 Export and conversion

| Preview feature | Evidence | Verdict | Folio |
|---|---|---|---|
| Export PDF as image (JPEG/PNG/HEIC/TIFF) | Export As | Must (pages to images for WhatsApp) | Missing |
| Export image as another format, quality slider, live size estimate | `PVSizeCalculator*` | Must | Missing |
| Reduce File Size (Quartz filter) | `/System/Library/Filters` | Must, and better: target size in KB | Missing |
| Black & White, Gray, Sepia, Lightness filters | Quartz filters | Should (B&W makes scans readable) | Missing |
| PDF/X-3 | Quartz filter | Drop | n/a |
| PostScript to PDF | "PostScript Conversion Error" | Drop | n/a |
| Batch export several files | Shortcuts `ExportIntent` | Later | Missing |
| Export animation (GIF frames) | strings | Later | Missing |

### 3.8 Images (the other half of Preview)

| Preview feature | Evidence | Verdict | Folio |
|---|---|---|---|
| View images, multi-frame | containers | Should | Missing |
| Crop, rotate, flip | menu, undo | Should | Missing |
| Adjust Size: pixels, resolution, keep ratio, resample, resulting size | `PVDocumentSizing` | Should | Missing |
| Adjust Colour: exposure, contrast, highlights, shadows, saturation, temperature, tint, sepia, sharpness, levels, auto levels | `PVAdjustColor` | Later | Missing |
| Markup on images | AnnotationKit | Should (same tools as PDF) | Missing |
| Remove Background | Shortcuts, strings | AI, skip | n/a |
| ColorSync profile, soft proof | menu | Drop | n/a |

### 3.9 Mac plumbing (all Drop)

Screenshot capture, Import from Scanner/Camera via ImageCapture, AppleScript, Services
menu, Touch Bar (`PVDFR*`), Vision Pro (`SpatialPreview`, `PVSpatialSync*`), 3D/USD/Hydra,
Quick Note (Synapse), tabs and multiple windows, Customise Toolbar, Speech submenu, Spelling
and Grammar.

3D is the only one worth a second look later. Google's Filament renders glTF/GLB on
Android, but nobody needs a 3D viewer in a PDF app.

---

## 4. File formats

Preview opens 49 types (observed). Edit role (save back in the same format): PDF, JPEG,
PNG, TIFF, BMP, GIF, TGA, SGI, ICNS, JPEG 2000. Everything else is view-only.

| Format | Preview | Android can decode natively? | Folio plan |
|---|---|---|---|
| PDF | edit | render yes (PdfRenderer), edit via pdfbox | Done, deepen |
| JPEG, PNG, WebP, GIF, BMP | edit/view | yes | v0.5 images |
| HEIC/HEIF | view | yes (API 28+) | v0.5 |
| AVIF | view | yes (API 31+) | v0.5 |
| Camera RAW (DNG) | view | DNG yes; other raws no | DNG only |
| ICO | view | yes (BitmapFactory) | v0.5 |
| TIFF (multi-page fax scans) | edit | **no** | library (spike) |
| JPEG XL | view | newer Android only (verify) | Later |
| JPEG 2000 | edit | no; pdfbox can decode JP2 inside PDFs only with an extra jar | Later |
| PSD | view | no | Later (flattened layer only) |
| OpenEXR, Radiance HDR, DDS, KTX, ASTC, PVR, TGA, SGI, PBM, XBM, MacPaint, FlashPix, ICNS, PICT | view | no | Drop |
| Illustrator `.ai` | view | it's a PDF inside | free once we detect it |
| OFD (Chinese fixed-layout) | view | no | Drop |
| PostScript/EPS | view via conversion | no | Drop |
| 3D (USD, glTF, OBJ, STL, PLY...) | view | no (Filament for glTF) | Drop for now |

Not in Preview at all, but asked for on phones: **DOCX, XLSX, PPTX**. Opening Office files
properly needs a layout engine (LibreOffice, ~100 MB). Out of scope unless you decide
otherwise (see 10).

---

## 5. How a phone is different (use cases)

Mac Preview assumes a big screen, a mouse, a keyboard, a scanner on the network, files in
folders, and several windows. A phone has none of that. People on phones mostly do short,
urgent jobs that start in another app:

| Job | Where it starts | What Folio must make fast |
|---|---|---|
| Read a PDF someone sent | WhatsApp, Gmail, Telegram, Downloads | instant open, resume position, TOC, dark mode |
| Sign and send back | same | open, Sign, tap, Share back to the same chat: 4 taps |
| Fill a form | email, college/government portal download | real form fields, tick boxes, date, sign |
| Scan papers into one PDF | camera | auto edge crop by hand-adjustable corners, B&W filter, reorder, save |
| Upload under a size limit | portal says "max 200 KB / 1 MB" | compress to a target size, show the result size first |
| Pull pages out / merge | any | done today |
| Send pages as images | WhatsApp prefers images | export pages to JPEG |
| Study / mark up notes | lecture PDFs | text highlight, notes, highlights list |
| Protect or unlock | bank statements, payslips | open with password, remove/add password |

Things that matter more on a phone than on a Mac:
- **Share sheet in and out.** Most files arrive via Share and leave via Share.
- **Resuming.** Reopening a long PDF at the same page.
- **One hand.** Tools within thumb reach (bottom bar, which Folio already does).
- **Storage access.** Android's file picker rules; we must keep permissions working.

---

## 6. Translating Preview's design to Folio

### 6.1 UI mapping

| Preview (Mac) | Folio (phone) |
|---|---|
| Sidebar (thumbnails, TOC, bookmarks, highlights, search results) | One bottom sheet with tabs: Pages, Contents, Bookmarks, Notes, Results |
| Inspector window | "Info" sheet from the menu: file info, security, image metadata |
| Markup toolbar | Bottom tool bar (have it) plus a style row (have it) |
| Shape picker menu | Long-press the Box tool for a shape picker |
| Text selection tool | Long-press on text selects, like any Android app; the action bar offers Copy, Highlight, Underline, Strike, Note |
| Multiple windows / tabs | One document at a time; Recents is the switcher |
| Export As dialog with format, quality, size | Export sheet: format chips, quality slider, size shown live |
| Print panel | Android print framework (have it) |
| Revert / Versions banner | "Keep original" toggle on save plus Revert in the menu |
| Preferences window | Settings screen (few options) |
| Loupe | Pinch zoom |
| Slideshow | Full-screen single-page mode with swipe |

### 6.2 The annotation model: the biggest architectural decision

Today Folio burns marks into the page when saving. Preview, by every sign, keeps them as real
PDF annotations: it has an annotations inspector with author and date, a Highlights & Notes
sidebar, and annotation-type undo names (inferred).

Real annotations mean:
- marks stay editable after saving and reopening, in Folio and in Acrobat/Preview
- text highlights are attached to text, so other apps list them
- a file can be shared "clean" by flattening on export when the user wants

Plan: store each mark as a PDF annotation (Ink, Square, Circle, Line, FreeText,
Highlight/Underline/StrikeOut, Text note) with an appearance stream so every viewer draws it
the same way. Keep the "burn in" path as an export option ("Flatten").

Spike needed: confirm pdfbox-android 2.0.27 builds appearance streams for each type, and
that Android's PdfRenderer draws annotation appearances (I believe it does in display mode,
but haven't verified).

### 6.3 Containers for more formats

```
Container (one open file)
 ├─ PdfContainer      elements = pages        render: PdfRenderer   edit: pdfbox
 ├─ ImageContainer    elements = frames       render: ImageDecoder  edit: Bitmap ops + encoders
 └─ (later) TiffContainer, ...
Document = ordered list of elements from any containers + annotations + edits
```

Our `PageRef(sourceId, index, …)` becomes `ElementRef(containerId, index, …)`. The viewer,
organizer, annotations and export only see elements. Mixed documents (photos plus PDF
pages) already work today because images are converted to PDF on insert; the container
model lets us open an image *as an image* and save it back as an image.

### 6.4 Text layer

Text selection, text highlights, search results lists and copy all need the same thing:
each page's characters with their boxes. We already extract that with pdfbox for search.

- **Android 15+ (API 35):** PdfRenderer added text, selection and search APIs. Use them
  when available; they're faster.
- **Older phones:** keep the pdfbox extractor.

This needs checking on a real device during the spike.

---

## 7. Technology choices per capability

| Capability | Choice | Why / alternatives |
|---|---|---|
| Render pages | Android PdfRenderer (pdfium) | built in, fast; already used |
| Edit, save, annotations, forms, encryption, outline | pdfbox-android (Apache 2.0) | already used; supports AcroForm, AES-256, outlines, annotations |
| Text extraction | PdfRenderer text APIs on 35+, pdfbox fallback | |
| Images decode | ImageDecoder (JPEG/PNG/WebP/GIF/BMP/HEIF/AVIF/DNG/ICO) | built in |
| TIFF | small decoder library (spike: pick one with an OK licence) | Android has no TIFF |
| Image encode | Bitmap.compress (JPEG/PNG/WebP); HEIC via HeifWriter (androidx) | |
| Colour adjust, filters | ColorMatrix for basics; AGSL shaders (API 33+) for the rest | no ML |
| Camera scan | CameraX capture + manual 4-corner crop + perspective warp (Matrix.setPolyToPoly) | ML Kit's document scanner is ML; skip |
| Compress PDF | re-encode images inside the PDF at lower quality/resolution, drop unused objects, binary search the quality to hit a target size | this is what Quartz "Reduce File Size" does, minus the target |
| Saved signatures | encrypt with Android Keystore (Preview does the same via keychain) | |
| Read aloud | Android TextToSpeech | system service, not our ML |
| Libraries to avoid | MuPDF (AGPL: would force Folio to be open source under AGPL), iText (AGPL), PSPDFKit/Apryse (paid) | |

APK size today: 9.4 MB. Keep under 20 MB.

---

## 8. Roadmap

Each release ends with an APK on GitHub, tested on the emulator and your phone.

**v0.2: Read properly**
- Thumbnails / Contents / Bookmarks bottom sheet
- Go to page; follow links inside PDFs; back after a link
- Reopen at last page
- Long-press text selection and copy
- Search results list
- Night mode for pages
- Single-page swipe mode

**v0.3: Mark up properly**
- Real PDF annotations (6.2), editable after reopening; Flatten on export
- Text highlight / underline / strike from a selection
- Line, arrow, oval; sticky notes; style options (dashes, fill, width)
- Notes & highlights list
- Text tool: fonts that cover Indian scripts (Noto), alignment
- Redaction that really removes content (text, images and vectors under the box)
- Signatures encrypted at rest

**v0.4: Forms, security, sharing for real life**
- Fill form fields (text, checkbox, radio, dropdown, date), flatten option
- Open password-protected PDFs; add/remove password; permissions
- Compress to target size; B&W / grayscale filter
- Export pages as images
- File info sheet
- Keep-original and Revert

**v0.5: Scan and images**
- Camera scan to PDF with corner crop, B&W, multi-page
- Open images as images: crop, rotate, flip, resize, format convert, quality slider with live
  size, remove location info
- Markup on images
- TIFF (multi-page) viewing

**Later:** colour adjustments, slideshow, read aloud, stamps and more shapes, batch export,
GIF frames, PSD preview.

---

## 9. What we deliberately leave out

### 9.1 Mac-only
Scanner/camera import over ImageCapture, screenshots, ColorSync and soft proofing, PDF/X-3,
PostScript, AppleScript and Services, Touch Bar, Vision Pro, Quick Note, tabs and multiple
windows, toolbar customisation, loupe, contact sheet, regex search, cross-document search,
3D/USD.

### 9.2 Machine learning (skipped by your rule)
- Remove Background (VisionKit subject lifting)
- Live Text / OCR on images and scanned PDFs
- Form AutoFill on flat (non-fillable) forms
- Auto Enhance (Shortcuts `AutoEnhanceIntent`; likely ML-tuned, inferred)
- `PVRegionOfInterestPageAnalyzer` (unknown purpose, likely Vision-based, inferred)

Consequence worth knowing: without OCR, scanned PDFs have no searchable or selectable text.
If you ever relax the rule, on-device OCR is the single most useful ML feature for this app.

---

## 10. Decisions for you

1. **Annotation model:** real, editable annotations (recommended) or keep burning in?
2. **Office files (DOCX/XLSX/PPTX):** out of scope (recommended), or worth a heavy engine?
3. **Images in v0.5:** full image editor like Preview, or only what supports PDFs (scan,
   crop, convert)?
4. **Minimum Android version:** today 9 (API 28). Raising to 10 changes little; keep 9?
5. **OCR:** confirm it stays out, knowing scanned PDFs won't be searchable.
6. **Open source:** stays private? Affects nothing technical (we avoid AGPL either way).
7. **Order:** v0.2 (reading) first, or v0.4 (forms, compress, password) first because those
   are the urgent real-life jobs?

---

## 11. Risks

| Risk | Mitigation |
|---|---|
| pdfbox-android is a port of PDFBox 2.0 and moves slowly | it's stable and complete for our needs; isolate it behind our own PDF layer so it could be swapped |
| Large PDFs (500+ pages, 100 MB) in pdfbox use memory | keep pdfbox out of viewing; use it only on save, with temp-file buffering (already set up) |
| Redaction done wrong leaks data | implement on content streams, then test by extracting text and images from the result |
| Real annotations look different in other viewers | always write appearance streams; check output in Preview, Chrome and Acrobat |
| Android file permissions break "Save" | keep Save-as fallback (have it); test Drive, Downloads, WhatsApp files |
| Fonts for Indian scripts bloat the APK | bundle only Noto Sans Devanagari/Telugu subsets, or download on first use |

---

## Appendix A: Preview's Shortcuts actions (observed)

AutoEnhance, Bookmark Pages, Close Documents, Delete Page, Export Documents (type, folder,
overwrite), Flip Images, Get Pages in Documents, Insert Page (files, before/after), Open,
Remove Image Background, Remove Page Bookmarks, Resize (width, height), Reveal Document,
Reveal Page, Rotate (documents), Rotate Page, Save Documents, Search (criteria).

## Appendix B: Preview's undo action names (observed, 66)

These are the edit operations Preview's undo system knows, which makes them a good checklist
for Folio's editor. Highlight: add, extend, join, change, remove, style. Text annotation:
style, alignment, font. Shapes: border style, dashed, line width, fill, fill colour, shadow,
arrow style, bounds, nudge, move, resize. Notes: popup, icon type, author. Page: rotate
left/right, insert blank page, crop. Image: flip, crop, resize, resolution change, size
change, remove background, paste image, assign profile. Colour: exposure, contrast,
highlights, shadows, saturation, temperature, tint, sepia, sharpness, gamma, levels, auto
levels, white balance, brightness, unsharp mask radius and intensity, reset all. Metadata:
keywords (add, remove, rename), location info (change, remove). Security: permissions change.
