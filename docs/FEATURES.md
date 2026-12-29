# Everything MockOpen does

The full list, with the details. The short, friendlier version is in the [README](../README.md), and what it can't do is in [LIMITS.md](LIMITS.md).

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

## Where files go

PDFs opened from other apps are copied to Documents/MockOpen. Copies made while the app was called Folio stay in Documents/Folio, and the app still lists and reuses them, as long as it hasn't been uninstalled since. The app ID is still `app.folio`, but installs from before 29 December 2026 were signed with a different key and have to be uninstalled once before this one goes on.
