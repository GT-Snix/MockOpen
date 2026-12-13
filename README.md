# MockOpen

A small PDF and document app for Android, formerly called Folio (the app ID is still `app.folio`, so it updates Folio installs and keeps their files). I got tired of PDF viewers that are mostly ads, so this one just opens files, lets me mark them up, and saves them. No accounts, no ads, and it doesn't ask for internet access.

## What it does

- Opens any PDF from the file picker, Drive, Downloads, or "Open with" / "Share to" from other apps
- Scan paper with the camera: take pages one after another with the phone's own camera app, drag the four corners (MockOpen suggests where the page is), turn a page that came out sideways, and pick a look: Original, Auto, Grayscale, Whiteboard or B&W, each with shadow removal. Reorder pages by holding and dragging, then save them as one PDF. No camera permission: the photo is taken by the camera app you already have
- Combine up to 12 PDFs and pictures into one PDF, in the order you drag them into
- Opens text, code, Markdown and CSV files too, and edits them:
  - Code: line numbers, colours for about 20 languages, a row of the keys a phone keyboard hides (Tab, brackets, quotes), and the line and column you're on
  - Find and replace, with undo by words rather than letters
  - Markdown: a Preview / Edit switch. The preview shows headings, lists, tasks, quotes, code blocks, tables and links. Save as makes a PDF or a web page
  - CSV: a spreadsheet-like grid. Tap a cell to edit it on the line above the grid, add or delete rows and columns, sort by a column (numbers by value, the header row stays on top), and find. Save as makes a PDF or an Excel workbook, with numbers as numbers and codes like 007 kept as text
  - Saving writes the file back in the encoding and line endings it came in (UTF-8, UTF-16 or old Windows text, Windows or Unix line endings)
  - Any of them can be saved as a PDF
