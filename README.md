<p align="center">
  <img src="docs/logo.svg" alt="MockOpen logo" width="120">
</p>

<h1 align="center">MockOpen</h1>

<p align="center">One small Android app that opens your files. No ads, no account, and it can't even reach the internet.</p>

<p align="center">
  <a href="https://github.com/GT-Snix/MockOpen/releases/latest/download/MockOpen.apk"><b>Download the APK</b></a> (11 MB, Android 9 or newer)
</p>

<p align="center">
  <img src="design/hero_folder.svg" alt="A folder full of documents" width="220">
</p>

All I wanted was to open a PDF.

Every app I tried wanted something first. Watch this ad. Make an account. Start a free trial to put your own signature on your own document. So I made my own. The plan was a tiny viewer: open the file, scribble on it, save it, done.

Then I thought, well, it should scan paper too. And someone always sends a Word file. And then a spreadsheet. One week after the first version it was opening PowerPoint decks and I had stopped pretending this was a small project.

Now it's the app I open files with every day, and I still get a bit giddy when it works.

## The parts I show people

**You can edit the words in a PDF.** Tap a line, type something else. The old words are really taken out of the page in most PDFs, not hidden under a white box.

**It turns a dead form into a live one.** You know those PDFs with blank lines that nobody made fillable? MockOpen looks at the page, finds the lines and boxes, and makes real fields out of them. It even names them from the words next to them. And it remembers your answers, on your phone only, so you type your address once.

**You can sign on paper.** Sign a sheet, take a photo, and it traces the ink into a clean signature you can stamp anywhere. There are proper digital signatures too, the kind Acrobat can check, that show if anyone changed the file after you signed.

**The spreadsheet actually calculates.** Change a cell and everything that depends on it updates, even on other sheets. It knows about 40 functions, VLOOKUP included. On my phone. In an app I made to read PDFs.

**It leaves your files alone.** Edit one paragraph of a Word document and only that paragraph changes. The headers, comments and all the stuff MockOpen doesn't show go back exactly as they were.

**Files pop up in a card.** Open something from WhatsApp or Gmail and it floats over the chat. Look at it, close it, and you're back where you were.

## What it opens

| Kind | What you can do |
|---|---|
| PDF | Read, draw, highlight, comment, fill, sign, crop, reorder, edit text, lock with a password, shrink |
| Paper | Scan it with the camera, fix the corners, clean up shadows, save as a PDF |
| Word (.docx) | Read and edit, or save as PDF, OpenDocument, RTF, web page, Markdown or text |
| Excel (.xlsx) | Read and edit, with formulas, sorting, and inserting or deleting rows and columns |
| PowerPoint (.pptx) | View, read the speaker notes, present full screen, save as PDF |
| Text, code, Markdown, CSV | Read and edit, with colours for about 20 languages |
| Old Word (.doc) | Read the text |

<p align="center">
  <img src="design/tool_combine.svg" alt="Combining files" width="110">
  <img src="design/tool_images_to_pdf.svg" alt="Pictures into a PDF" width="110">
  <img src="design/tool_sign.svg" alt="Signing a document" width="110">
</p>

It can also combine up to 12 PDFs, pictures and Office files into one PDF, and turn a PDF into a Word document.

That's the short version. [Here's every single feature](docs/FEATURES.md), if you have a cup of tea.

## Why no internet matters

People put payslips, IDs and contracts into these apps. MockOpen doesn't ask for the internet permission, so Android won't let it send your files anywhere. It doesn't ask for storage or location either. The build script checks the finished app and fails if any of those sneak in.

The only permission it asks for is the microphone, and only when you record a voice comment.

## Install it

1. On your phone, download [MockOpen.apk](https://github.com/GT-Snix/MockOpen/releases/latest/download/MockOpen.apk).
2. Open it. Android will ask you to allow installs from your browser, because it isn't from the Play Store.
3. Open any file, tap Open with, and pick MockOpen.

**Already have MockOpen or Folio from before 29 December 2026?** Uninstall it first. MockOpen has its own signing key now, and Android won't install it over the old one. Uninstalling loses your digital IDs, saved signatures, form answers and settings. Files in Documents/MockOpen and Documents/Folio stay on your phone, but you'll need to open them with Open a file. This only happens once.

## What it can't do

It has only been properly tested on Android 16, so older phones are an adventure. PowerPoint files can be viewed but not edited. There's no text recognition, so a scanned page is a picture, not words. Text you add in Hindi, Telugu, Chinese, Japanese or Korean gets saved as question marks for now, which I really want to fix. And very fancy documents will look simpler here than in Office.

[The full list of limits](docs/LIMITS.md) is long because I'd rather you hear it from me.

## Help me make it better

Use it on your real, ugly, badly made files. Then tell me what happened in [an issue](https://github.com/GT-Snix/MockOpen/issues). "This PDF looks weird" with your phone model is already useful. Please don't attach anything private, since issues are public.

You don't have to be a programmer. If you have an idea, write it down. If you want to build it with an AI, do that. I built MockOpen with a lot of help from Claude, so I'm not going to judge. The idea matters more than who typed it. Just try your change on a real file before you send it, and tell me what you tested.

Things I'd love a hand with:

- Trying it on phones older than Android 16
- Opening .odt, .rtf, .ods and .odp files
- Saving text in Indian and East Asian scripts
- Selecting and copying text by dragging
- A dark mode for the pages themselves

For anything big, open an issue first so we don't both build it.

## Build it yourself

It's Kotlin and Jetpack Compose. You need the Android command-line tools (Homebrew `android-commandlinetools`), JDK 21 and Gradle. Then:

```
./build.sh            # makes MockOpen.apk
./build.sh install    # also installs it on a phone connected over USB
```

The Word, Excel and PowerPoint parts are MockOpen's own code. The PDF side stands on [pdfbox-android](https://github.com/TomRoush/PdfBox-Android) and Android's own PDF renderer. Credits are in [THIRD_PARTY.md](THIRD_PARTY.md), and where it's going next is in [docs/FILES_PLAN.md](docs/FILES_PLAN.md).

## Licence

[AGPL-3.0](LICENSE). Use it, change it, build on it. If you share your version, share its code too, under the same licence. The Roboto fonts and pdfbox-android keep their own licence, Apache 2.0.
