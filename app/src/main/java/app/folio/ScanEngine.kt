package app.folio

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.media.ExifInterface
import java.io.File
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** The five looks a scanned page can have. */
enum class ScanFilter(val label: String) {
    Original("Original"), Auto("Auto"), Grayscale("Grayscale"), Whiteboard("Whiteboard"), BlackWhite("B&W"),
}

/**
 * The scanner's picture work, in plain Kotlin: find a page's corners (a suggestion the user corrects),
 * straighten it, and clean it up. No ML and no native code; spike G showed a live detector isn't worth
 * its size, so detection only has to give a good starting point.
 *
 * Corners are 8 floats, x and y of top-left, top-right, bottom-right, bottom-left, each 0..1 of the photo.
 */
object ScanEngine {
    /** The longest side a straightened page is kept at: about 200 dpi for A4. */
    const val PAGE_SIDE = 2400

    /** The default when nothing is found: the photo with a small margin. */
    val FULL = floatArrayOf(0.04f, 0.04f, 0.96f, 0.04f, 0.96f, 0.96f, 0.04f, 0.96f)

    /** A photo, turned upright by its EXIF tag, with its longer side at most [maxSide]. */
    fun load(file: File, maxSide: Int): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, o)
        if (o.outWidth <= 0) return null
        var sample = 1
        while (max(o.outWidth, o.outHeight) / (sample * 2) >= maxSide) sample *= 2
        val raw = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        val deg = runCatching {
            when (ExifInterface(file.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90
                ExifInterface.ORIENTATION_ROTATE_180 -> 180
                ExifInterface.ORIENTATION_ROTATE_270 -> 270
                else -> 0
            }
        }.getOrDefault(0)
        val scale = min(1f, maxSide.toFloat() / max(raw.width, raw.height))
        if (deg == 0 && scale >= 1f) return raw
        val m = Matrix().apply { postScale(scale, scale); postRotate(deg.toFloat()) }
        return Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, m, true).also { if (it !== raw) raw.recycle() }
    }

    // ---------------------------------------------------------------- corners

    /**
     * Suggests the page's corners. The page is taken to be the biggest bright region (paper is lighter
     * than most desks); its outline is reduced to the four-cornered shape that covers most of it. When
     * that doesn't look like a page, it returns [FULL] and the user drags the corners.
     */
    fun detect(photo: Bitmap): FloatArray {
        val s = 360f / max(photo.width, photo.height)
        val small = Bitmap.createScaledBitmap(photo, max(1, (photo.width * s).roundToInt()), max(1, (photo.height * s).roundToInt()), true)
        val w = small.width; val h = small.height
        val px = IntArray(w * h); small.getPixels(px, 0, w, 0, 0, w, h)
        if (small !== photo) small.recycle()
        val r = blur(IntArray(w * h) { px[it] shr 16 and 255 }, w, h, 1)
        val g = blur(IntArray(w * h) { px[it] shr 8 and 255 }, w, h, 1)
        val b = blur(IntArray(w * h) { px[it] and 255 }, w, h, 1)
        val gray = IntArray(w * h) { (r[it] * 299 + g[it] * 587 + b[it] * 114) / 1000 }

        // Two ways to tell page from desk: paper is brighter than most desks, and it differs in colour
        // from the desk, which is what the photo's edges mostly show. Each gives a candidate outline.
        val border = (0 until w * h).filter { val x = it % w; val y = it / w; x < w / 25 || x >= w - w / 25 || y < h / 25 || y >= h - h / 25 }
        fun median(ch: IntArray) = border.map { ch[it] }.sorted()[border.size / 2]
        val dr = median(r); val dg = median(g); val db = median(b)
        val dist = IntArray(w * h) { (abs(r[it] - dr) + abs(g[it] - dg) + abs(b[it] - db)).coerceAtMost(255) }

        val candidates = listOf(gray, dist).mapNotNull { v ->
            val t = otsu(v)
            if (v === dist && t < 14) return@mapNotNull null // the page is the desk's colour
            outline(BooleanArray(w * h) { v[it] > t }, w, h)
        }
        val best = candidates.maxByOrNull { it.second } ?: return FULL.copyOf()
        val ordered = order(best.first)
        return FloatArray(8) { i -> if (i % 2 == 0) (ordered[i / 2].first / (w - 1)).coerceIn(0f, 1f) else (ordered[i / 2].second / (h - 1)).coerceIn(0f, 1f) }
    }

    /**
     * The page's four corners in [mask] and how page-like they are (0..1), or null. The gaps text lines
     * leave in the paper are closed and holes filled first, so the page is one region.
     */
    private fun outline(raw: BooleanArray, w: Int, h: Int): Pair<List<Pair<Float, Float>>, Float>? {
        val mask = fillHoles(erode(dilate(raw, w, h, 2), w, h, 2), w, h)
        val region = largestRegion(mask, w, h) ?: return null
        if (region.size < w * h * 0.10 || region.size > w * h * 0.985) return null
        val hull = hull(region.map { (it % w).toFloat() to (it / w).toFloat() })
        if (hull.size < 4) return null
        val quad = bestQuad(hull)
        val quadArea = polyArea(quad); val hullArea = polyArea(hull)
        if (quadArea <= 0f) return null
        val fill = region.size / quadArea   // a page fills its quadrilateral
        val square = quadArea / hullArea    // and its outline has four corners
        if (fill < 0.80f || square < 0.85f) return null
        return quad to (minOf(1f, fill) * square * kotlin.math.sqrt(region.size / (w * h).toFloat()))
    }

    private fun dilate(m: BooleanArray, w: Int, h: Int, r: Int) = morph(m, w, h, r, true)
    private fun erode(m: BooleanArray, w: Int, h: Int, r: Int) = morph(m, w, h, r, false)

    /** Square dilation (any set within [r]) or erosion (all set within [r]), separably. */
    private fun morph(m: BooleanArray, w: Int, h: Int, r: Int, grow: Boolean): BooleanArray {
        val a = BooleanArray(w * h); val out = BooleanArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            var v = !grow
            for (dx in -r..r) { val nx = (x + dx).coerceIn(0, w - 1); if (m[y * w + nx] == grow) { v = grow; break } }
            a[y * w + x] = v
        }
        for (y in 0 until h) for (x in 0 until w) {
            var v = !grow
            for (dy in -r..r) { val ny = (y + dy).coerceIn(0, h - 1); if (a[ny * w + x] == grow) { v = grow; break } }
            out[y * w + x] = v
        }
        return out
    }

    /** Sets every unset pixel that can't reach the photo's edge through unset pixels. */
    private fun fillHoles(m: BooleanArray, w: Int, h: Int): BooleanArray {
        val outside = BooleanArray(w * h); val stack = IntArray(w * h); var sp = 0
        fun push(p: Int) { if (!m[p] && !outside[p]) { outside[p] = true; stack[sp++] = p } }
        for (x in 0 until w) { push(x); push((h - 1) * w + x) }
        for (y in 0 until h) { push(y * w); push(y * w + w - 1) }
        while (sp > 0) {
            val p = stack[--sp]; val x = p % w; val y = p / w
            if (x > 0) push(p - 1); if (x < w - 1) push(p + 1); if (y > 0) push(p - w); if (y < h - 1) push(p + w)
        }
        return BooleanArray(w * h) { m[it] || !outside[it] }
    }

    private fun luma(c: Int) = ((c shr 16 and 255) * 299 + (c shr 8 and 255) * 587 + (c and 255) * 114) / 1000

    /** A box blur of radius [r], run twice (close to a Gaussian). */
    private fun blur(src: IntArray, w: Int, h: Int, r: Int): IntArray {
        val a = src.copyOf(); val b = IntArray(w * h)
        repeat(2) {
            for (y in 0 until h) { var sum = 0; var n = 0
                for (x in -r until w + r) {
                    if (x + r < w) { sum += a[y * w + x + r]; n++ }
                    if (x - r - 1 >= 0) { sum -= a[y * w + x - r - 1]; n-- }
                    if (x in 0 until w) b[y * w + x] = sum / max(1, n)
                } }
            for (x in 0 until w) { var sum = 0; var n = 0
                for (y in -r until h + r) {
                    if (y + r < h) { sum += b[(y + r) * w + x]; n++ }
                    if (y - r - 1 >= 0) { sum -= b[(y - r - 1) * w + x]; n-- }
                    if (y in 0 until h) a[y * w + x] = sum / max(1, n)
                } }
        }
        return a
    }

    /** The grey level that best splits [v] into dark and light (Otsu's method). */
    fun otsu(v: IntArray): Int {
        val hist = IntArray(256); v.forEach { hist[it.coerceIn(0, 255)]++ }
        val total = v.size.toDouble(); var sumAll = 0.0
        for (i in 0..255) sumAll += i * hist[i].toDouble()
        var wB = 0.0; var sumB = 0.0; var best = 0.0; var t = 127
        for (i in 0..255) {
            wB += hist[i]; if (wB == 0.0) continue
            val wF = total - wB; if (wF == 0.0) break
            sumB += i * hist[i].toDouble()
            val mB = sumB / wB; val mF = (sumAll - sumB) / wF
            val between = wB * wF * (mB - mF) * (mB - mF)
            if (between > best) { best = between; t = i }
        }
        return t
    }

    private fun largestRegion(mask: BooleanArray, w: Int, h: Int): IntArray? {
        val seen = BooleanArray(mask.size); var best: IntArray? = null
        val stack = IntArray(mask.size)
        for (start in mask.indices) {
            if (!mask[start] || seen[start]) continue
            var sp = 0; stack[sp++] = start; seen[start] = true
            val members = ArrayList<Int>()
            while (sp > 0) {
                val p = stack[--sp]; members.add(p)
                val x = p % w; val y = p / w
                if (x > 0 && mask[p - 1] && !seen[p - 1]) { seen[p - 1] = true; stack[sp++] = p - 1 }
                if (x < w - 1 && mask[p + 1] && !seen[p + 1]) { seen[p + 1] = true; stack[sp++] = p + 1 }
                if (y > 0 && mask[p - w] && !seen[p - w]) { seen[p - w] = true; stack[sp++] = p - w }
                if (y < h - 1 && mask[p + w] && !seen[p + w]) { seen[p + w] = true; stack[sp++] = p + w }
            }
            if (members.size > (best?.size ?: 0)) best = members.toIntArray()
        }
        return best
    }

    private fun cross(o: Pair<Float, Float>, a: Pair<Float, Float>, b: Pair<Float, Float>) =
        (a.first - o.first) * (b.second - o.second) - (a.second - o.second) * (b.first - o.first)

    /** Convex hull (monotone chain), counter-clockwise in image coordinates' sense of the maths. */
    fun hull(points: List<Pair<Float, Float>>): List<Pair<Float, Float>> {
        val p = points.distinct().sortedWith(compareBy({ it.first }, { it.second }))
        if (p.size < 3) return p
        val lower = ArrayList<Pair<Float, Float>>()
        for (q in p) { while (lower.size >= 2 && cross(lower[lower.size - 2], lower.last(), q) <= 0) lower.removeAt(lower.size - 1); lower.add(q) }
        val upper = ArrayList<Pair<Float, Float>>()
        for (q in p.asReversed()) { while (upper.size >= 2 && cross(upper[upper.size - 2], upper.last(), q) <= 0) upper.removeAt(upper.size - 1); upper.add(q) }
        return lower.dropLast(1) + upper.dropLast(1)
    }

    fun polyArea(p: List<Pair<Float, Float>>): Float {
        var a = 0f
        for (i in p.indices) { val j = (i + 1) % p.size; a += p[i].first * p[j].second - p[j].first * p[i].second }
        return abs(a) / 2
    }

    /** The four hull points enclosing the most area, found by improving one corner at a time. */
    private fun bestQuad(hull: List<Pair<Float, Float>>): List<Pair<Float, Float>> {
        val n = hull.size
        var idx = intArrayOf(
            hull.indices.minBy { hull[it].first + hull[it].second },
            hull.indices.maxBy { hull[it].first - hull[it].second },
            hull.indices.maxBy { hull[it].first + hull[it].second },
            hull.indices.minBy { hull[it].first - hull[it].second },
        ).sorted().toIntArray()
        fun area(ix: IntArray) = polyArea(ix.sorted().map { hull[it] })
        var best = area(idx)
        repeat(4) {
            for (k in 0..3) for (c in 0 until n) {
                if (c in idx) continue
                val t = idx.copyOf().also { it[k] = c }
                val a = area(t)
                if (a > best) { best = a; idx = t }
            }
        }
        return idx.sorted().map { hull[it] }
    }

    /** Top-left, top-right, bottom-right, bottom-left. */
    private fun order(q: List<Pair<Float, Float>>): List<Pair<Float, Float>> {
        val tl = q.minBy { it.first + it.second }; val br = q.maxBy { it.first + it.second }
        val rest = q.filter { it !== tl && it !== br }
        val tr = rest.maxByOrNull { it.first - it.second } ?: q[1]
        val bl = rest.firstOrNull { it !== tr } ?: q[3]
        return listOf(tl, tr, br, bl)
    }

    /** The same corners, listed from the next corner round, so the straightened page turns 90° right. */
    fun turn(c: FloatArray): FloatArray = FloatArray(8) { c[(it + 6) % 8] }

    // ---------------------------------------------------------------- straighten

    /** The quadrilateral [c] of [photo], straightened to a rectangle with its own proportions. */
    fun warp(photo: Bitmap, c: FloatArray, maxSide: Int = PAGE_SIDE): Bitmap {
        val p = FloatArray(8) { if (it % 2 == 0) c[it] * photo.width else c[it] * photo.height }
        fun d(a: Int, b: Int) = hypot(p[2 * a] - p[2 * b], p[2 * a + 1] - p[2 * b + 1])
        var w = max(d(0, 1), d(3, 2)); var h = max(d(0, 3), d(1, 2))
        val s = min(1f, maxSide / max(w, h)); w *= s; h *= s
        val out = Bitmap.createBitmap(max(1, w.roundToInt()), max(1, h.roundToInt()), Bitmap.Config.ARGB_8888)
        val m = Matrix()
        m.setPolyToPoly(p, 0, floatArrayOf(0f, 0f, w, 0f, w, h, 0f, h), 0, 4)
        Canvas(out).drawBitmap(photo, m, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
        return out
    }

    // ---------------------------------------------------------------- filters

    /** [page] with [filter] applied, and shadows evened out first when [shadows] is set. A new bitmap. */
    fun filter(page: Bitmap, filter: ScanFilter, shadows: Boolean): Bitmap {
        val w = page.width; val h = page.height
        val px = IntArray(w * h); page.getPixels(px, 0, w, 0, 0, w, h)
        if (shadows) removeShadows(px, w, h)
        when (filter) {
            ScanFilter.Original -> {}
            ScanFilter.Auto -> { stretch(px, 0.01, 0.97); saturate(px, 1.2f) }
            ScanFilter.Grayscale -> { toGray(px); stretch(px, 0.01, 0.97) }
            ScanFilter.Whiteboard -> { stretch(px, 0.02, 0.80); saturate(px, 1.5f) }
            ScanFilter.BlackWhite -> {
                // One threshold for the page keeps bold headings solid; comparing with the neighbourhood
                // also keeps thin, light lines (table rules, pencil) that the page-wide one drops.
                val g = IntArray(px.size) { luma(px[it]) }
                val t = otsu(g)
                val local = blur(g, w, h, max(4, max(w, h) / 60))
                for (i in px.indices) px[i] = if (g[i] <= t || g[i] < local[i] * 0.86f) BLACK else WHITE
            }
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }

    private const val WHITE = -0x1
    private const val BLACK = -0x1000000

    /**
     * Divides each colour by the paper's local brightness, so a shadow or a lamp's falloff turns white
     * like the rest of the page. The paper's brightness is the brightest colour in blocks bigger than a
     * letter, smoothed and scaled back up.
     */
    internal fun removeShadows(px: IntArray, w: Int, h: Int) {
        val block = max(8, max(w, h) / 48)
        val bw = (w + block - 1) / block; val bh = (h + block - 1) / block
        val bg = Array(3) { IntArray(bw * bh) }
        for (y in 0 until h) for (x in 0 until w) {
            val c = px[y * w + x]; val b = (y / block) * bw + x / block
            bg[0][b] = max(bg[0][b], c shr 16 and 255); bg[1][b] = max(bg[1][b], c shr 8 and 255); bg[2][b] = max(bg[2][b], c and 255)
        }
        // spread the brightest values one block further (text near a block's edge), then smooth
        val smooth = Array(3) { ch ->
            val grown = IntArray(bw * bh) { i -> val bx = i % bw; val by = i / bw; var m = 0
                for (dy in -1..1) for (dx in -1..1) { val nx = bx + dx; val ny = by + dy
                    if (nx in 0 until bw && ny in 0 until bh) m = max(m, bg[ch][ny * bw + nx]) }
                m }
            blur(grown, bw, bh, 1)
        }
        val small = Bitmap.createBitmap(IntArray(bw * bh) { i ->
            (255 shl 24) or (smooth[0][i].coerceIn(1, 255) shl 16) or (smooth[1][i].coerceIn(1, 255) shl 8) or smooth[2][i].coerceIn(1, 255)
        }, bw, bh, Bitmap.Config.ARGB_8888)
        val big = Bitmap.createScaledBitmap(small, w, h, true); small.recycle()
        val back = IntArray(w * h); big.getPixels(back, 0, w, 0, 0, w, h); big.recycle()
        for (i in px.indices) {
            val c = px[i]; val b = back[i]
            val r = min(255, (c shr 16 and 255) * 255 / max(1, b shr 16 and 255))
            val g = min(255, (c shr 8 and 255) * 255 / max(1, b shr 8 and 255))
            val bl = min(255, (c and 255) * 255 / max(1, b and 255))
            px[i] = (255 shl 24) or (r shl 16) or (g shl 8) or bl
        }
    }

    /** Spreads brightness so the [lo] darkest share turns black and everything above the [hi] share white. */
    private fun stretch(px: IntArray, lo: Double, hi: Double) {
        val hist = IntArray(256); px.forEach { hist[luma(it)]++ }
        fun at(f: Double): Int { var n = 0; val want = px.size * f; for (i in 0..255) { n += hist[i]; if (n >= want) return i }; return 255 }
        val a = at(lo); val b = max(a + 1, at(hi))
        val lut = IntArray(256) { ((it - a) * 255 / (b - a)).coerceIn(0, 255) }
        for (i in px.indices) { val c = px[i]
            px[i] = (255 shl 24) or (lut[c shr 16 and 255] shl 16) or (lut[c shr 8 and 255] shl 8) or lut[c and 255] }
    }

    private fun toGray(px: IntArray) { for (i in px.indices) { val g = luma(px[i]); px[i] = (255 shl 24) or (g shl 16) or (g shl 8) or g } }

    private fun saturate(px: IntArray, k: Float) {
        for (i in px.indices) { val c = px[i]; val g = luma(c)
            fun ch(v: Int) = (g + (v - g) * k).roundToInt().coerceIn(0, 255)
            px[i] = (255 shl 24) or (ch(c shr 16 and 255) shl 16) or (ch(c shr 8 and 255) shl 8) or ch(c and 255) }
    }
}
