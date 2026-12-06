# Spikes

Small experiments that answer questions the refactor and the roadmap depend on. The experiment code lives
on the local branch `spike/a-b-d` (a debug-only `SpikeActivity`, fixture generators and a phone script).
That branch is never merged; only this file lands on main.

| Spike | Question | Gates | Status |
|---|---|---|---|
| A | Can each mark type be saved as an annotation with its own appearance stream? | step (b) | **PASS** (emulator) |
| B | Which annotations does Android's PdfRenderer draw? | step (b) | **Done**, emulator and phone; one difference (see B) |
| D | Does PdfRenderer's page size match the file's own boxes and rotation? | step (b) | **PASS**, emulator and phone, identical |
| C | Do Android's text APIs agree with pdfbox's character boxes? | nothing | not run yet |
| E | Which TIFF decoder, under which licence? | nothing | not run yet |
| F | Form filling, AES-256 passwords, opening protected PDFs with pdfbox-android | v0.4 | not run yet |

B and D ran on the emulator and on a real phone. Both devices are Android 16 (API 36), so PdfRenderer's
behaviour on API 28 to 35 is **untested**, although Folio promises to run from API 28 (listed as a risk in
`docs/KNOWN_ISSUES.md`).

## Test device

| | |
|---|---|
| Emulator | AVD `folio_test`, `system-images;android-36;google_apis;arm64-v8a` |
| Build | `google/sdk_gphone64_arm64/emu64a:16/BE2A.250530.026.F3/13894323:userdebug/dev-keys` |
| Android / API | 16 / 36 |
| Screen | 1080 x 2400, density 420 |
| Libraries | pdfbox-android 2.0.27.0; PdfRenderer from the platform |

| Phone (B and D only) | |
|---|---|
| Model | Xiaomi 25057PC09I (POCO) |
| Build | `POCO/spring_p_in/spring:16/BP2A.250605.031.A3/OS3.0.305.0.WOUINXM:user/release-keys` |
| Android / API | 16 / 36 |
| Screen | 1080 x 2340, density 401 |

The phone ran the same spike build on byte-identical input files (`spike_b.pdf`, `spike_d.pdf`, same
SHA-256 as on the emulator).

Mac-side references: PDFKit page drawing (`tools/baseline/render.swift`) and Quick Look thumbnails
(`qlmanage -t`), which use the same engine as Preview.

---

## D. Page size versus the file's own boxes

**Question.** Folio sizes pages with PdfRenderer (`page.width/height`) but maps marks to PDF user space with
pdfbox's CropBox and rotation. Do the two agree for unusual rotations and boxes?

**Method.** `spike_d.pdf`, 24 pages: rotations 0, 90, 180, 270, -90 and 450, each with four box setups:

- plain: MediaBox `[0 0 612 792]`, no CropBox
- crop-inset: CropBox `[40 60 552 732]`, origin not at (0,0), smaller than the MediaBox
- crop-outside: CropBox `[-50 100 500 900]`, partly outside the MediaBox
- media-offset: MediaBox `[100 100 712 892]`, no CropBox

For each page the device compared PdfRenderer's size with the size computed from the dictionaries: the
CropBox clipped to the MediaBox (or the MediaBox when there is no CropBox), swapped when the normalised
rotation is 90 or 270. It also recorded what pdfbox reports, and rendered each page. The renders were
compared with PDFKit's on the Mac.

**Result.** All 24 sizes match, on the emulator and on the phone. The phone's result file is
identical to the emulator's, line for line.

| Box setup | PdfRenderer size (rot 0 / 90) | Computed | pdfbox CropBox |
|---|---|---|---|
| plain | 612 x 792 / 792 x 612 | same | `[0 0 612 792]` |
| crop-inset | 512 x 672 / 672 x 512 | same | `[40 60 552 732]` |
| crop-outside | 500 x 692 / 692 x 500 | same | `[0 100 500 792]` (clipped) |
| media-offset | 612 x 792 / 792 x 612 | same | `[100 100 712 892]` |