- Opens and edits Word documents (.docx):
  - Headings, bold, italic, underline, colours, lists, tables with shading, and pictures, on a white page
  - Tap a paragraph to edit it. The format bar has bold, italic, underline, Normal / Title / Heading 1 to 3, bulleted and numbered lists, and alignment. Undo and find work too
  - Saving changes only the paragraphs you edited. Everything else (headers, footers, comments, fields, anything MockOpen doesn't show) is written back as it was
  - Save as makes a PDF (in the document's own page size and margins), an OpenDocument file (.odt) for LibreOffice, RTF, a web page, Markdown or plain text
  - Create a new Word document from Create
- Old Word files (.doc, Word 97 to 2003) show their text, read-only, and can be saved as a PDF
- Opens and edits Excel workbooks (.xlsx):
  - Every sheet, with its tabs at the bottom, plus + to add a sheet. Numbers show in the file's own formats (thousands, decimals, %, currency, dates), with its bold, fills and column widths
  - Tap a cell to see its value or formula on the fx line above the grid, and type there to change it. Formulas that depend on it are worked out again straight away, across sheets too
  - The formulas it works out: + - * / ^ & and comparisons, SUM, AVERAGE, MIN, MAX, COUNT, COUNTA, COUNTBLANK, PRODUCT, MEDIAN, IF, IFERROR, IFNA, AND, OR, NOT, ROUND, ROUNDUP, ROUNDDOWN, INT, ABS, SQRT, POWER, MOD, PI, SUMIF, COUNTIF, AVERAGEIF, VLOOKUP, HLOOKUP, CONCATENATE, CONCAT, LEN, LEFT, RIGHT, MID, UPPER, LOWER, TRIM
  - Sort by a column (the header stays on top, and a total row below the data stays put), find across all sheets, undo and redo
  - Insert and delete rows and columns from the menu. Everything that points at cells moves with them, as in Excel: formulas on every sheet, named ranges, merged cells, column widths, row heights, links, conditional colours, validation, filters, comments, pictures, chart ranges and tables. A formula whose cell was deleted shows #REF!
  - Saving changes only the cells you edited and the results that changed. Everything else (charts, pictures, other sheets, styles) is written back as it was
  - Save as makes a PDF of the sheet as a drawn table, or a CSV of the sheet's values as shown. Create makes a new spreadsheet
- Shows PowerPoint presentations (.pptx and .ppsx), view-only:
  - Every slide as PowerPoint draws it: text with its bullets and fonts, shapes, pictures, tables, simple charts, SmartArt, and the backgrounds and colours that come from the deck's theme and layouts
  - Swipe between slides, or tap one in the strip along the bottom. Each slide's speaker notes show under it, and hidden slides are marked
  - Present plays the slides full screen in landscape. Tap the right side for the next slide and the left side for the one before; hidden slides are skipped, and Back ends the show
  - Find searches the slides and the speaker notes. Export makes a PDF with a page per slide, and Share sends the presentation itself
- Combine takes .docx, .xlsx and .pptx files as well as PDFs and pictures
- Create a new text file or Markdown note, and send text from another app's Share menu to MockOpen to keep it as a text file
- Home with your recent files, a Files tab with search and sort, a Tools tab, and Settings (default scan filter, shadow removal, signature, Quick Preview, clearing Recent)
- Quick Preview: a PDF opened from WhatsApp, Gmail or a file manager shows in a card over that app, with the app behind it blurred on Android 12+. From the card: Open in MockOpen, Share, Print, Open with another app, or one tap into PDF apps you pin in Settings. Password files unlock right in the card. Word, Excel, PowerPoint, CSV, Markdown, text and code files get the same card, drawn as the pages Save as PDF would make; for a long text file or a big sheet the card shows the start and says so. Older formats it can't read yet (.odt, .ods, .odp, .rtf, .xls, .ppt) say so in the card, with Open with still there. It can be turned off in Settings on Home
- Smooth continuous scrolling, pinch or double-tap to zoom
- Pen, highlighter, text, boxes, and a white "cover" tool for hiding or replacing text
- Text you add can be sans, serif or mono, bold or italic, aligned left, centre or right, and turned into a bulleted list
- Edit text: tap a line of the PDF's own text and change it. The old words are taken out of the page itself (not just covered), and the new ones go on the same line at the same size and colour, in the closest of MockOpen's fonts. Leave the line empty to delete it
- Crop pages: drag a frame over the page, or let Trim margins find the printed part. Crop one page or all of them; with all of them, Trim margins trims each page to its own printed part. Undo brings the whole page back
- Mark text: drag across a PDF's own words to highlight, underline or strike them out. The mark follows the lines of text, column by column
- Shapes: lines, arrows, ovals, clouds and polygons (tap each corner). Pen, boxes and shapes can be see-through, at 60% or 30%
- Marks for filling in paper forms that have no fields: tap to place a tick, cross or dot in one of three sizes, or drag a rounded box around an answer
- Draw your signature once and stamp it anywhere, or type your name in a script, classic or plain style. Typed signatures are saved as letter shapes, so they look the same in every PDF app
- Or sign a sheet of paper and take a photo of it (or choose one): MockOpen evens out the shadows, frames the ink, and traces it into a clean signature. A Faint pen / Dark pen only choice decides how light a stroke still counts
- Initials too, kept separately from the signature and placed smaller
- Digital signatures: sign a PDF with a digital ID so anyone can check who signed it and that nothing changed since. Make an ID on the phone, or import one you have as a .p12 or .pfx file. The ID lives in Android's key store, where its private key can't be copied out. The signature shows as a box with your name and the time, and Acrobat and other PDF apps can check it
- Opening a signed PDF checks its signatures: whether the file changed after signing, and who vouches for the signer (your own ID, an authority Android trusts, or nobody). Menu, Signatures shows the details, and MockOpen warns you before a save would break a signature
- Select a mark to move, edit or delete it, with undo and redo for everything
- Comments: tap the page with Comment to leave a note, answer someone else's, or record a voice comment. Menu, Comments lists them all. They are saved as real PDF comments, so Acrobat, Preview and other apps list them and can answer them. Your name on comments is set in Settings
- Highlights, drawings, boxes, lines, text boxes, sticky notes and stamps that other apps put in a PDF show up, and you can move, change or delete them like your own marks
- Search inside the document
- Copy a page to the clipboard as a picture, to paste into a chat or a document
- Home-screen shortcuts (long-press the icon): Open PDF, Images to PDF, Blank PDF
- Scans and combined files are saved in Documents/MockOpen
- Page organizer: rotate, reorder, duplicate, delete, extract pages to a new PDF
- Insert pages from another PDF, from photos, or blank pages
- Turn a set of photos into a PDF
- Save over the original, save as a new file, share, or print
- Fill in PDF forms: text fields, check boxes, radio buttons and lists. Tap a field with the View tool. Saving keeps the form fillable, or flattens it into the page if you ask
- Find form fields (in the menu) turns a flat form's blanks into real fields: lines to write on, empty boxes, and small squares to tick. Each is named after the words next to it ("Name", "Date of birth"), and Undo takes them all away
- Remembers what you type into forms and offers it again in fields like it, so your name, email and address are a tap away. It stays on the phone, and Settings can turn it off or forget it all
- Opens password-protected PDFs, and adds, changes or removes a password (AES-256) when you save
- Makes a smaller copy for upload limits: pick a level or a size in KB, optionally with grey pictures
- Saves every page as a JPEG into a folder you pick
- Save as other kinds (in the PDF menu) gathers the PDF's exports in one place. Saves a PDF as a Word document: paragraphs with their bold and italic, headings worked out from the text size, a new Word page for each PDF page, and scanned pages as pictures. Or as plain text, keeping the PDF's lines
- File info: pages, page size, PDF version, author, dates, password and form fields

## Building

You need the Android command-line tools (Homebrew `android-commandlinetools`), JDK 21 and Gradle. Then:

```
./build.sh            # makes MockOpen.apk
./build.sh install    # also installs it on a phone connected over USB
```

`build.sh` fails if the APK asks for internet, storage, phone-state or location permissions
(`tools/check_permissions.sh`). The one permission MockOpen asks for is the microphone, for voice comments, and only when you record one.

PDFs opened from other apps are copied to Documents/MockOpen. Copies made while the app was called
Folio stay in Documents/Folio, and the app still lists and reuses them.

## Honest limits

- The scanner's corner suggestion is a starting point. On a page that stands out from its desk it is usually right; on a white desk, with sheets overlapping, or with a hand over the page it often isn't, and you drag the corners. On 20 of my own photos of overlapping handwritten sheets it got about 12 right.
- Presentations can't be edited, only viewed, presented and exported.
- Present shows the slides as still pictures: no animations, transitions, video or sound. Links don't open.
- Charts are drawn simply (bars, lines, pies and doughnuts, without axis numbers or legends), and other chart kinds show an empty frame. WordArt, shadows, glow, 3-D and picture effects aren't drawn, and a few rare shapes show as rectangles.
- Fonts are matched to the phone's sans-serif, serif and monospace fonts, so a deck in a special font can wrap its lines a little differently from PowerPoint.
- Old .ppt files and OpenDocument .odp presentations don't open. Neither do .odt and .rtf documents, or older .xls and OpenDocument .ods spreadsheets. MockOpen shows what kind of file it is and offers Open with.
- In a spreadsheet, a formula using a function MockOpen doesn't know (XLOOKUP, dates, text formatting, finance and others) keeps the value Excel last saved, and Excel works it out again when it opens the file. If its inputs change in MockOpen, that value can be out of date until then. Named ranges and table references are the same.
- Spreadsheet cells can't be formatted yet (bold, colours, number formats). Rows and columns can't be inserted or deleted on a sheet with a pivot table, inside a table's columns, or through a table's header row; the last 20 row and column changes can be undone. Array formulas on a sheet whose rows or columns changed are saved as ordinary formulas. Merged cells show as separate cells, and charts, pictures, comments and conditional colours aren't shown (they stay in the file).
- Sorting moves rows whose formulas only use their own row. It stops at the first empty row or the first row with a formula that reads other rows.
- Very large sheets (millions of cells) may be too big for a phone's memory, and MockOpen says so.
- A Word document saved as another kind keeps its headings, lists, bold, italic, underline, strike, colours, links, tables and pictures, but not its fonts, headers, footers, footnotes, text boxes or table column widths (tables get equal columns in RTF and OpenDocument). Markdown and plain text leave the pictures out.
- Word documents are shown reflowed to the phone's width, not page by page as Word lays them out. Headers, footers, footnotes, text boxes, comments and columns aren't shown (they stay in the file). Table rows and columns can't be added or removed yet, only their text edited.
- In an edited paragraph, bookmarks, field codes and tracked changes are kept, but a link or a simple field's text becomes plain text if you type inside it. Spelling marks are dropped.
- Editing works one paragraph at a time, so a selection can't span two paragraphs.
- MockOpen reads .docx files written the usual way (Word, Google Docs, LibreOffice, Pages, most libraries). A file written with unusual XML prefixes says it can't be read rather than showing it wrong.
- Old .doc files show text only, with no formatting, pictures or table layout. Password-protected ones don't open.
- The code colours come from a simple pass over keywords, strings and comments, not a real parser, so unusual code can be coloured a bit wrong. It never changes the text.
- Text files over 1 MB open read-only, and files over 8 MB don't open as text.
- A CSV is shown as plain cells: no formulas, and nothing is worked out.
- If MockOpen can't write to a file it opened (some apps only let it read), Save puts a copy in Documents/MockOpen and says so.
- Your own marks (pen, highlights, text, shapes, signatures) are still burned into the page when you save: another app sees them as part of the page, not as separate annotations. Comments are the exception, saved as real comments.
- Annotations from other apps stay in the file as they were, unless you change or delete them; one you change is then burned into the page like your own marks. Anything MockOpen has no mark for (a stamp, say) is shown as a picture of itself, so it can be moved or deleted but not edited. Callout lines on text boxes, and cloud borders on other apps' boxes, aren't shown.
- Voice comments are stored in the PDF as attached audio files. Apps that don't know MockOpen's comments show them as a paperclip you can open. Recording needs the microphone, which MockOpen asks for the first time you record and never before.
- Edit text works a line at a time, and the new words are a text box in MockOpen's sans, serif or mono, not the file's own font, so a line in an unusual typeface changes look, and a longer line doesn't push the rest of the paragraph along. Lines that run up or down the page, text on scans, and the hidden text layer of scanned PDFs can't be edited. Text inside a drawn object (a form XObject) is covered with white rather than taken out, so a copy-and-paste from the saved file can still find it.
- Added text uses fonts already on the phone (Roboto, Noto Serif, Droid Sans Mono), so Latin, Greek and Cyrillic work. Scripts those fonts don't cover (Devanagari, Telugu, CJK) turn into "?" when saved. Sans and Serif have real bold and italic letters (MockOpen carries its own Roboto in four styles). Mono has none on the phone, so its bold and italic are made by thickening and leaning the regular letters.
- Cropping changes the page's crop box: what's outside is hidden, not deleted, and another app could show it again. Trim margins looks for anything that isn't near-white, so a scan with a grey edge or a page with a coloured background isn't trimmed much.
- Form fields that use the PDF's standard fonts only take Latin letters. Saving a name like "Zoë Ωmega" into one fails with a message saying so.
- PDF to Word gives text you can edit, not a copy of the layout. Columns side by side come out one after another, tables come out as lines of text, running headers and page numbers stay in the text, and the fonts are Word's own. Scanned pages come out as pictures, since MockOpen doesn't read text from pictures. A word broken with a hyphen at the end of a line is joined back up, which now and then also joins a real hyphenated word ("well-known") that happened to break there.
- Mark text needs the page's own text, so it doesn't work on scans (the Highlight pen does). It follows the order the text is stored in the file, which is column by column in almost every PDF; in a file that stores its text in an odd order, a drag can mark more than the words between your fingers.
- "Make a smaller copy" only shrinks pictures and scans. A PDF that is mostly text stays about the same size, and MockOpen says so.
- Forms are read in the background after a file opens. On Android 15 and newer, files without a form are skipped. On older versions every file is read once, which briefly uses more memory on very large PDFs.
- Form buttons that run scripts are shown but can't be used. An empty signature field that came with the file isn't filled when you sign: the digital signature gets its own box where you tap.
- An ID you make on the phone proves the file wasn't changed after you signed it, but not who you are: other apps will say the signer is unknown unless the reader trusts your certificate (Settings, Digital IDs, Share certificate sends it). For a signature other people's apps trust straight away, import an ID from a certificate authority.
- MockOpen trusts the authorities Android trusts for secure websites. Few of them issue document-signing IDs, so a signature Acrobat calls trusted (through Adobe's own list) can show in MockOpen as issued by an authority it can't confirm. MockOpen doesn't check whether an ID was revoked, and doesn't add a time stamp from a time server (it has no internet access), so the signing time is the phone's clock.
- Signing writes a new signed copy; signing a password-protected PDF isn't supported yet. IDs live only on this phone and are lost if the app is uninstalled, and an ID made on the phone can't be exported. Signatures of older kinds (adbe.pkcs7.sha1, adbe.x509.rsa_sha1) and time stamps are listed but not checked.
- Find form fields looks at the page's picture, not its meaning. It finds underlines (drawn or typed as ____), empty boxes and small squares; it misses blanks made of dots or spaces, and it can take a table's empty cells or a decorative box for fields. Pages that already have fields are left alone. It writes a copy of the file with the fields added, so a signed PDF loses its signature.
- A signature from a photo works best with a dark pen on plain paper. Lined or squared paper, a pen close to the paper's colour, or a photo taken at a steep angle leaves lines or gaps you'd need to frame out.
- Form suggestions match fields by name, so a field called "Text1" learns from other fields called "Text1". Long answers and answers with more than one line aren't remembered.
- Search only finds text that's actually in the PDF. Scanned pages have none until there's OCR.
- You can't select and copy text by dragging yet. "Copy text of this page" in the menu copies the whole page.
