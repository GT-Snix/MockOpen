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

## Risk: PdfRenderer is untested below Android 16

Folio's minimum is Android 9 (API 28), but every PdfRenderer check so far (the refactor baseline, spikes
B and D) ran on Android 16 (API 36) only: the emulator and one Xiaomi phone.

- **Why it matters:** PdfRenderer is part of the platform, and on recent Android it is updated
  separately from the system. Spike B already found two API 36 builds that draw a FreeText annotation
  differently. Page sizes, rotation and what gets drawn on API 28 to 35 are assumed, not checked.
- **Found:** spikes B and D, 7 Dec 2026.
- **To close it:** run `tools/spike/phone.sh` (branch `spike/a-b-d`) on a device or emulator for at least
  API 28 and one of API 29 to 34, and add the results to `docs/SPIKE.md`.

## Folio files: limits of the Documents/Folio folder

PDFs opened from other apps (and picker files Folio can't keep access to) are copied to
Documents/Folio and listed under "Folio files" on Home.

- **After a reinstall** Folio no longer lists the files it put there before: Android only shows an app
  the files it created itself, and Folio asks for no storage permission. The files are still on the
  phone; open them with "Open a PDF".
- **Android 9** needs a storage permission to write there, which Folio doesn't ask for, so on Android 9
  the copies stay private inside Folio, as before. Not tested (no Android 9 device).
- **Privacy:** these are ordinary files, so apps with storage access can read them (payslips and the
  like). That was the choice made on 8 Dec 2026, for files that show up in the Files app and survive an
  uninstall.

## Notes for later (not bugs yet)

- **Password PDFs (done in v0.4):** on every Android version MockOpen decrypts the file with pdfbox into
  its private `cache/src` copy, the same place every opened file goes. That copy is deleted when the
  document closes, and the whole folder is cleared on app start, so a copy left by a killed app doesn't
  stay. The unprotected copy made for printing (`cache/out`) is cleared on app start too. The app has
  `allowBackup="false"`, so the cache is never backed up.
- **Form fields and non-Latin text (v0.4, still open):** fields that use the standard PDF fonts accept
  only Latin-1 text; "Zoë Ωmega" fails (spike F). MockOpen now refuses such a value at save with a message
  naming the field. Filling them with other scripts needs an embedded font added to the form first.
- **Reading forms on Android 9 to 14 (v0.4):** without PdfRenderer's form check (Android 15+) every opened
  file is loaded by pdfbox once in the background to look for fields. On the 42 MB `big200.pdf` that adds
  about 50 MB for a moment on Android 16 when the check is turned off; not measured on older versions.