- Rotation -90 behaves exactly like 270, and 450 like 90, in PdfRenderer, pdfbox (`page.rotation` returns
  270 and 90) and PDFKit.
- pdfbox's `getCropBox()` already clips the CropBox to the MediaBox, matching PdfRenderer.
- Every render matches PDFKit's orientation and crop. The pixel difference is about 1% on every page,
  plain pages included: anti-aliased edges and text from two different engines plus rescaling, not
  geometry. An orientation or crop error would differ by tens of percent.

**What it means for Folio.**

- The page-coordinates module can take PdfRenderer's size as the size of mark space, and pdfbox's
  `cropBox` origin and normalised `rotation` for PDF user space. They describe the same rectangle.
- "PDF user space" in the glossary is the CropBox clipped to the MediaBox. Its origin is the clipped
  CropBox's lower-left corner, which need not be (0,0) (crop-inset: (40,60); crop-outside: (0,100);
  media-offset: (100,100)).
- Rotation must be normalised (`((r % 360) + 360) % 360`) before use; files do contain -90 and 450.

## B. Which annotations PdfRenderer draws

**Question.** If marks become real annotations, does PdfRenderer draw them into the page bitmap? If it
does, Folio would draw each mark twice; if it doesn't, Folio must draw them itself.

**Method.** `spike_b.pdf`, 60 pages, one magenta annotation per page at `[200 300 400 500]`:
5 subtypes (Square, Ink, FreeText, Highlight, Stamp) x appearance stream yes/no x 6 flag sets
(none, Print, Hidden, NoView, Print+Hidden, Print+NoView). Each page was rendered at 1 px per point with
`RENDER_MODE_FOR_DISPLAY`, `RENDER_MODE_FOR_PRINT`, and (API 35+) `RenderParams` with
`FLAG_RENDER_HIGHLIGHT_ANNOTATIONS | FLAG_RENDER_TEXT_ANNOTATIONS`, counting magenta pixels in the
annotation's 40,000-pixel area. pdfbox's own renderer ran as a control, to prove the annotations are
valid and drawable.

**Result.** Magenta pixels: display / print / RenderParams / pdfbox control. Emulator figures; the phone
matched every cell except the two marked †.

| Subtype | AP | none | Print | Hidden | NoView | Print+Hidden | Print+NoView |
|---|---|---|---|---|---|---|---|
| Square | yes | 0 / 0 / 0 / 40000 | 0 / 0 / 0 / 40000 | 0 / 0 / 0 / 0 | 0 / 0 / 0 / 0 | 0 / 0 / 0 / 0 | 0 / 0 / 0 / 0 |
| Square | no | 0 / 0 / 0 / 40000 | 0 / 0 / 0 / 40000 | 0 / 0 / 0 / 0 | 0 / 0 / 0 / 0 | 0 / 0 / 0 / 0 | 0 / 0 / 0 / 0 |
| Ink | yes | 0 / 0 / 0 / 40000 | 0 / 0 / 0 / 40000 | 0 / 0 / 0 / 0 | 0 / 0 / 0 / 0 | 0 / 0 / 0 / 0 | 0 / 0 / 0 / 0 |
| Ink | no | 0 / 0 / 0 / 5206 | 0 / 0 / 0 / 5206 | 0 / 0 / 0 / 0 | 0 / 0 / 0 / 0 | 0 / 0 / 0 / 0 | 0 / 0 / 0 / 0 |
| FreeText | yes | 0 / 0 / **40000** / 40000 | 0 / 0 / **40000** / 40000 | 0 / 0 / 0 / 0 | 0 / 0 / 0 / 0 | 0 / 0 / 0 / 0 | 0 / 0 / 0 / 0 |
| FreeText | no | 0 / 0 / 0† / 40000 | 0 / 0 / 0† / 40000 | 0 / 0 / 0 / 0 | 0 / 0 / 0 / 0 | 0 / 0 / 0 / 0 | 0 / 0 / 0 / 0 |
| Highlight | yes | 0 / 0 / **40000** / 40000 | 0 / 0 / **40000** / 40000 | 0 / 0 / 0 / 0 | 0 / 0 / 0 / 0 | 0 / 0 / 0 / 0 | 0 / 0 / 0 / 0 |
| Highlight | no | 0 / 0 / **40000** / 40000 | 0 / 0 / **40000** / 40000 | 0 / 0 / 0 / 0 | 0 / 0 / 0 / 0 | 0 / 0 / 0 / 0 | 0 / 0 / 0 / 0 |
| Stamp | yes | 0 / 0 / 0 / 40000 | 0 / 0 / 0 / 40000 | 0 / 0 / 0 / 0 | 0 / 0 / 0 / 0 | 0 / 0 / 0 / 0 | 0 / 0 / 0 / 0 |
| Stamp | no | 0 / 0 / 0 / 0 | 0 / 0 / 0 / 0 | 0 / 0 / 0 / 0 | 0 / 0 / 0 / 0 | 0 / 0 / 0 / 0 | 0 / 0 / 0 / 0 |

