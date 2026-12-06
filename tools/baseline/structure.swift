// Prints the structure of every page, read from the raw PDF dictionaries: <pdf>
// page, /Rotate as written, MediaBox, CropBox (or "-" when absent), annotation count and subtypes.
import CoreGraphics
import Foundation

func box(_ d: CGPDFDictionaryRef, _ key: String) -> String {
    var arr: CGPDFArrayRef?
    guard CGPDFDictionaryGetArray(d, key, &arr), let a = arr else { return "-" }
    var vals: [String] = []
    for i in 0..<CGPDFArrayGetCount(a) {
        var r: CGPDFReal = 0
        if CGPDFArrayGetNumber(a, i, &r) { vals.append(String(format: "%g", Double(r))) }
    }
    return "[" + vals.joined(separator: " ") + "]"
}

guard CommandLine.arguments.count == 2,
      let doc = CGPDFDocument(URL(fileURLWithPath: CommandLine.arguments[1]) as CFURL) else {
    FileHandle.standardError.write("usage: structure <pdf>\n".data(using: .utf8)!); exit(2)
}
print("pages \(doc.numberOfPages)")
for n in 1...doc.numberOfPages {
    let d = doc.page(at: n)!.dictionary!
    var rot: CGPDFInteger = 0
    let rotS = CGPDFDictionaryGetInteger(d, "Rotate", &rot) ? "\(rot)" : "-"
    var annots: CGPDFArrayRef?
    var types: [String] = []
    if CGPDFDictionaryGetArray(d, "Annots", &annots), let a = annots {
        for i in 0..<CGPDFArrayGetCount(a) {
            var ad: CGPDFDictionaryRef?
            var st: UnsafePointer<CChar>?
            if CGPDFArrayGetDictionary(a, i, &ad), let ad, CGPDFDictionaryGetName(ad, "Subtype", &st), let st {
                types.append(String(cString: st))
            } else { types.append("?") }
        }
    }
    print("p\(n) rotate=\(rotS) media=\(box(d, "MediaBox")) crop=\(box(d, "CropBox")) annots=\(types.count)\(types.isEmpty ? "" : " " + types.sorted().joined(separator: ","))")
}
