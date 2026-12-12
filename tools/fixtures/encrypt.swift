// Writes password-protected copies of a PDF with macOS PDFKit, so pdfbox-android is tested on files it
// didn't write itself (first written for spike F).  swift tools/fixtures/encrypt.swift in.pdf out-dir
import PDFKit
let a = CommandLine.arguments
let doc = PDFDocument(url: URL(fileURLWithPath: a[1]))!
let dir = URL(fileURLWithPath: a[2])
func w(_ name: String, _ opts: [PDFDocumentWriteOption: Any]) {
    let ok = doc.write(to: dir.appendingPathComponent(name), withOptions: opts)
    print(name, ok ? "written" : "FAILED")
}
w("pdfkit-user.pdf", [.userPasswordOption: "open sesame", .ownerPasswordOption: "owner pw"])
w("pdfkit-owner-only.pdf", [.ownerPasswordOption: "owner pw"])
