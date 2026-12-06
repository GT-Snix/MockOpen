# Known issues

Bugs we know about and have chosen not to fix yet. Each one says where it was found and when it is
planned to be fixed.

## Annotations from other apps are invisible

Highlights, notes, drawings and other annotations added in Acrobat, Preview or any other app do not show
in Folio. The page opens as if they weren't there.

- **Why:** Folio draws pages with Android's PdfRenderer in display mode, which draws no annotations of
  any kind (spike B in `docs/SPIKE.md`). Folio draws only its own marks on top, and it reads no
  annotations from the file.
- **Found:** spike B, 7 Dec 2026 (emulator, Android 16).
- **Planned:** v0.3, together with storing Folio's own marks as real PDF annotations. Not part of the
  refactor: the refactor keeps every behaviour exactly as it is.
- **Saving:** annotations from other apps are not lost when Folio saves; pages are copied with their
  annotations. They are just not shown. (Not yet verified with a test.)
