package app.folio

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Turning a picture of ink into outlines, for a signature taken from a photo: which pixels are ink, dropping
 * specks, and tracing the edges of what is left as closed outlines that are filled even-odd (so the holes
 * in letters stay open), like a typed signature.
 */
object Trace {
    /** Ink where the grey level ([gray], 0 black to 255 white) is below [threshold]. */
    fun ink(gray: IntArray, threshold: Int): BooleanArray = BooleanArray(gray.size) { gray[it] < threshold }

    /** Removes groups of touching ink pixels smaller than [minPixels]: dust, paper texture, noise. */
    fun clean(mask: BooleanArray, w: Int, h: Int, minPixels: Int): BooleanArray {
        val out = mask.copyOf()
        val seen = BooleanArray(mask.size)
        val stack = IntArray(mask.size)
        val group = ArrayList<Int>()
        for (s in mask.indices) {
            if (!mask[s] || seen[s]) continue
            group.clear()
            var top = 0; stack[top++] = s; seen[s] = true
            while (top > 0) {
                val i = stack[--top]; group += i
                val x = i % w; val y = i / w
                for (dy in -1..1) for (dx in -1..1) {
                    val nx = x + dx; val ny = y + dy
                    if (nx < 0 || ny < 0 || nx >= w || ny >= h) continue
                    val n = ny * w + nx
                    if (mask[n] && !seen[n]) { seen[n] = true; stack[top++] = n }
                }
            }
            if (group.size < minPixels) for (i in group) out[i] = false
        }
        return out
    }

    /** The smallest box around all ink as (left, top, right, bottom) exclusive of right and bottom, or null. */
    fun bounds(mask: BooleanArray, w: Int, h: Int): IntArray? {
        var l = w; var t = h; var r = -1; var b = -1
        for (y in 0 until h) for (x in 0 until w) if (mask[y * w + x]) { l = min(l, x); t = min(t, y); r = max(r, x); b = max(b, y) }
        return if (r < 0) null else intArrayOf(l, t, r + 1, b + 1)
    }

    /**
     * The edges of the ink as closed outlines along the pixel borders, in pixel corner coordinates. Outer
     * edges run one way round and holes the other; filled even-odd, they give back the ink.
     */
    fun outlines(mask: BooleanArray, w: Int, h: Int): List<List<Pair<Int, Int>>> {
        fun on(x: Int, y: Int) = x in 0 until w && y in 0 until h && mask[y * w + x]
        val W = w + 1
        // Each edge is stored by its start corner; a corner has at most two edges leaving it.
        val next = HashMap<Int, IntArray>()
        fun add(x0: Int, y0: Int, x1: Int, y1: Int) {
            val a = y0 * W + x0; val b = y1 * W + x1
            val cur = next[a]
            next[a] = if (cur == null) intArrayOf(b) else intArrayOf(cur[0], b)
        }
        for (y in 0 until h) for (x in 0 until w) {
            if (!mask[y * w + x]) continue
            if (!on(x, y - 1)) add(x, y, x + 1, y)
            if (!on(x + 1, y)) add(x + 1, y, x + 1, y + 1)
            if (!on(x, y + 1)) add(x + 1, y + 1, x, y + 1)
            if (!on(x - 1, y)) add(x, y + 1, x, y)
        }
        val out = ArrayList<List<Pair<Int, Int>>>()
        while (next.isNotEmpty()) {
            val start = next.keys.first()
            val loop = ArrayList<Pair<Int, Int>>()
            var cur = start
            while (true) {
                loop += (cur % W) to (cur / W)
                val outs = next[cur] ?: break
                val to = outs[0]
                if (outs.size == 1) next.remove(cur) else next[cur] = intArrayOf(outs[1])
                cur = to
                if (cur == start && next[cur] == null) break
            }
            if (loop.size >= 4) out += loop
        }
        return out
    }

    /** [loop] with points closer than [eps] to the line through their neighbours left out (Douglas-Peucker). */
    fun simplify(loop: List<Pair<Float, Float>>, eps: Float): List<Pair<Float, Float>> {
        if (loop.size < 4) return loop
        // Split the closed loop at its two points furthest apart and simplify each half as a line.
        var far = 0; var best = -1f
        for (i in loop.indices) { val d = hypot(loop[i].first - loop[0].first, loop[i].second - loop[0].second); if (d > best) { best = d; far = i } }
        val a = line(loop.subList(0, far + 1), eps)
        val b = line(loop.subList(far, loop.size) + loop[0], eps)
        return a.dropLast(1) + b.dropLast(1)
    }

