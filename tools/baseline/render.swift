// Renders every page of a PDF to PNG with PDFKit: <pdf> <outdir> <prefix>
// Writes <prefix>-p<N>.png at a fixed 900 px on the long side. Same code before and after every refactor step.
import AppKit
import PDFKit

let args = CommandLine.arguments
guard args.count == 4, let doc = PDFDocument(url: URL(fileURLWithPath: args[1])) else {
    FileHandle.standardError.write("usage: render <pdf> <outdir> <prefix>\n".data(using: .utf8)!); exit(2)
}
for i in 0..<doc.pageCount {
    let page = doc.page(at: i)!
    var b = page.bounds(for: .cropBox).size
    if page.rotation % 180 != 0 { b = CGSize(width: b.height, height: b.width) }
    let scale = 900 / max(b.width, b.height)
    let w = Int((b.width * scale).rounded()), h = Int((b.height * scale).rounded())
    let rep = NSBitmapImageRep(bitmapDataPlanes: nil, pixelsWide: w, pixelsHigh: h, bitsPerSample: 8,
                               samplesPerPixel: 4, hasAlpha: true, isPlanar: false,
                               colorSpaceName: .deviceRGB, bytesPerRow: 0, bitsPerPixel: 0)!
    let ctx = NSGraphicsContext(bitmapImageRep: rep)!
    let cg = ctx.cgContext
    cg.setFillColor(NSColor.white.cgColor); cg.fill(CGRect(x: 0, y: 0, width: w, height: h))
    cg.scaleBy(x: scale, y: scale)
    page.draw(with: .cropBox, to: cg)  // applies the page's rotation
    let url = URL(fileURLWithPath: args[2]).appendingPathComponent("\(args[3])-p\(i + 1).png")
    try! rep.representation(using: .png, properties: [:])!.write(to: url)
}
print(doc.pageCount)
