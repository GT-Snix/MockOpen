# Scanner references (spike G round 3, 8 Dec 2026)

How three open document scanners for Android solve the problems spike G has. Read for their
approach only: **no code was copied into MockOpen**, and every change in round 3 is our own code (see
`docs/SPIKE.md`). OpenNoteScanner was deliberately not cloned or read, because it is GPL.

The clones were made in `/tmp/scanrefs`, outside the project.

## Licences

**None of the three repositories has a licence file.** GitHub's licence detection finds none for
any of them. Each states a licence only in its README:

| Repository | Commit read | Licence file | What the README says |
|---|---|---|---|
| jeiel85/clear-pdf-local | `bbcd411` (3 Dec 2026) | none | "MIT License" (one sentence in Korean, no licence text, no copyright line) |
| AndroidMediaCodec/Document-Scanning-Android-SDK, a fork of zynkware/Document-Scanning-Android-SDK | `88ccd45` (7 May 2021) | none (the zynkware original has none either) | the MIT licence text, "Copyright 2020 ZynkSoftware SRL" |
| adityaarora1/LiveEdgeDetection | `8c43b53` (3 Mar 2023) | none | the Apache-2.0 notice, "Copyright 2018 Aditya Arora" |

A licence stated only in a README is weaker than a licence file, and clear-pdf-local's is a single
sentence. That's a further reason to take ideas only and write our own code. The zynkware code
also credits one function to a patch from Udayraj123's LiveEdgeDetection fork, so parts of it come
from LiveEdgeDetection.

## Common to all three

All three use OpenCV on a downscaled frame and the same basic pipeline:
1. blur
2. Canny edges
3. a morphological close or dilate to join broken edges
4. contours
5. convex hull or polygon approximation (`approxPolyDP` at 2% of the perimeter)
6. keep the largest four-sided shape

Corners are ordered by x+y and y−x. None of them tests whether the inside of the shape looks like
paper, none handles a page running off the frame, and none refines the corners on the full-size
photo. Spike G does all three.

## jeiel85/clear-pdf-local

**(a) Hidden or bent corner.**
- The detector itself does nothing special: it keeps only shapes that simplify to exactly four
  convex corners, so a finger over a corner simply loses the page for that frame.
- After capture there are two separate repairs:
  - **Finger removal:** skin-coloured areas (a fixed colour range in YCrCb) that touch the page edge
    are masked and filled in with OpenCV's inpainting. Its own comment says the result is plausible
    background, not the text under the finger.
  - **Curved-page flattening:** a neural network (UVDoc, run with ONNX Runtime) unwarps bent or
    curled pages. That is ML, which MockOpen doesn't use.

**(b) Filters.**
- **Shared step, a background estimate:** a morphological close with a 15 px ellipse, then a
  21 px Gaussian blur, on the warped page at full size.
- **B&W:** divide the grey image by that background (flattens the light), then a Gaussian adaptive
  threshold with a 21 px window and offset 10.
- **Auto ("magic colour"):** each colour channel is divided by the grey background, then contrast
  is raised by 10%.
- **Grayscale:** CLAHE (contrast-limited local equalisation).
- **Colour:** a fixed 15% contrast and small brightness lift.
- **Glare:** a top-hat finds spots brighter than their surroundings, which are inpainted.

**(c) Auto-capture.**
- The page counts as still when no corner moved more than 2.5% of the frame since the previous
  frame.
- It fires after 8 such frames in a row.
- Any larger move resets the count. A frame without a page resets it and also re-arms the
  trigger, so the next page of a book can be captured.

**(d) Live overlay loop.**
- CameraX image analysis, keeping only the latest frame.
- The Y plane is copied into a grey image, rotated upright, and detected at its native size.
- The corners are scaled to 0..1 and drawn by Compose on a Canvas over the preview, using the same
  "fill and centre" mapping the preview uses. Nothing is smoothed: the outline jumps with each
  frame's detection.

## zynkware Document-Scanning-Android-SDK (AndroidMediaCodec fork)

**(a) Hidden or bent corner.**
- When the simplified outline has five corners (a folded corner cuts one off), it finds:
  - the two closest corners: the two ends of the fold
  - the two corners farthest apart: a diagonal
  - the fifth corner
- It then replaces the fold with one corner built from the x and y of the fold's two ends. Which
  one it takes depends on where the fifth corner lies. This assumes the page is roughly lined up
  with the screen; on a tilted page the made-up corner is off.
- With four corners it keeps the shape as is. Six or more corners, for example a finger making a
  notch, are not handled.

**(b) Filters.**
- **Detection preprocessing** (before Canny), not a filter on the result: a 5 px box blur, a stretch
  to 0..255, the bright end clipped at 150, and a second stretch. The clip flattens bright paper
  texture.
- **Grayscale:** the only filter offered, a colour matrix with saturation 0.
- **B&W and Auto:** none.

**(c) Auto-capture.**
- A shape is accepted when all of these hold:
  - no corner within 10 px of the frame edge
  - every angle between 80 and 100 degrees
  - left and right sides not more than 100 px out of level
  - it covers at least 70% of the frame's short side and has a roughly matching aspect
- The first accepted frame starts a 1.5 s countdown. Any rejected frame cancels it. When the
  countdown finishes, the picture is taken.
- Corner movement is never measured: stillness is only implied by 1.5 s of acceptable frames.

**(d) Live overlay loop.**
- CameraX image analysis at about 400 px wide, keeping the latest frame, run on the **main
  thread's** executor.
- Each frame is converted from YUV to RGBA before detection.
- The overlay is a custom view that redraws the outline. Its four corner handles move to the new
  corners with view animations, which smooths them visually but not the detection itself.

## adityaarora1/LiveEdgeDetection

**(a) Hidden or bent corner.** Not handled. Only an outline that simplifies to exactly four corners
is accepted, so a finger, a fold or a missing corner means no page.

**(b) Filters.**
- **Detection preprocessing:** the same as zynkware's, which it came from: box blur, stretch, clip
  at 150, stretch, Canny with thresholds 85 and 185, cut-off at 155, a 10 px close.
- **After capture:** only a perspective warp ("enhance receipt"). Otsu thresholding is present but
  commented out.
- **B&W and Auto:** none.

**(c) Auto-capture.**
- The same geometry checks as zynkware, written first here: distance from the frame edge, angles
  within about 87 to 93 degrees, sides level, area between 20% and 95% of the frame. Each failed
  check shows a hint: move closer, move away, adjust the angle, find a page.
- A passing frame starts a 2 s countdown that any failing frame cancels. As in zynkware, nothing
  measures how far the corners move.

**(d) Live overlay loop.**
- The old Camera API's preview callback delivers each NV21 frame. It is converted to colour and
  detected at full preview size in the callback itself.
- The canvas is cleared and redrawn every frame with the newest outline, with no smoothing.

## What round 3 took from this, in our own code

- **Hidden corner:** zynkware's idea that a cut corner leaves extra sides, generalised. Our version
  extends the four longest sides until they meet, so it works for any tilt and for notches with
  more than five corners.
- **B&W:** clear-pdf-local confirms that dividing by a background estimate is the usual base. Its
  local threshold is what makes bold headings hollow, which is why we keep one page-wide threshold.
  We widened the background window and added a separate pass for thin lines.
- **Hand shake:** none of the three solves it. The countdown designs (zynkware, LiveEdgeDetection)
  cancel on any bad frame, and clear-pdf-local resets on any move. Our change pauses the count
  instead of resetting it.
