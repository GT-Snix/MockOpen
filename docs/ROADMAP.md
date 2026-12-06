# Roadmap notes

Decisions about later versions, recorded when they are made.

## TIFF support (decide in v0.5)

- No TIFF library until then (spike E in `docs/SPIKE.md`).
- When we add it: TiffRenderer (libtiff, IJG libjpeg, libwebp; Apache-2.0 and permissive bundled
  licences), the only candidate that opened all 16 test files.
- **Vendor its source into the repo (or fork it), pinned to one version**, not a Maven dependency. It
  has a single maintainer, and Android-TiffBitmapFactory has already disappeared from every live
  repository.
- Its native library adds about 5.2 MB for all four CPU types. **Prefer one bundle per CPU type** (an
  Android App Bundle, so Play delivers only the matching library) over dropping x86 outright.
- Keep its licence notices, including the IJG line ("this software is based in part on the work of the
  Independent JPEG Group").