The black reference square rendered on every page in every mode, on both devices.

**Difference between devices (†).** FreeText **without** an appearance stream, flags none (page 31) and
Print (page 32), rendered with `RenderParams` annotation flags: emulator 0 magenta pixels, phone 40,000.
The phone's PdfRenderer builds its own appearance for such a text box; the emulator's draws nothing. With
Hidden or NoView it stays hidden on both. Every other case (all 60 pages in display and print mode, and
the other 58 pages with `RenderParams`) is identical on both devices. Both are API 36 on different
builds (emulator `BE2A.250530`, phone `BP2A.250605`), so PdfRenderer's behaviour can change between
builds of the same Android version, most likely through updates to the PDF module.

- `RENDER_MODE_FOR_DISPLAY` and `RENDER_MODE_FOR_PRINT` draw **no annotation of any kind**, with or
  without an appearance stream, whatever the flags.
- With `RenderParams` flags (Android 15+), PdfRenderer draws **only** FreeText with an appearance stream
  (and, on the phone, without one) and Highlight (with or without one). It never draws Square, Ink or Stamp. Hidden and NoView are
  respected.
- The Print flag makes no difference to any of PdfRenderer's modes.
- The pdfbox control draws every annotation that has an appearance stream, generates Square, Ink,
  FreeText and Highlight when there is none, and hides Hidden and NoView.

**What it means for Folio.**

- No double drawing: as long as Folio renders with `RENDER_MODE_FOR_DISPLAY` (as it does today), the page
  bitmap never contains annotations, and Folio draws marks itself.
- Folio must not switch on `RenderParams` annotation flags while it draws marks itself: on Android 15+
  that would draw saved text boxes and highlights twice. What those flags draw also differs between
  builds, so they are not a stable way to show other apps' annotations either.
- **Existing behaviour, found by this spike:** Folio today shows no annotations from other apps at all.
  A PDF someone highlighted in Acrobat or Preview opens in Folio without its highlights, notes or
  drawings. Once marks are read back from annotations (spike A), annotations Folio doesn't understand
  still need a way to be shown. Recorded in `docs/KNOWN_ISSUES.md`; planned for v0.3, not the refactor.

## A. Marks as annotations with appearance streams

**Question.** Can pdfbox-android write each mark type as a PDF annotation whose appearance stream makes
every viewer show it the way Folio does today, and can Folio read it back?

**Method.** On the device, the same six marks (pen ink, highlighter ink, outline box, white cover box,
two-line text "Café Ωmega 123 / second line", signature ink) went onto page 1 of `plain.pdf` and
`rotate90.pdf` (built-in rotation 90) in four ways:

1. **burned**: today's `PdfOps.export`, drawn into the page content (the reference)
2. **builtin**: annotations whose appearance comes from pdfbox's handlers (`constructAppearances`)
3. **custom**: annotations whose appearance stream Folio draws itself with the same code as today's
   export. The stream's BBox equals the annotation's Rect, so it maps 1:1 to page space and the drawing
   code is unchanged.
