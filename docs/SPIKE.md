# Spikes

Small experiments that answer questions the refactor and the roadmap depend on. The experiment code lives
on the local branch `spike/a-b-d` (a debug-only `SpikeActivity`, fixture generators and a phone script).
That branch is never merged; only this file lands on main.

| Spike | Question | Gates | Status |
|---|---|---|---|
| A | Can each mark type be saved as an annotation with its own appearance stream? | step (b) | **PASS** (emulator) |
| B | Which annotations does Android's PdfRenderer draw? | step (b) | **Done**, emulator and phone; one difference (see B) |
| D | Does PdfRenderer's page size match the file's own boxes and rotation? | step (b) | **PASS**, emulator and phone, identical |
| C | Do Android's text APIs agree with pdfbox's character boxes? | nothing | **Done** (emulator); found a Folio bug on rotated pages; API 28 not tested |
| E | Which TIFF decoder, under which licence? | nothing | **Done**: TiffRenderer decodes all 16 test files; costs ~5.2 MB of APK |
| F | Form filling, AES-256 passwords, opening protected PDFs with pdfbox-android | v0.4 | **PASS** (emulator), one limit: non-Latin text in standard-font fields |
| G | Document scanning without ML: page outline, auto-capture, corner drag, filters | v0.5 | **PASS** (user's live test on the phone, 8 Dec 2026); fresh-photo set and phone benchmark not measured |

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

- `RENDER_MODE_FOR_DISPLAY` and `RENDER_MODE_FOR_PRINT` draw **none of the tested annotation types**
  (Square, Ink, FreeText, Highlight, Stamp), with or without an appearance stream, whatever the flags.
  Form fields are different: spike F found that PdfRenderer draws them.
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

## C. Text APIs versus pdfbox

**Question.** Android 15 added text APIs to PdfRenderer (`getTextContents`, `searchText`). Do they agree
with the text and character boxes Folio gets from pdfbox (`PdfOps.extractText`, used for search and
copy)?

**Method.** Emulator only (API 36), as agreed. Files: `plain.pdf`, `rotate90.pdf`, `cropbox.pdf` and the
24 pages of `spike_d.pdf` (rotations 0, 90, 180, 270, -90, 450 with four box setups). For each page:
the full text from both, and the boxes for "quick brown fox", "lazy dog" and "Top left is red" from
Folio's `PageText.find` and from Android's `searchText`, compared in points in mark space. Both boxes
were then drawn on Android's own render of the page to see which is right. The API 28 part is **not
tested** (no API 28 emulator; your decision).

**Result.**

- **Text:** the same characters on every page. The order differs on rotated pages: Android reads in the
  order the page is *shown* (on a 90° page the "Folio baseline" line comes first, on a 180° page the
  column numbers run 8 to 0); pdfbox reads in the order the file *stores* the text.
- **Matches:** both find the same number of matches for every query on every page.
- **Boxes, unrotated pages** (any box setup): within 2.04 pt on every edge (corrected: an earlier
  version of this note said 1.2 pt, which held for the top edge only; the bottom of "lazy dog" is 2.04 pt
  short). The difference is Folio's box height rule (font size times 0.7 above the baseline, 0.2 below,
  which cuts off "y" and "g") and Android rounding its boxes out to whole points.
- **Boxes, rotated pages:** Android's box sits on the text; **Folio's does not**.

  | Built-in rotation | Folio's box versus the text |
  |---|---|
  | 90 and 450 | zero width (a vertical line), shifted about 10 pt along the line |
  | 180 | right size, shifted about 8 pt in both directions |
  | 270 and -90 | zero width, shifted 11 pt |

  The differences are identical whatever the box setup (inset or outside CropBox, offset MediaBox), so
  the CropBox handling is right and the rotation handling is wrong.
- `getTextContents` returned one block per page with **no bounds at all**, so it cannot give character
  boxes. Only `searchText` gives boxes, and only for a search, not per character.

**What it means for Folio.**

