# Refactor plan

Behaviour stays identical at every step; each step is checked with `tools/baseline/check.sh` against the
tag `pre-refactor`. Real bugs found along the way get their own commits and tests.

## Order

1. Spikes B and D on a real phone (done)
2. Spikes C, E, F (done)
3. Step (a): remove duplicates no later step rewrites, and the global bitmap cache (timed against the
   baseline)
4. Step (b): the page-coordinates module, `PageFrame`. Right after it lands, a separate bug-fix commit
   for misplaced search highlights on rotated pages (`docs/KNOWN_ISSUES.md`), using `PageFrame` for the
   maths, tested for all four built-in rotations against the box from Android's own search on the same
   page. Not before `PageFrame` exists.
5. Step (c): a Document module pulled out of the editor view model. It must account for the Recent fix
   (79c98bf) in `EditorVM.kt`, `Home.kt` and `MainActivity.kt`: private copies, where a file was opened
   from, eviction, and "Pick file again".
6. Step (d): the container seam (PDF and image adapters) together with the annotation module. Marks
   are still burned into the page exactly as today.
7. Later: text layer, splitting the page view

Not in this refactor: saving marks as real PDF annotations. That is v0.3, with a Quick Look baseline and
its own list of expected differences (see `docs/KNOWN_ISSUES.md`).

## Commits after the tag that are not refactor steps

- Folio files (feature, 8 Dec 2026): copies of files from other apps live in Documents/Folio, are
  listed on Home with their location, are reused when the same file is opened again and are never
  deleted automatically (the 20 files / 500 MB eviction is gone). Baseline 5 of 5 PASS. Step (c) must
  account for `FolioFiles.kt` and the "copies" section of `EditorVM.kt` as well as the Recent fix.
- `df50b7a`: bug fix, search highlights on pages with a built-in rotation (after step (b), using
  `PageFrame`). Baseline 5 of 5 PASS; tested against Android's `searchText` (`SearchBoxTest`).
- `79c98bf`: bug fix, files opened from other apps now reopen from Recent (private copies in
  `files/recents`). Made after the `pre-refactor` tag; the baseline check still passed on it (all five
  files PASS, open-to-first-page median 410 ms against 394 ms).

## Rotation outside PageFrame after step (b)

`grep` for `rot`, `rotation`, `Rotate`, `% 360`, `% 180`, `cos(`, `sin(`, `toRadians`, `rotate(` over the
app (spike files excluded) finds no rotation arithmetic outside `PageFrame.kt`. What it still lists, on
purpose:

- `PageView.kt` `rotate(rot.toFloat(), …)`: the canvas is turned by the applied rotation that
  `PageFrame` reports (`frame.applied`). A drawing call, no arithmetic.
- `PageView.kt` `nc.rotate(-a.rot.toFloat(), …)`: draws a text mark turned back by its stored placement
  rotation, the screen-side twin of `PageFrame.upright`. A drawing call, no arithmetic.
- `PdfOps.kt` `Matrix.getRotateInstance(Math.toRadians(frame.userTextAngle(…)))`: builds pdfbox's text
  matrix from the angle `PageFrame` computes. Degrees to radians for the library, no rotation logic.
- `TextNote.rot`, `PageRef.rot`, the `±90` deltas of the organizer's buttons and comments: stored values
  and inputs, not maths.

## Step results

| Step | Commit | Baseline | Open to first page (median of 5) | PSS after open / at page 200 |
|---|---|---|---|---|
| tag `pre-refactor` | b665a92 | reference | 394 ms | 96,667 / 143,035 KB |
| Recent fix (not a step) | 79c98bf | 5 of 5 PASS | 410 ms | 97,266 / 129,316 KB |
| (a) declutter, bitmap cache no longer global | see git log | 5 of 5 PASS | 434 ms | 97,163 / 143,973 KB |
| (b) PageFrame, all call sites moved | 1f4a0f3 | 5 of 5 PASS after every commit (one signature flake on `Organizer.kt`, see `docs/BASELINE.md`) | 390 ms (runs 493, 390, 378, 391, 365) | 97,143 / 150,643 KB |
| (c1) Library out of EditorVM | see git log | 5 of 5 PASS; Recent flow 10 of 10 | 589 ms (runs 555, 563, 589, 731, 797); again 549 ms (657, 505, 593, 527, 549) | 97,177 / 136,017 KB |
| (c2) Document out of EditorVM | see git log | 5 of 5 PASS; Recent flow 10 of 10; 65 unit tests | 485 ms (485, 526, 445, 462, 684) against `pre-refactor` 482 ms (482, 463, 483, 612, 432), same emulator, back to back, 12 Dec | 97,979 / 164,946 KB |

### Step (c), measured on 8 Dec 2026

The open times above 390 ms are not comparable with step (c)'s: the emulator was slower that day. Step
(c) is compared with the `pre-refactor` APK timed on the same emulator the same day:

| Build | Open to first page, five runs (ms) | Median |
|---|---|---|
| `pre-refactor` APK, 22:30 | 484, 380, 704, 574, 530 | 530 |
| main before c1 (5d7e0b4), 22:31 | 524, 627, 437, 419, 409 | 437 |
| c1, 22:40 | 555, 563, 589, 731, 797 | 589 |
| c1 again, then `pre-refactor` straight after, 22:50 | c1: 657, 505, 593, 527, 549; `pre-refactor`: 498, 586, 520, 522, 531 | 549 / 522 |

On 12 Dec the first runs of c2 failed on `plain` only: the picker listed a `Documents/MockOpen/plain.pdf`
left by `recent_flow.sh`, the script tapped it, and the save went there. `main` without c2 failed the same
way. `capture.sh` now deletes MockOpen's copy of each fixture first; after that, 5 of 5 PASS.

v0.4 (not a step) on top of c2: 5 of 5 PASS; open to first page 422 ms against `pre-refactor` 418 ms
back to back. Reading forms in the background first raised PSS after open from 98 to 147 MB on
`big200.pdf`; files Android 15+ reports as having no form are now skipped (99 MB).

Each step (c) commit also passes `tools/baseline/recent_flow.sh` (debug build, emulator): opening by VIEW
intent, force-stop, reopening from Recent (79c98bf); the copy in Documents/MockOpen and its reuse; and an
old private copy moving with its size checked (e4f3177).

Timing resolution is about 100 ms (one screen grab), so differences below that are noise. Step (a) also
checked double-tap zoom against the tag's build (same screen, 0.009% of pixels differ); pinch zoom shares
the same code but can't be driven with `adb input` (one finger only).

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