4. **customnoca**: as custom, but without `/CA` on the highlighter annotation

Mapping: Ink (pen, highlighter, signature) to `/Ink` with `/InkList`; outline box and cover to `/Square`
(cover with `/IC` white); text to `/FreeText` with `/Contents`. Every annotation carries `/NM folio-<id>`
and the Print flag.

Each output was rendered by Quick Look (Mac) and by pdfbox's renderer (device), then compared with the
burned version using the baseline pixel check. Each file was then reopened with pdfbox and its
annotations read back.

**Result.**

| Variant | Quick Look vs burned | pdfbox vs burned |
|---|---|---|
| builtin, plain | FAIL, 2.3% | FAIL, 2.3% |
| builtin, rotate90 | FAIL, 2.5% | FAIL, 2.3% |
| custom, plain | **PASS, 0.000%** | **PASS, 0.000%** |
| custom, rotate90 | **PASS, 0.000%** | **PASS, 0.000%** |
| customnoca, plain / rotate90 | PASS, 0.000% | PASS, 0.000% |

- **Custom appearance streams are pixel-identical to today's burned-in output** in both renderers, on
  the plain page and on the rotated page (text stays upright).
- **pdfbox's built-in handlers are not good enough:** the FreeText handler uses Helvetica, cannot
  encode "Ω" and draws a solid black box instead of the text; Ink gets square line ends instead of round;
  rectangles are enlarged and drawn differently.
- **Read-back works for every type:** subtype, `/NM`, Rect, colour, `/CA`, flags, ink strokes and point
  counts, and `/Contents` including "Café Ωmega" and the line break all come back as written.
- Neither Quick Look nor pdfbox applies the annotation's `/CA` on top of its appearance stream (custom
  and customnoca are identical). Viewers that follow the spec strictly do apply it, which would make a
  highlighter whose stream already has 0.4 opacity show at 0.16.
- Not tested: Adobe Acrobat (not available here) and Chrome's viewer.

**What it means for Folio.**

- Marks can become real annotations with no visible change, as long as Folio writes its **own**
  appearance streams with its existing drawing code. Do not use pdfbox's appearance handlers.
- Proposed mapping: pen, highlighter and signature to Ink; box and cover to Square; text to FreeText.
  (Cover is a stand-in until real redaction, which must remove content and cannot be an annotation.)
- Keep the highlighter's 0.4 opacity and Multiply blend inside the appearance stream and leave `/CA`
  unset, so strict viewers don't apply it twice.
- `/NM folio-<id>` gives each mark a stable identity, so a mark read back can be matched, moved or
  deleted.
- The appearance stream is drawn in PDF user space, so writing marks needs the mark-space to user-space
  mapping, and reading them back needs the inverse. Both belong in the page-coordinates module.

---

## C. Text APIs versus pdfbox (not run yet)

Planned: compare Android 15+ `PdfRenderer.Page.getTextContents` boxes with pdfbox's per-character boxes
on the baseline files, in mark space. The API 28 part is **not tested**: no API 28 emulator is installed
on this Mac (your decision: skip it).

## E. TIFF decoder (not run yet)

## F. Forms and passwords with pdfbox-android (not run yet)

Must PASS before v0.4: fill AcroForm fields (text, checkbox, radio, dropdown), set an AES-256 password,
and open a password-protected PDF.

---

## Running B and D on a real phone

Done on 7 Dec 2026; results above. To repeat on another phone (for example one on Android 9 to 15):
enable USB debugging, connect only that phone, then on the Mac:

```sh
git checkout spike/a-b-d
JAVA_HOME=$(/usr/libexec/java_home -v 21) ANDROID_HOME=/opt/homebrew/share/android-commandlinetools \
  gradle :app:assembleDebug
sh tools/spike/phone.sh
git checkout main
```

The script installs the spike build over Folio, runs D and B, pulls results and the device details into
`tools/spike/phone-results/`, and reinstalls the normal build. On API 28 to 34 the `RenderParams` column
is skipped (that API doesn't exist there).
