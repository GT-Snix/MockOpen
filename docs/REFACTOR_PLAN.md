# Refactor plan

Behaviour stays identical at every step; each step is checked with `tools/baseline/check.sh` against the
tag `pre-refactor`. Real bugs found along the way get their own commits and tests.

## Order

1. Spikes B and D on a real phone (waiting on results)
2. Spikes C, E, F
3. Step (a): remove duplicates no later step rewrites, and the global bitmap cache (timed against the
   baseline)
4. Step (b): the page-coordinates module, `PageFrame`
5. Step (c): a Document module pulled out of the editor view model
6. Step (d): the container seam (PDF and image adapters) together with the annotation module. Marks
   are still burned into the page exactly as today.
7. Later: text layer, splitting the page view

Not in this refactor: saving marks as real PDF annotations. That is v0.3, with a Quick Look baseline and
its own list of expected differences (see `docs/KNOWN_ISSUES.md`).

## PageFrame (step b), as agreed

- `PageFrame.kt`, plain Kotlin, no `android.*` or `org.apache.*` imports. A test fails if it gains one.
- Built from the page's width and height in mark space as `Double`, its built-in rotation and its
  applied rotation. The viewer passes PdfRenderer's whole-point size; code that has pdfbox open (save,
  read-back) passes the exact CropBox size. Conversion into PDF user space always uses the exact size.
- The origin of PDF user space (the clipped CropBox's lower-left corner) is passed to the conversions
  that need it.
- It converts: screen to and from mark space (given the page's on-screen width), the page's on-screen
  size, mark space to and from PDF user space, the "keep text upright" turn, applying a further rotation,
  and normalising degrees. No other file does rotation maths; the rule is written at the top of the file.
- Doubles inside. Positions stay stored as fractions of the page, sizes in points.
- Tests (JUnit 4, `app/src/test/`): all 16 built-in x applied rotations; -90 and 450; CropBox origin
  not at (0,0); CropBox smaller than the MediaBox; CropBox sticking out of the MediaBox; MediaBox not at
  (0,0); an exact A4 page (595.276 x 841.89); changing applied rotation never changes a stored mark's
  fraction; round trips screen to page to PDF and back over a grid of at least 100 points per
  combination, tolerance 1e-6.
