# Folio

A small PDF app for Android. I got tired of PDF viewers that are mostly ads, so this one just opens files, lets me mark them up, and saves them. No accounts, no ads, and it doesn't ask for internet access.

## What it does

- Opens any PDF from the file picker, Drive, Downloads, or "Open with" / "Share to" from other apps
- Smooth continuous scrolling, pinch or double-tap to zoom
- Pen, highlighter, text, boxes, and a white "cover" tool for hiding or replacing text
- Draw your signature once and stamp it anywhere
- Select a mark to move, edit or delete it, with undo and redo for everything
- Search inside the document
- Page organizer: rotate, reorder, duplicate, delete, extract pages to a new PDF
- Insert pages from another PDF, from photos, or blank pages
- Turn a set of photos into a PDF
- Save over the original, save as a new file, share, or print

## Building

You need the Android command-line tools (Homebrew `android-commandlinetools`), JDK 21 and Gradle. Then:

```
./build.sh            # makes Folio.apk
./build.sh install    # also installs it on a phone connected over USB
```

## Honest limits

- Marks are burned into the page when you save. They stay editable while the file is open in Folio, but another app sees them as part of the page, not as separate annotations.
- Added text uses the phone's Roboto font, so Latin, Greek and Cyrillic work. Scripts Roboto doesn't cover (Devanagari, Telugu, CJK) turn into "?" when saved.
- Password-protected PDFs don't open yet.
- Search only finds text that's actually in the PDF. Scanned pages have none until there's OCR.
- You can't select and copy text by dragging yet. "Copy text of this page" in the menu copies the whole page.