- **Existing bug, found by this spike:** search highlights on pages with a built-in rotation are drawn in
  the wrong place (a thin line, or shifted). Fixed after step (b), tested by
  `app/src/androidTest/.../SearchBoxTest.kt` against `searchText` on this spike's pages. It gets its own fix
  commit with tests, separate from the refactor; the fix belongs with the page-coordinates work, since
  it is rotation maths.
- Android's text APIs can't replace pdfbox: they exist only on API 35+, give no per-character boxes,
  and the API 28 behaviour is untested. pdfbox stays the text source; `searchText` is a useful
  reference in tests on API 35+.

## E. TIFF decoder

**Question.** Android can't open TIFF files (common for scans and faxes). Which decoder should Folio use,
and is its licence acceptable?

**Candidates.**

| Library | How | Licence | State (7 Dec 2026) |
|---|---|---|---|
| Android `ImageDecoder` | platform | - | what Folio uses for images today |
| [tiff-java](https://github.com/ngageoint/tiff-java) `mil.nga:tiff:3.0.0` | pure Java, 62 KB | MIT | last release Jan 2022, on Maven Central |
| [TiffRenderer](https://github.com/lucf15/TiffRenderer) `io.github.lucf15:tiffrenderer:4.0.0` | libtiff 4.7.2 + IJG libjpeg 10 + libwebp 1.6.0, native | Apache-2.0; bundled libs under the libtiff, IJG and BSD-3 licences | released Nov 2026, single maintainer, 4 stars, on Maven Central |
| [Android-TiffBitmapFactory](https://github.com/Beyka/Android-TiffBitmapFactory) | libtiff, native | MIT | **not obtainable**: published only to JCenter, which is gone |

All three usable licences are permissive and allow use in Folio. The IJG licence asks that the
documentation say "this software is based in part on the work of the Independent JPEG Group"; libtiff's
asks that its copyright notice be kept.

**Method.** 16 test files made with libtiff's own tools (`tools/spike/tiff_fixtures.sh` on branch
`spike/c-e-f`), each 600 x 400 with a lopsided pattern: RGB uncompressed, LZW, LZW with predictor,
Deflate, Deflate with predictor, PackBits, JPEG (YCbCr), JPEG (RGB), tiled LZW, 16-bit RGB, grayscale
uncompressed and LZW, black-and-white uncompressed, CCITT G3 and G4 (fax), palette, and a 3-page file
(RGB, gray, G4). Each decode was compared pixel by pixel with a PNG reference from macOS.

**Result.** Emulator, API 36.

| | Decoded | Failed | Time per page |
|---|---|---|---|
| Android `ImageDecoder` | 0 of 16 | all | - |
| tiff-java | 11 of 16 | black-and-white (uncompressed, G3, G4), both JPEG, and the 3-page file (because of its G4 page) | 78 to 613 ms |
| TiffRenderer | **16 of 16**, all 3 pages of the multi-page file | none | 8 to 26 ms (105 ms for the first call) |

TiffRenderer's output matches the reference exactly for every lossless file; JPEG differs by 0.69 on
average (out of 255), as expected for JPEG; the palette file differs by 1.0 on average, from colour table
rounding (tiff-java the same). tiff-java also hands back raw samples, so Folio would have to write the
colour conversion itself (as the spike did).

**Cost.** TiffRenderer adds a native library per CPU type: 1.28 MB (arm64-v8a), 0.96 MB
(armeabi-v7a), 1.51 MB (x86), 1.49 MB (x86_64), plus 137 KB of classes and kotlinx-coroutines (not
used by Folio today). Folio's APK keeps native libraries uncompressed, so all four would add **about
5.2 MB** to today's 9.9 MB APK. Keeping only the two ARM types (real phones) makes it about 2.2 MB;
compressing them makes it about 2.4 MB for all four, at the cost of unpacking on install.

**What it means for Folio.** TiffRenderer is the only candidate that opens scans and faxes, and it is
fast. Its risks are size and a young, single-maintainer project. The choice (and whether to cut CPU
types) is yours; it blocks nothing in the refactor.

## F. Forms and passwords with pdfbox-android

**Question.** Must PASS before v0.4: can pdfbox-android fill AcroForm fields, set an AES-256 password,
and open a password-protected PDF?

**Method.** Emulator, API 36. `form.pdf` (made by `tools/spike/form_fixtures.py`): a text field, a
checkbox, a two-button radio group and a dropdown, each with appearance streams. Password files made by
another program: macOS PDFKit (`tools/spike/encrypt.swift`), one with a user password, one with only an
owner password. pdfbox's outputs were then checked by macOS PDFKit as an independent reader.

**Result: PASS.**

- **Fill:** text "Zoe Smith", checkbox on, radio "large", dropdown "Green": all written, read back
  correctly by pdfbox and by PDFKit, and shown by Android's PdfRenderer.
- **Limit:** filling the text field with "Zoë Ωmega" fails (`U+03A9 is not available in the font
  Helvetica, encoding: WinAnsiEncoding`). Fields that use the standard fonts only take Latin-1 text; for
  other scripts Folio would have to add an embedded font to the form first.
- **Flatten:** works; no fields or widgets remain and the values are drawn into the page.
- **AES-256:** pdfbox writes `/V 5 /R 6`, `AESV3`, 256-bit (AES-128 also works: `/V 4 /R 4`,
  `AESV2`). pdfbox refuses no password and a wrong password, opens with the right one with all values
  intact. PDFKit does the same, so other readers can open Folio's files.
- **Opening other programs' password files:** PDFKit writes RC4 128-bit (`/V 2 /R 3`). pdfbox opens the
  user-password file only with the right password, and the owner-only file with no password (as readers
  should). Removing the password and saving works.
- **PdfRenderer and passwords:** without a password it throws `SecurityException: Password required`.
  On Android 15+ it opens with `LoadParams.setPassword`. **Before Android 15 PdfRenderer has no way to
  take a password**, so on API 28 to 34 Folio would have to decrypt with pdfbox into a private temporary
  copy before it can show the pages.
- **Found along the way:** PdfRenderer **does** draw form fields (widget annotations) with their filled
  values in display mode, unlike the markup annotations tested in spike B. On Android 15+ it also lists
  them (`getFormWidgetInfos`) with their values.
- The checkbox showed "4" instead of a tick in PdfRenderer: a mistake in the test file (its appearance
  stream uses the ZapfDingbats font without declaring it), not a pdfbox or Android problem.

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

## G. Document scanning without ML (branch `spike/g-scan`, never merged)

**Question.** Can Folio scan documents with classical image processing (no ML): find the page live in the
camera preview, take the picture by itself once the page holds still, flatten it, and clean it up with
the filters Original, Auto, B&W, Grayscale and Colour boost (each with shadow removal), within a 20 MB
APK, fast enough for live preview? The finished scanner hands its pages to the existing `openImages`
path.

**Method.**

- **Test photos.** 20 photos, 2 each of: white paper on a white desk, dark desk, cluttered desk, tilted
  30°, shadow across the page, curled page, partial page, book page, receipt, finger over a corner.
  **They are rendered, not real camera photos** (`tools/spike/scan_photos.py`): a document on a desk
  texture with perspective, light falloff, drop shadow, blur, noise and JPEG, so the true corners are
  known exactly. All 20 are 130 to 200 KB, over the 100 KB limit for tracked fixtures, so none is
  committed; the script recreates them byte for byte (`truth.json` holds the true corners).
- **Held-out set.** I tuned the detector on those 20, so I also made a second set of 20 with different
  seeds (`scan_photos.py out 5000`), only scored after tuning. The held-out score is the honest one.
- **Success** means the detected outline overlaps the true page by at least 90% (intersection over union,
  both clipped to the frame, so a page cut off by the frame counts what is visible). For the book the
  truth is the right-hand page; for the curled page it is the flat corners.
- **Speed.** Detection on a 640×480 grey frame (what the live preview analyses), median of 10 runs per
  photo, and on the full photo. Same C++ code on the Mac (`tools/spike/scan_harness.cpp`), the emulator
  and the phone (`ScanBenchTest`, run with `am instrument`, installed with `adb install -r`).
- **Size.** Release APKs split per CPU type, compared with Folio on `main` (9.92 MB).

**OpenCV or pure Kotlin.** Full OpenCV from Maven (4.12.0) doesn't fit: its arm64 library alone is
23.5 MB, plus 1.3 MB of libc++. A build with only core and imgproc does fit, so the spike uses it
(`tools/spike/build_opencv.sh`, OpenCV 4.12.0, NDK r30):

| CPU type | core + imgproc as shared libraries (+ libc++) | linked statically into the scanner (used here) |
|---|---|---|
| arm64-v8a | 7.74 MB | 3.09 MB |
| armeabi-v7a | 4.59 MB | 1.72 MB |
| x86_64 | 8.25 MB | 3.72 MB |
| x86 | 7.21 MB | 3.07 MB |

Static linking keeps only the OpenCV functions the scanner calls, and libc++ is linked in too
(`c++_static`), so there is one library, `libfolioscan.so`.

**How it works** (`app/src/main/cpp/scan.cpp`, about 300 lines).

- *Detection*, on the frame scaled to 400 px: blur; edges at two strengths (from the frame's own gradient
  level, and a faint level for white on white); candidate outlines from closed edge shapes, from the
  bright paper region (Otsu), and from straight lines (Hough), each reduced to four corners. Among
  outlines that are convex, have corner angles of 40 to 140°, and lie mostly on edges, the largest
  wins (lines of text form neat rectangles too, but always inside the page). Outlines built from lines
  must be on an edge along every side, so one stray line can't stretch the page. Sides on the frame
  border don't count, but at least half the outline must be inside the frame.
- *Auto-capture* (`AutoCapture.kt`, 6 JVM tests): fires once every corner has moved less than 1.5% of the
  frame width per frame for 10 frames in a row; losing the page or a bigger move starts over; it fires
  once until the page moves or is lost.
- *Flattening*: perspective warp to the page's own size.
- *Shadow removal*, used by every filter: each colour channel divided by its smoothed paper brightness
  (dilate, then median blur on a 600 px copy).
- *Filters*: Original (flattened, shadow removed, colours kept); Auto (plus a contrast stretch); B&W
  (one Otsu threshold for the page, which keeps bold headings solid; a local threshold, tried first,
  turned them into outlines); Grayscale (plus stretch); Colour boost (saturation ×1.6 plus stretch).
- *Live screen* (`SpikeGActivity`, bare test screen, launcher "Scan spike"): CameraX preview, detection
  on each frame's Y plane, the outline drawn over the preview, "Hold still n/10", auto-capture, the five
  filters, and "Use this page", which sends the JPEG to `MainActivity` as `ACTION_SEND_MULTIPLE`, the
  path that ends in `EditorVM.openImages`. `EditorVM` is unchanged.

**Result.**

| | Result |
|---|---|
| Size, per CPU type | **PASS.** Release APKs: arm64 13.82 MB, armeabi-v7a 12.46 MB, x86_64 14.50 MB, x86 13.82 MB (Folio on `main`: 9.92 MB). Of the added ~3.9 MB on arm64, 3.09 MB is the scanner with OpenCV and ~0.6 MB is CameraX code. A universal APK with all four is 22.62 MB, over 20 MB, so the scanner needs per-CPU delivery (an AAB). |
| Speed | **PASS on the emulator** (arm64, API 36): median 6.0 ms per 640×480 frame (max 7.3), 4 to 6 ms per full photo; 5 ms on the Mac. The live screen showed 5 to 11 ms per frame including camera overhead. Flattening and filtering a full photo takes longer and runs once per page. **Phone: not run yet** (see below). |
| Detection, tuning set | 16 of 20 (emulator, identical on the Mac). |
| Detection, held-out set | **17 of 20.** |
| Fails in | **book page** (4 of 4: it finds the whole two-page spread), **cluttered white desk** (2 of 4: a black phone across a faint page edge), **finger** (1 of 4: the thumb merged with the page). Every other situation passed in both sets: white desk, dark desk, tilt 30°, shadow, curled, partial, receipt. |
| Auto-capture | Rule implemented and unit-tested. On the emulator the live loop runs and counts, but the simulated camera scene has no page and jitters, so a real capture with real paper is **not tested yet**. |
| Filters | Shadow removal works: the shadow band across g10 is gone in every filter (grid below). B&W keeps text and headings solid; thin light table lines come out broken. The test pages have no colour, so Colour boost is unjudged. |

Before and after, three photos (white desk, strong shadow, receipt), each filter:

![Filters](spike-g/filters.jpg)

Detection failures (truth green, detection red), tuning set and held-out set:

![Failures, tuning set](spike-g/failures-tuning.jpg)
![Failures, held-out set](spike-g/failures-heldout.jpg)

**Licences** of everything the spike adds to the APK:

| Part | Licence | Where |
|---|---|---|
| OpenCV 4.12.0, core and imgproc | Apache-2.0 | all CPU types |
| carotene (NVIDIA's ARM acceleration for OpenCV) | BSD-3-Clause | arm64, armeabi-v7a |
| KleidiCV 0.5.0 (Arm's acceleration for OpenCV) | Apache-2.0 | arm64 |
| cpufeatures (Android Open Source Project) | Apache-2.0 | all CPU types |
| LLVM libc++ (linked statically) | Apache-2.0 with LLVM exception | all CPU types |
| CameraX 1.5.1 (core, camera2, lifecycle, view, video) | Apache-2.0 | Java code |
| zlib | not bundled: OpenCV uses Android's own `libz.so` | |

The BSD and Apache licences ask for their notices to ship with the app, so the real scanner needs an
open-source licences screen.

**What it means for Folio.** Classical scanning fits: about 3.9 MB per CPU type, a few milliseconds
per frame, 17 of 20 on photos it wasn't tuned on. Two real gaps: book pages (it needs to find the spine
and pick one page) and dark objects across a faint page edge. The verdict on speed and live
auto-capture waits for the phone run, and the detection rate needs real camera photos: rendered photos
are cleaner than real ones (no motion blur, no glare, no lens distortion), so real photos will score
lower.

**Not done here, as agreed:** the real scanner screen, and any change to `EditorVM`.

### G on the phone and on real photos (8 Dec 2026): FAIL

**Verdict: FAIL.** The PASS rule needed all four; none is met.

| Criterion | Needed | Measured | |
|---|---|---|---|
| Real photos with correct corners | at least 14 of 20 | **10 of 20** (10 wrong corners, 0 missed) | FAIL |
| Phone, median ms per frame | under 30 | **33 ms** live (the screen's median over the last 200 camera frames, with the camera running); the benchmark run is still to do | FAIL |
| Auto-capture on real paper | within 3 s | **about 3.3 s** after the outline settled on the page, 4.3 s after the page came into view; the photo then took 1.5 s more to appear | FAIL (just) |
| Corner-drag fixes every miss | every miss | 9 of the 10 misses can be fixed by dragging; one can't (see below). Not yet tried by hand on the phone | FAIL |

**Real photos.** 20 photos taken with the phone's camera (Xiaomi, 3072×4096) of printed A4 sheets with
handwriting, on a dark patterned desk, often several sheets stacked or overlapping. Detection ran with
the code exactly as tuned on the rendered photos; nothing was changed for these. There is no exact truth for
real photos, so each outline was judged by eye: *correct* means it follows the page's edges, or the frame's
edge where the page runs off the photo. The photos and overlays stay on the Mac in
`testdata/real-scans/` (git-ignored); they are not in the repo because the pages show a student's name and ID.

| Photo | Result | What went wrong | Dragging fixes it |
|---|---|---|---|
| 013633 | correct | | |
| 013636 | correct | | |
| 013639 | wrong corners | motion-blurred, a hand over most of it, the page mostly out of the frame; the outline is in the desk | **no**: nothing readable to outline; needs a retake |
| 013645 | correct | | |
| 013647 | correct | | |
| 013757 | correct | | |
| 013804 | wrong corners | page runs off the top; outline starts below the heading, at a grey box | yes |
| 013811 | wrong corners | page runs off top and bottom; heading and last line cut | yes |
| 013819 | correct | | |
| 013823 | wrong corners | top edge on a row of boxes, page top above it | yes |
| 013831 | wrong corners | bottom edge cuts through the text; page runs off the bottom left | yes, though the visible page has five sides there, so one corner sits on the frame edge |
| 013833 | correct | | |
| 013843 | correct | | |
| 013845 | wrong corners | page runs off the bottom; outline stops above the last lines | yes |
| 013850 | wrong corners | crooked outline joining the page and the sheet beside it | yes |
| 013852 | correct | | |
| 013858 | wrong corners | page runs off top and bottom; outline is a band in the middle | yes |
| 013900 | correct | | |
| 013908 | wrong corners | same: a band in the middle | yes |
| 013909 | wrong corners | page runs off the bottom; outline stops at a box edge | yes |

**Why it fails on real photos.** Nine of the ten misses are one pattern: the page runs off the top or
bottom of the photo, which people do when they fill the frame with a page. The detector doesn't count
outline sides lying on the frame edge, and wants half of the outline inside the frame, so the real page
loses to a smaller rectangle inside it: a shaded box, a row of boxes, a band between text blocks. The
rendered test set had partial pages, but only cut on one side, so this never showed. The live test
had the same flaw: the page that auto-captured included a strip of desk on its right, along the frame edge.

**Live test** (screen recorded on the phone, 65 s): the outline appears on a page, and on other things
too (a laptop screen, a cable); on the first page it spilled onto the desk and jumped from frame to frame,
so the hold-still count kept falling back to 0. On the second page the outline held, the count reset at
0 to 2 of 10 for about 3 s while the phone was hand-held, then reached 10 and captured. The capture
screen showed 189 ms to flatten and filter the 2448×3264 photo. Filters, then "Use this page", opened the
page as a one-page PDF in the editor (the openImages path works). Small bug: the counter showed "11/10"
while the photo was being taken.

**What to change before trying again:**

1. *Pages that fill the frame:* count outline sides that lie on the frame edge when the bright paper region
   touches that edge, and prefer the paper-region outline over smaller boxes found inside it. Test it on
   a *new* set of real photos (these 20 have now been seen, so they are no longer a fair test).
2. *Speed:* run detection at 320 px instead of 400, or on every second frame; 33 ms live is over budget
   on this phone, and the frame time varies from 18 to 51 ms.
3. *Auto-capture:* smooth the corners over the last few frames before comparing, or compare against the
   start of the still period instead of frame to frame; 1.5% per frame is too tight for a hand-held phone
   at 30 frames a second with a slightly jittery outline. Take the picture with low latency instead of
   maximum quality (1.5 s from firing to the photo now).
4. *Retake hint:* detect a blurred frame (013639) and ask for a retake instead of offering corners.
5. *Corner-drag:* try it by hand on the phone; it isn't tested on a device yet.

### G round 2 and 2b (8 Dec 2026): tuned on the 20 real photos, fresh set still to come

The 20 real photos above are now the **tuning set**. The verdict waits for a fresh set of 20 taken after
these changes (8 with the page running off the frame), measured once, without retuning. Real photos
stay git-ignored. `tools/spike/scan_compare.py` compares a run with reference outlines that I
judged correct by eye (IoU 0.9 or more, clipped to the photo); changed outlines get judged by eye again.

**Changes** (`app/src/main/cpp/scan.cpp`):

- *Pages running off the frame:* a side lying along the frame border counts as a page edge where the
  paper (brighter than 55% of the frame's bright level) meets the border, and the four frame borders
  join the Hough lines as candidate sides. A page needs two real edges inside the frame.
- *Page-like test:* at least 12% of the frame, between 1:1 and 1:3.5 (receipts), mostly paper inside
  (75%) and mostly unsaturated (colour from the camera's U and V planes).
- *Laptop screens:* rejected by a bezel test, not by size: a thin dark band just outside three or more
  sides with something clearly brighter beyond it. Screens with colourful content are also rejected
  as saturated. **Not tested on a real screen yet:** none of the photos has one; the live test checks it.
- *Closed outlines:* an outline closed by four real edges (support 0.85 or more) may be shadowed (paper
  share down to 45%), isn't ranked down for it, and wins over a larger outline leaning on the frame
  border if it is at least half its size: on a white desk, the desk next to the page passes for paper
  along the border. With four real edges at support 0.7 or more, paper share may be 60% and there's no
  rank-down for shadow (one shadow photo breaks the outline up).
- *Speed:* candidates are scored largest first with an early stop; 14 Hough lines instead of 20.
  Detection stays at 400 px on the long side: a camera frame is already 640×480, so "480 px wide" would
  mean no downscale (13.3 ms per frame on the Mac against 6.3).
- *Captured photo:* after detection, each side moves onto the strongest straight edge within 1.2% of
  it in the photo at 1600 px (`scan::refine`), so the crop follows the paper edge.
- *Auto-capture:* corners averaged over the last 5 frames, and motion measured between smoothed corners
  (8 JVM tests, including hand shake of 2% per frame, a steady pan, a big jump); the counter stops at 10/10.

**Numbers** (Mac, same code as the app):

| | Round 1 | Round 2 | Round 2b |
|---|---|---|---|
| Real tuning photos, correct by eye | 10/20 | 17/20 | **18/20** |
| Rendered tuning set (IoU ≥ 0.9) | 16/20 | 9/20 | **18/20** |
| Rendered held-out set | 17/20 | 10/20 | **18/20** |
| Mac ms per 640×480 frame, real photos (median) | 6.5 | 6.3 | **7.9** |
| Release APK, arm64 | 13.82 MB | 13.86 MB | 13.87 MB |

- Round 2 lost white-desk, shadow, small-page and receipt photos to its page rules (25% minimum,
  1:2 maximum); 2b brings them all back.
- Still failing in 2b:
  - real 013823 takes in desk above and to the right of the page
  - real 013639 (blurred, mostly hand) now outlines the visible scrap of paper instead of finding nothing
  - rendered g06 cluttered desk (0.39)
  - rendered g20 finger (0.88; it passed in round 1)
  - rendered held-out g14 partial (0.897, just under; it passed in round 1)
  - rendered held-out g15 book (0.84)
- Round 2b is about 25% slower than round 2 on the Mac, because it looks beyond the first page it finds
  for a closed outline. On the phone, round 1 ran about 5× the Mac's time, so expect around 40 ms per
  frame: **the under-25 ms target is likely missed.** The phone benchmark
  (`FolioSpikeG-r2b-tests.apk`, which carries the 20 tuning photos as git-ignored assets) will say.

**Still to do:** install r2b and its tests on the phone, take the fresh 20 photos, then run the phone
benchmark, measure the fresh set once, and do the live test (real paper, and a laptop screen that must
get no outline).

### G round 3 (8 Dec 2026): three fixes, all kept

Three failures from the phone, each fixed in our own code after reading three open scanners for their
approach (`docs/SCANNER_REFERENCES.md`; none of them has a licence file, and no code was copied).
Each change had to keep both rendered sets and the 20 real tuning photos from dropping. The gate ran
before any change and after each one.

**1. A hidden corner** (`scan::quadFromSides`). A finger or another sheet over a corner turns the
page's traced outline into five or more sides; the four-point shape taken from its hull then reached
round the finger, so a line of text won instead. Each traced or bright-region outline now also gives
a candidate made of its four longest sides, extended until they meet: the hidden corner is where two
page sides cross.
- Fixes rendered g20 (finger) and held-out g15 (book).
- Fixes real 013823: another sheet covers its corner, and the outline used to take in the desk. I
  judged it correct by eye and added it to the reference.

**2. B&W: hollow headings and broken thin lines** (`removeShadow`, `filter` B&W).
- *Hollow headings:* shadow removal estimated the paper's brightness over a window narrower than a
  bold title's strokes, so the middle of each stroke counted as shadow and came out white. The window
  is now about twice as wide, which covers strokes up to about 2% of the page. This also changes the
  other four filters slightly.
- *Thin lines:* the camera softens 1 px lines to a light grey only about 3 times the paper's noise,
  which the page threshold dropped. B&W now also smooths the page slightly and marks thin dark
  structures that stand 6 noise widths above the paper (a black-hat). Only structures at least 1% of
  the page long are kept, and nothing is added next to existing ink, so text doesn't get bolder.
- Measured on a synthetic shadowed page (`tools/spike/bw_check.cpp`: heading strokes 48 px, a table
  of thin grey lines, noise and camera blur):

| B&W measure | Before | After |
|---|---|---|
| Heading inner stroke pixels black | 0.553 | **1.000** |
| Thin-line positions with black within 2 px | 0.000 | **1.000** |
| Blank paper left white | 1.000 | 1.000 |

  On real 013823, the box borders that came out dashed are now solid.

**3. Hand shake resetting "Hold still"** (`AutoCapture`). Any move over the tolerance, or one frame
where a jolt blurred the page away, reset the count to 0. Now such a shaky frame only pauses the count:
- a move under 4 times the tolerance, or a frame with no page
- up to 2 shaky frames in a row

A third shaky frame in a row, or a bigger move (another page), still resets it. 10 JVM tests:
- *A single jolt only pauses the count* and *One or two blurred frames only pause the count* are new,
  and both fail on the old code.
- *Losing the page for three frames starts the count again* replaces the one-frame version.

**Gate** (Mac, same code as the app):

| | Before round 3 | After 1 | After 2 | After 3 |
|---|---|---|---|---|
| Rendered tuning set (IoU ≥ 0.9) | 18/20 | **19/20** | 19/20 | 19/20 |
| Rendered held-out set | 18/20 | **19/20** | 19/20 | 19/20 |
| Real photos matching the judged reference | 17/17 | 17/17 (+013823 now right) | 18/18 | 18/18 |
| Real photos correct by eye | 18/20 | **19/20** | 19/20 | 19/20 |
| Mac ms per frame, real photos (median) | 7.9 | 8.2 | 8.1 | 8.1 |

- Still failing:
  - rendered g06 cluttered desk (0.39)
  - held-out g14 partial (0.897)
  - real 013639 (blurred, mostly hand: it outlines the scrap of paper it can see)
- Detection is about 3% slower on the Mac (the extra candidates). The phone benchmark is still not
  run.

**16 KB pages.** `libfolioscan.so`, which has OpenCV linked in statically, has 16 KB-aligned LOAD
segments (0x4000) for arm64-v8a and x86_64, and every library in the APKs passes `zipalign -c -P 16`.
The 32-bit builds (armeabi-v7a, x86) are 4 KB-aligned. Android's 16 KB page requirement applies only
to 64-bit devices, so that's expected.

**APK.** `FolioSpikeG-r3.apk` (arm64 debug, 90.7 MB; the release build is 14.05 MB). The phone
(64efe3f0) wasn't connected when it was built, so it is **not yet on the phone**: it waits in the
scratch folder to be pushed to `/sdcard/Download/`. `FolioSpikeG-r2b-tests.apk` still works with it;
the tests didn't change.

**Next:** the step (c) question round. After that: install r3, take the fresh 20 photos (8 with the
page off the frame), run the phone benchmark, score the fresh set once, and do the live test (paper,
and a laptop screen that must get no outline).

### G verdict (8 Dec 2026): PASS

**PASS, on the user's live test on the phone.** The user ran the live test and called spike G a pass.
The details of that test (which build, the pages tried, the laptop-screen check, capture times) were
not passed on with the verdict, so they aren't recorded here yet.

Not measured by me, so not part of this verdict:
- the fresh set of 20 photos, scored once without retuning
- the phone benchmark (`FolioSpikeG-r2b-tests.apk`), so the phone frame time against the 25 ms target
  is unknown. On the Mac it is 8.1 ms (median, real photos); round 1 ran about 5 times slower on the
  phone.
- a confirmation of which build was installed: r3 couldn't be pushed (the phone wasn't connected),
  so the live test may have used r2b

What the pass rests on, from rounds 1 to 3 on the Mac:
- 19/20 real tuning photos correct by eye
- 19/20 and 19/20 on the rendered sets
- corner drag for anything detection misses

**Consequence:** v0.5's camera scan (`docs/ROADMAP.md`) may start. The scan screen isn't built yet.
When it is, it's rewritten on main with tests, from `scan.cpp`, `AutoCapture` and `CornerDrag` on this
branch; the branch itself is never merged.
