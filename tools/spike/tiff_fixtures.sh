#!/bin/sh
# Writes TIFF test files for spike E into $1 (default: tools/spike/out-tiff), using libtiff's own tools
# (brew install libtiff). Each image is lopsided (red top left, green top right, blue bottom left, a dark F)
# so a flipped or rotated decode is obvious. Reference PNGs come from macOS ImageIO via sips.
set -e
OUT=${1:-$(dirname "$0")/out-tiff}; mkdir -p "$OUT"; cd "$OUT"
python3 -I - <<'PY'
W, H = 600, 400
def px(x, y):
    if x < 80 and y < 80: return (220, 30, 30)
    if x >= W - 80 and y < 80: return (30, 160, 50)
    if x < 80 and y >= H - 80: return (30, 60, 220)
    if (150 <= x < 190 and 100 <= y < 320) or (190 <= x < 350 and 100 <= y < 140) or (190 <= x < 300 and 190 <= y < 230):
        return (40, 40, 40)
    return ((x * 255) // W, (y * 255) // H, 160)
rgb = bytearray(); gray = bytearray(); bw = bytearray(); rgb16 = bytearray()
for y in range(H):
    row = 0; bits = 0
    for x in range(W):
        r, g, b = px(x, y); rgb += bytes((r, g, b))
        l = (r * 30 + g * 59 + b * 11) // 100; gray.append(l)
        for c in (r, g, b): rgb16 += bytes((c, c))  # 16-bit big-endian, same value in both bytes
        row = (row << 1) | (1 if l < 128 else 0); bits += 1
        if bits == 8: bw.append(row); row = 0; bits = 0
open("base.ppm", "wb").write(b"P6 %d %d 255\n" % (W, H) + rgb)
open("base16.ppm", "wb").write(b"P6 %d %d 65535\n" % (W, H) + rgb16)
open("base.pgm", "wb").write(b"P5 %d %d 255\n" % (W, H) + gray)
open("base.pbm", "wb").write(b"P4 %d %d\n" % (W, H) + bw)
PY
ppm2tiff -c none base.ppm rgb-none.tif
ppm2tiff -c none base16.ppm rgb16-none.tif 2>/dev/null || echo "16-bit: ppm2tiff refused" >&2
ppm2tiff -c none base.pgm gray-none.tif
ppm2tiff -c none base.pbm bw-none.tif
tiffcp -c lzw rgb-none.tif rgb-lzw.tif
tiffcp -c lzw:2 rgb-none.tif rgb-lzw-predictor.tif
tiffcp -c zip rgb-none.tif rgb-deflate.tif
tiffcp -c zip:2 rgb-none.tif rgb-deflate-predictor.tif
tiffcp -c packbits rgb-none.tif rgb-packbits.tif
tiffcp -c jpeg:90 -r 16 -p contig rgb-none.tif rgb-jpeg.tif
tiffcp -c jpeg:r:90 -r 16 -p contig rgb-none.tif rgb-jpeg-rgbcolor.tif
tiffcp -c lzw -t -w 128 -l 128 rgb-none.tif rgb-tiled-lzw.tif
tiffcp -c lzw gray-none.tif gray-lzw.tif
tiffcp -c g4 bw-none.tif bw-g4.tif
tiffcp -c g3 bw-none.tif bw-g3.tif
tiffmedian -c lzw rgb-none.tif palette-lzw.tif
tiffcp rgb-lzw.tif gray-lzw.tif bw-g4.tif multipage-3.tif
for f in rgb-none gray-none bw-none palette-lzw; do sips -s format png "$f.tif" --out "ref-$f.png" >/dev/null; done
rm -f base.ppm base16.ppm base.pgm base.pbm
for f in *.tif; do printf "%-26s %7s bytes  " "$f" "$(stat -f %z "$f")"; tiffinfo "$f" 2>/dev/null | grep -E "Compression Scheme|Photometric" | sed 's/^ *//' | paste -sd' ' -; done
echo "pages in multipage-3.tif: $(tiffinfo multipage-3.tif 2>/dev/null | grep -c 'TIFF Directory')"
