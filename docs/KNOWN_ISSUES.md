# Known issues

Bugs we know about and have chosen not to fix yet. Each one says where it was found and when it is
planned to be fixed.

## Annotations from other apps are invisible

Highlights, notes, drawings and other annotations added in Acrobat, Preview or any other app do not show
in Folio. The page opens as if they weren't there. (Form fields are the exception: they do show.)

- **Why:** Folio draws pages with Android's PdfRenderer in display mode, which draws none of the markup
  annotations tested (spike B in `docs/SPIKE.md`; form fields are drawn, spike F). Folio draws only its own marks on top, and it reads no
  annotations from the file.
- **Found:** spike B, 7 Dec 2026 (emulator, Android 16).
- **Planned:** v0.3, together with storing Folio's own marks as real PDF annotations. Not part of the
  refactor: the refactor keeps every behaviour exactly as it is.
- **Saving:** annotations from other apps are not lost when Folio saves; pages are copied with their
  annotations. They are just not shown. (Not yet verified with a test.)

## Search highlights are misplaced on rotated pages

On a page whose file asks for a rotation (built-in rotation 90, 180 or 270), the highlight for a search
match lands in the wrong place: on 90 and 270 it is a zero-width line about 10 pt off along the text, on
180 it is the right size but about 8 pt off. Unrotated pages are fine, including cropped ones.

- **Why:** `PdfOps.extractText` turns pdfbox's character positions into boxes as if the text always ran
  left to right on screen; on a rotated page it doesn't.
- **Found:** spike C, 7 Dec 2026 (emulator, Android 16); checked by drawing both Folio's and Android's
  `searchText` boxes on Android's render of the page.
- **Planned:** its own fix commit with tests, separate from the refactor's behaviour-preserving steps.
  Copying text is unaffected (the characters are right; only the boxes are wrong).

## Risk: PdfRenderer is untested below Android 16

Folio's minimum is Android 9 (API 28), but every PdfRenderer check so far (the refactor baseline, spikes
B and D) ran on Android 16 (API 36) only: the emulator and one Xiaomi phone.

- **Why it matters:** PdfRenderer is part of the platform, and on recent Android it is updated
  separately from the system. Spike B already found two API 36 builds that draw a FreeText annotation
  differently. Page sizes, rotation and what gets drawn on API 28 to 35 are assumed, not checked.
- **Found:** spikes B and D, 7 Dec 2026.
- **To close it:** run `tools/spike/phone.sh` (branch `spike/a-b-d`) on a device or emulator for at least
  API 28 and one of API 29 to 34, and add the results to `docs/SPIKE.md`.

## Notes for later (not bugs yet)

- **Password PDFs on Android 9 to 14 (v0.4):** PdfRenderer only takes a password from Android 15
  (spike F). On older versions Folio has to decrypt the file with pdfbox into a private temporary copy to
  show it. That copy must be deleted when the document closes and again on app start (in case Folio was
  killed), and must never be in a backed-up or shared folder.
- **Form fields and non-Latin text (v0.4):** fields that use the standard PDF fonts accept only Latin-1
  text; "Zoë Ωmega" fails (spike F). Filling them with other scripts needs an embedded font added to the
  form first.
