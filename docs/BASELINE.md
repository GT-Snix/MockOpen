# Refactor baseline

Every refactor step must leave Folio behaving exactly as it did at the tag `pre-refactor`. This file
describes how that is checked. The scripts are in `tools/baseline/`, the reference results in `baseline/`.

## The pinned emulator

All captures run on one emulator, set up the same way every time. `tools/baseline/emulator_setup.sh`
refuses to run on anything else.

| Setting | Value |
|---|---|
| AVD | `folio_test` |
| System image | `system-images;android-36;google_apis;arm64-v8a` |
| Build | `google/sdk_gphone64_arm64/emu64a:16/BE2A.250530.026.F3/13894323:userdebug/dev-keys` |
| Android / API | 16 / 36 |
| Screen | 1080 x 2400, density 420 |
| Locale | en-US |
| Font scale | 1.0 |
| Animations | window, transition and animator scales all 0 |
| Status bar | demo mode: clock 12:00, battery 100%, no notifications |

Boot it headless with:

```sh
$ANDROID_HOME/emulator/emulator -avd folio_test -no-window -no-audio -no-boot-anim -gpu swiftshader_indirect -no-snapshot
```

## Test files

`python3 tools/baseline/make_fixtures.py` writes them into `testdata/`. The output is identical on every
run (no timestamps, fixed seed 20261206). `baseline/HASHES.txt` holds their SHA-256 so a changed input is
caught. Every page is lopsided on purpose: red square top left, green top right, blue bottom left, a big F,
a grid with numbered columns, and two lines of text.

| File | Pages | What it checks | In Folio |
|---|---|---|---|
| `plain.pdf` | 2 | nothing special | open, save |
| `rotate90.pdf` | 2 | built-in rotation 90 | open, save |
| `cropbox.pdf` | 2 | CropBox `[40 60 552 732]`: origin not at (0,0), smaller than the MediaBox | open, save |
| `marks.pdf` | 2 | marks on an unrotated page | open, add marks, save |
| `rotated-marks.pdf` | 2 | built-in rotation 90, plus applied rotation 90 on page 1 | open, rotate page 1 right in the organizer, add marks, save |
| `big200.pdf` | 200 | speed and memory; each page has a 320 x 240 photo-like image (42 MB) | timing only |

The large file stays out of git. The small ones are committed.

## Marks

`tools/baseline/marks.sh` adds the same marks to page 1 every time, as explicit touch events
(`input motionevent`), not `input swipe`, which samples on a timer and cut strokes short between runs:

- two straight pen strokes (one horizontal, one diagonal)
- one straight highlighter stroke over the first line of text
- a text box, "Baseline note", size 24
- a cover box
- a signature (two straight strokes on the pad), placed on the page

## What a capture records

`tools/baseline/capture.sh <apk> <dir>` clears Folio's data, then for each test file:

1. opens it through "Open a PDF" and the system picker, as a user would
2. applies rotation and marks where the table says
3. takes a screenshot of the viewer: `<name>-screen.png`
4. saves over the original with Save, pulls the saved PDF: `<name>-saved.pdf`
5. renders every page of the saved PDF on the Mac with PDFKit at 900 px on the long side:
   `<name>-saved-p<N>.png` (`tools/baseline/render.swift`, the same renderer every time)
6. dumps each saved page's structure from the raw PDF dictionaries: `/Rotate` as written, MediaBox,
   CropBox, annotation count and subtypes: `<name>-structure.txt` (`tools/baseline/structure.swift`)

## PASS or FAIL

`tools/baseline/compare.sh <baseline> <run>` reports PASS or FAIL per test file. A file passes when:

- every image passes the pixel check: a pixel differs when any colour channel differs by more than 24;
  under 0.5% of pixels may differ, and no connected patch of differing pixels may exceed 400 px
- its structure file matches the baseline exactly (a changed `/Rotate` can render the same, so the pixel
  check alone would miss it)

On a failure it writes a side-by-side image (baseline, new, differences in red) into the run's
`failures/` folder.

Two captures of the same APK differ by at most 0.006% of pixels (largest patch 130 px, on the screen
image), well inside the limits.

**Known flake (found in step (b)):** the signature on `rotated-marks` can land a few pixels off between
runs, because the signature's size comes from the box around strokes the signature pad samples from touch
events. Patches of up to 187 px are normal; once a run showed 490 px (0.036% of pixels) and failed the
400 px limit on `rotated-marks-screen.png` only. Two recaptures of the same APK passed. A FAIL that is
only the signature strokes on that screen image is rerun before it counts; any other FAIL counts at once. Saved PDFs are never byte-identical between runs, because the PDF library
writes a new document ID each time, which is why structure is compared instead of bytes.

## Timing

`tools/baseline/perf.sh <apk> <out>` uses `big200.pdf`:

- **Open to first page:** cold app start, tap the file in Recent, then poll the screen on the device until
  a pixel inside page 1's image becomes colourful. Five runs, median reported. Resolution is one screen
  grab, about 100 ms, so differences under ~100 ms are noise.
- **Memory:** total PSS from `dumpsys meminfo` after opening, and after scrolling until page 200 is on
  screen.

## Running a check

```sh
./build.sh                                  # builds Folio.apk from the working tree
sh tools/baseline/check.sh Folio.apk        # capture, compare, time
```

Runs land in `testdata/runs/<timestamp>/` (not in git).

To redo the baseline itself, use the APK built from the tag, kept at `testdata/pre-refactor.apk`
(not in git; rebuild it from the tag with `git checkout pre-refactor && ./build.sh` if lost).

## Baseline results (tag `pre-refactor`)

Captured on 7 Dec 2026 from `testdata/pre-refactor.apk` (SHA-256 `1fc9038c…38f0`).

| Measure | Value |
|---|---|
| Open to first page, `big200.pdf` (5 runs) | 566, 391, 394, 418, 381 ms; median **394 ms** |
| Total PSS after opening | 96,667 KB |
| Total PSS with page 200 on screen | 143,035 KB |

Saved structure: Folio writes an explicit `/Rotate` and a CropBox on every page it saves. For
`rotated-marks.pdf` page 1 is saved with `/Rotate 180` (built-in 90 plus applied 90) and page 2 with 90.