    private fun line(p: List<Pair<Float, Float>>, eps: Float): List<Pair<Float, Float>> {
        if (p.size < 3) return p
        val (ax, ay) = p.first(); val (bx, by) = p.last()
        val len = hypot(bx - ax, by - ay)
        var idx = -1; var dmax = 0f
        for (i in 1 until p.size - 1) {
            val (x, y) = p[i]
            val d = if (len < 1e-6f) hypot(x - ax, y - ay) else abs((by - ay) * x - (bx - ax) * y + bx * ay - by * ax) / len
            if (d > dmax) { dmax = d; idx = i }
        }
        if (dmax <= eps) return listOf(p.first(), p.last())
        return line(p.subList(0, idx + 1), eps).dropLast(1) + line(p.subList(idx, p.size), eps)
    }

    /** One round of corner cutting, which rounds the steps left by the pixel grid. */
    fun smooth(loop: List<Pair<Float, Float>>): List<Pair<Float, Float>> {
        if (loop.size < 3) return loop
        val out = ArrayList<Pair<Float, Float>>(loop.size * 2)
        for (i in loop.indices) {
            val (x0, y0) = loop[i]; val (x1, y1) = loop[(i + 1) % loop.size]
            out += (0.75f * x0 + 0.25f * x1) to (0.75f * y0 + 0.25f * y1)
            out += (0.25f * x0 + 0.75f * x1) to (0.25f * y0 + 0.75f * y1)
        }
        return out
    }

    /**
     * A signature from [mask] (ink pixels, [w] by [h]): the outlines of the ink, smoothed, in the ink's own
     * box. Null when there is no ink.
     */
    fun signature(mask: BooleanArray, w: Int, h: Int): EditorVM.Signature? {
        val b = bounds(mask, w, h) ?: return null
        val bw = (b[2] - b[0]).toFloat(); val bh = (b[3] - b[1]).toFloat()
        if (bw < 2 || bh < 2) return null
        val loops = outlines(mask, w, h).map { l -> smooth(simplify(l.map { (x, y) -> x.toFloat() to y.toFloat() }, 0.9f)) }
            .filter { it.size >= 3 }
            .map { l -> l.map { (x, y) -> Pt((x - b[0]) / bw, (y - b[1]) / bh) } }
        if (loops.isEmpty()) return null
        return EditorVM.Signature(loops, bh / bw, fill = true)
    }
}

/**
 * Finding the blanks on a flat form, for Find fields: lines to write on (including rows of underscores),
 * empty boxes, and small square check boxes, from a black-and-white picture of the page.
 */
object FieldFinder {
    enum class Kind { Text, Check }

    /** A blank found on the page: where (0..1 of the picture), what it is, and the words that name it. */
    data class Found(val rect: NRect, val kind: Kind, val label: String? = null)

    /**
     * The words that name [f], from the page's [text] ([pw] by [ph] points): for a text field, the words before
     * it on its line ("Name:") or just above it (a box's heading); for a check box, the words after it ("Yes").
     */
    fun label(f: Found, text: PageText, pw: Float, ph: Float): String? {
        val r = f.rect
        fun words(pick: (NRect) -> Boolean, near: (NRect) -> Float, max: Float): String? {
            val idx = text.boxes.indices.filter { i -> text.boxes[i]?.let(pick) == true && text.text[i] != '_' }
            if (idx.isEmpty()) return null
            val first = idx.minBy { near(text.boxes[it]!!) }
            if (near(text.boxes[first]!!) > max) return null
            // The run of words around the nearest letter, on its own line, without a gap wider than a few spaces.
            val sorted = idx.sortedBy { text.boxes[it]!!.l }
            val at = sorted.indexOf(first)
            var lo = at; var hi = at
            fun gap(a: Int, b: Int) = (text.boxes[sorted[b]]!!.l - text.boxes[sorted[a]]!!.r) * pw
            while (lo > 0 && gap(lo - 1, lo) < 12f) lo--
            while (hi < sorted.size - 1 && gap(hi, hi + 1) < 12f) hi++
            val s = buildString {
                for (k in lo..hi) { if (k > lo && gap(k - 1, k) > 1.5f) append(' '); append(text.text[sorted[k]]) }
            }.trim().trimEnd(':', '.', ' ').trim()
            return s.takeIf { it.any { c -> c.isLetter() } }?.take(40)
        }
        val h = r.b - r.t
        val band = { b: NRect -> val c = (b.t + b.b) / 2; c >= r.t - h * 0.2f && c <= r.b + 6f / ph }
        val left = { words({ b -> band(b) && b.r <= r.l + 1f / pw }, { b -> (r.l - b.r) * pw }, 120f) }
        val right = { words({ b -> band(b) && b.l >= r.r - 1f / pw }, { b -> (b.l - r.r) * pw }, 40f) }
        val above = { words({ b -> b.b <= r.t + 2f / ph && b.b >= r.t - 24f / ph && b.r > r.l && b.l < r.r }, { b -> (r.t - b.b) * ph }, 24f) }
        // A check box's word is usually just after it ("[ ] Yes"); a text field's comes before it ("Name: ___").
        return if (f.kind == Kind.Check) right() ?: left() else left() ?: above()
    }

