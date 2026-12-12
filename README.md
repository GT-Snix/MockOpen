# MockOpen

A small PDF app for Android, formerly called Folio (the app ID is still `app.folio`, so it updates Folio installs and keeps their files). I got tired of PDF viewers that are mostly ads, so this one just opens files, lets me mark them up, and saves them. No accounts, no ads, and it doesn't ask for internet access.

## What it does

- Opens any PDF from the file picker, Drive, Downloads, or "Open with" / "Share to" from other apps
- Scan paper with the camera: take pages one after another with the phone's own camera app, drag the four corners (MockOpen suggests where the page is), turn a page that came out sideways, and pick a look: Original, Auto, Grayscale, Whiteboard or B&W, each with shadow removal. Reorder pages by holding and dragging, then save them as one PDF. No camera permission: the photo is taken by the camera app you already have
- Combine up to 12 PDFs and pictures into one PDF, in the order you drag them into
- Home with your recent files, a Files tab with search and sort, a Tools tab, and Settings (default scan filter, shadow removal, signature, Quick Preview, clearing Recent)
- Quick Preview: a PDF opened from WhatsApp, Gmail or a file manager shows in a card over that app, with the app behind it blurred on Android 12+. From the card: Open in MockOpen, Share, Print, Open with another app, or one tap into PDF apps you pin in Settings. Password files unlock right in the card. It can be turned off in Settings on Home
- Smooth continuous scrolling, pinch or double-tap to zoom
- Pen, highlighter, text, boxes, and a white "cover" tool for hiding or replacing text
- Draw your signature once and stamp it anywhere, or type your name in a script, classic or plain style. Typed signatures are saved as letter shapes, so they look the same in every PDF app
- Select a mark to move, edit or delete it, with undo and redo for everything
- Search inside the document
- Copy a page to the clipboard as a picture, to paste into a chat or a document
- Home-screen shortcuts (long-press the icon): Open PDF, Images to PDF, Blank PDF
- Scans and combined files are saved in Documents/MockOpen
- Page organizer: rotate, reorder, duplicate, delete, extract pages to a new PDF
- Insert pages from another PDF, from photos, or blank pages
- Turn a set of photos into a PDF
- Save over the original, save as a new file, share, or print
- Fill in PDF forms: text fields, check boxes, radio buttons and lists. Tap a field with the View tool. Saving keeps the form fillable, or flattens it into the page if you ask
- Opens password-protected PDFs, and adds, changes or removes a password (AES-256) when you save
- Makes a smaller copy for upload limits: pick a level or a size in KB, optionally with grey pictures
- Saves every page as a JPEG into a folder you pick
- File info: pages, page size, PDF version, author, dates, password and form fields

## Building

You need the Android command-line tools (Homebrew `android-commandlinetools`), JDK 21 and Gradle. Then:

```
./build.sh            # makes MockOpen.apk
./build.sh install    # also installs it on a phone connected over USB
```

`build.sh` fails if the APK asks for internet, storage, phone-state or location permissions
(`tools/check_permissions.sh`).

PDFs opened from other apps are copied to Documents/MockOpen. Copies made while the app was called
Folio stay in Documents/Folio, and the app still lists and reuses them.

## Honest limits

- The scanner's corner suggestion is a starting point. On a page that stands out from its desk it is usually right; on a white desk, with sheets overlapping, or with a hand over the page it often isn't, and you drag the corners. On 20 of my own photos of overlapping handwritten sheets it got about 12 right.
- "Open a file" still opens PDFs only. Word, Excel, PowerPoint, text and code files are next (see docs/FILES_PLAN.md).
- Marks are burned into the page when you save. They stay editable while the file is open in MockOpen, but another app sees them as part of the page, not as separate annotations.
- Added text uses the phone's Roboto font, so Latin, Greek and Cyrillic work. Scripts Roboto doesn't cover (Devanagari, Telugu, CJK) turn into "?" when saved.
- Form fields that use the PDF's standard fonts only take Latin letters. Saving a name like "Zoë Ωmega" into one fails with a message saying so.
- "Make a smaller copy" only shrinks pictures and scans. A PDF that is mostly text stays about the same size, and MockOpen says so.
- Forms are read in the background after a file opens. On Android 15 and newer, files without a form are skipped. On older versions every file is read once, which briefly uses more memory on very large PDFs.
- Signature fields and form buttons that run scripts are shown but can't be used.
- Search only finds text that's actually in the PDF. Scanned pages have none until there's OCR.
- You can't select and copy text by dragging yet. "Copy text of this page" in the menu copies the whole page.
