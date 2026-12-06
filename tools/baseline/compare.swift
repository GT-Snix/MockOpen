// Pixel diff of two PNGs: <a.png> <b.png> <side-by-side-out.png>
// A pixel differs when any channel differs by more than 24. Reports the share of differing pixels and the
// largest 8-connected blob. PASS when share < 0.5% and largest blob < 400 px. On FAIL writes a side-by-side image.
import AppKit

func pixels(_ path: String) -> (Int, Int, [UInt8])? {
    guard let img = NSImage(contentsOfFile: path),
          let cg = img.cgImage(forProposedRect: nil, context: nil, hints: nil) else { return nil }
    let w = cg.width, h = cg.height
    var buf = [UInt8](repeating: 0, count: w * h * 4)
    let ctx = CGContext(data: &buf, width: w, height: h, bitsPerComponent: 8, bytesPerRow: w * 4,
                        space: CGColorSpaceCreateDeviceRGB(), bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)!
    ctx.draw(cg, in: CGRect(x: 0, y: 0, width: w, height: h))
    return (w, h, buf)
}

let a = CommandLine.arguments
guard a.count == 4, let (w1, h1, p1) = pixels(a[1]), let (w2, h2, p2) = pixels(a[2]) else {
    print("FAIL unreadable"); exit(1)
}
if w1 != w2 || h1 != h2 { print("FAIL size \(w1)x\(h1) vs \(w2)x\(h2)"); exit(1) }
var diff = [Bool](repeating: false, count: w1 * h1)
var count = 0
for i in 0..<(w1 * h1) {
    let o = i * 4
    if abs(Int(p1[o]) - Int(p2[o])) > 24 || abs(Int(p1[o + 1]) - Int(p2[o + 1])) > 24 || abs(Int(p1[o + 2]) - Int(p2[o + 2])) > 24 {
        diff[i] = true; count += 1
    }
}
var seen = [Bool](repeating: false, count: w1 * h1)
var largest = 0
for s in 0..<(w1 * h1) where diff[s] && !seen[s] {
    var stack = [s]; seen[s] = true; var size = 0
    while let i = stack.popLast() {
        size += 1
        let x = i % w1, y = i / w1
        for dy in -1...1 { for dx in -1...1 {
            let nx = x + dx, ny = y + dy
            if nx < 0 || ny < 0 || nx >= w1 || ny >= h1 { continue }
            let j = ny * w1 + nx
            if diff[j] && !seen[j] { seen[j] = true; stack.append(j) }
        } }
    }
    largest = max(largest, size)
}
let share = Double(count) / Double(w1 * h1) * 100
let pass = share < 0.5 && largest < 400
print(String(format: "%@ diff=%.3f%% largest_blob=%d", pass ? "PASS" : "FAIL", share, largest))
if !pass {
    let out = NSImage(size: NSSize(width: w1 * 3, height: h1))
    out.lockFocus()
    NSImage(contentsOfFile: a[1])!.draw(in: NSRect(x: 0, y: 0, width: w1, height: h1))
    NSImage(contentsOfFile: a[2])!.draw(in: NSRect(x: w1, y: 0, width: w1, height: h1))
    NSColor.white.setFill(); NSRect(x: w1 * 2, y: 0, width: w1, height: h1).fill()
    NSColor.red.setFill()
    for i in 0..<(w1 * h1) where diff[i] { NSRect(x: w1 * 2 + i % w1, y: h1 - 1 - i / w1, width: 1, height: 1).fill() }
    out.unlockFocus()
    let rep = NSBitmapImageRep(data: out.tiffRepresentation!)!
    try! rep.representation(using: .png, properties: [:])!.write(to: URL(fileURLWithPath: a[3]))
}
exit(pass ? 0 : 1)