    /**
     * The blanks in [dark] ([w] by [h] pixels, [ppp] pixels per point). A line becomes a field sitting on it;
     * an empty box becomes a field filling it; a small empty square becomes a check box.
     */
    fun find(dark: BooleanArray, w: Int, h: Int, ppp: Float): List<Found> {
        val groups = groups(dark, w, h)
        val out = ArrayList<Found>()
        fun pt(v: Float) = v * ppp
        fun empty(l: Int, t: Int, r: Int, b: Int): Boolean {
            if (r <= l || b <= t) return false
            var n = 0
            for (y in max(0, t) until min(h, b)) for (x in max(0, l) until min(w, r)) if (dark[y * w + x]) n++
            return n <= ((r - l) * (b - t)) / 200
        }
        for (g in groups) {
            val (l, t, r, b) = g.box
            val gw = r - l; val gh = b - t
            // An outline: dark along all four sides, empty inside.
            fun side(x0: Int, y0: Int, x1: Int, y1: Int): Boolean {
                var hit = 0; var all = 0
                if (y0 == y1) for (x in x0 until x1) { all++; if ((-2..2).any { d -> (y0 + d) in 0 until h && dark[(y0 + d) * w + x] }) hit++ }
                else for (y in y0 until y1) { all++; if ((-2..2).any { d -> (x0 + d) in 0 until w && dark[y * w + x0 + d] }) hit++ }
                return all > 0 && hit >= all * 0.9
            }
            val edge = max(2, (gw.coerceAtMost(gh) * 0.12f).toInt())
            val outlined = gw > 4 && gh > 4 && side(l, t, r, t) && side(l, b - 1, r, b - 1) && side(l, t, l, b) && side(r - 1, t, r - 1, b) &&
                empty(l + edge + 1, t + edge + 1, r - edge - 1, b - edge - 1)
            if (outlined) {
                val square = abs(gw - gh) <= max(2f, 0.2f * max(gw, gh))
                if (square && gw in pt(6f).toInt()..pt(24f).toInt()) {
                    out += Found(NRect(l.toFloat() / w, t.toFloat() / h, r.toFloat() / w, b.toFloat() / h), Kind.Check); continue
                }
                if (gw >= pt(30f) && gh >= pt(12f)) {
                    val pad = edge + 1
                    out += Found(NRect((l + pad).toFloat() / w, (t + pad).toFloat() / h, (r - pad).toFloat() / w, (b - pad).toFloat() / h), Kind.Text); continue
                }
            }
            // A line to write on: long, thin, mostly solid, with room above it.
            if (gw >= pt(36f) && gh <= pt(4f) && g.size >= gw * 0.85f) {
                var top = t
                val maxH = pt(18f).toInt()
                while (top > t - maxH && top > 0 && empty(l, top - 1, r, top)) top--
                if (t - top >= pt(9f)) out += Found(NRect(l.toFloat() / w, top.toFloat() / h, r.toFloat() / w, t.toFloat() / h), Kind.Text)
            }
        }
        // A box is one group with its own edges, so its bottom edge is never taken for a line as well.
        return out
    }

    /** The blanks on a page drawn as [bmp], the page being [pageWidthPt] points wide. */
    fun inPicture(bmp: android.graphics.Bitmap, pageWidthPt: Float): List<Found> {
        val w = bmp.width; val h = bmp.height
        val px = IntArray(w * h); bmp.getPixels(px, 0, w, 0, 0, w, h)
        val dark = BooleanArray(px.size) { i -> val c = px[i]; ((c shr 16 and 255) * 30 + (c shr 8 and 255) * 59 + (c and 255) * 11) / 100 < 150 }
        return find(dark, w, h, w / pageWidthPt)
    }

    private class Group(val box: IntArray, val size: Int)

    /** Groups of touching dark pixels with their boxes. */
    private fun groups(dark: BooleanArray, w: Int, h: Int): List<Group> {
        val seen = BooleanArray(dark.size)
        val stack = IntArray(dark.size)
        val out = ArrayList<Group>()
        for (s in dark.indices) {
            if (!dark[s] || seen[s]) continue
            var l = w; var t = h; var r = 0; var b = 0; var n = 0
            var top = 0; stack[top++] = s; seen[s] = true
            while (top > 0) {
                val i = stack[--top]; n++
                val x = i % w; val y = i / w
                l = min(l, x); t = min(t, y); r = max(r, x + 1); b = max(b, y + 1)
                for (dy in -1..1) for (dx in -1..1) {
                    val nx = x + dx; val ny = y + dy
                    if (nx < 0 || ny < 0 || nx >= w || ny >= h) continue
                    val k = ny * w + nx
                    if (dark[k] && !seen[k]) { seen[k] = true; stack[top++] = k }
                }
            }
            out += Group(intArrayOf(l, t, r, b), n)
        }
        return out
    }
}
