package app.folio

import java.io.ByteArrayOutputStream
import java.math.BigInteger

/**
 * Just enough ASN.1 for digital signatures: writing DER, and reading DER or BER (some signing tools write
 * indefinite lengths). A read [Node] keeps where it sits in the bytes, so a signed part can be checked
 * exactly as it was written.
 */
object Der {
    // ----- writing -----
    fun tlv(tag: Int, body: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(tag)
        val n = body.size
        when {
            n < 0x80 -> out.write(n)
            n < 0x100 -> { out.write(0x81); out.write(n) }
            n < 0x10000 -> { out.write(0x82); out.write(n shr 8); out.write(n and 255) }
            n < 0x1000000 -> { out.write(0x83); out.write(n shr 16); out.write(n shr 8 and 255); out.write(n and 255) }
            else -> { out.write(0x84); out.write(n ushr 24); out.write(n shr 16 and 255); out.write(n shr 8 and 255); out.write(n and 255) }
        }
        out.write(body)
        return out.toByteArray()
    }

    private fun cat(parts: Array<out ByteArray>) = ByteArrayOutputStream().apply { parts.forEach { write(it) } }.toByteArray()
    fun seq(vararg parts: ByteArray) = tlv(0x30, cat(parts))
    /** A SET OF, in DER order (its members sorted by their encoding). */
    fun set(vararg parts: ByteArray) = tlv(0x31, cat(parts.sortedWith(::compare).toTypedArray()))
    fun int(v: BigInteger) = tlv(0x02, v.toByteArray())
    fun int(v: Int) = int(BigInteger.valueOf(v.toLong()))
    fun octets(b: ByteArray) = tlv(0x04, b)
    fun nul() = byteArrayOf(0x05, 0x00)
    fun utc(ms: Long): ByteArray {
        val f = java.text.SimpleDateFormat("yyMMddHHmmss'Z'", java.util.Locale.US).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
        return tlv(0x17, f.format(java.util.Date(ms)).toByteArray(Charsets.US_ASCII))
    }
    /** A context tag [n], constructed (explicit, or implicit over a constructed type). */
    fun ctx(n: Int, vararg parts: ByteArray) = tlv(0xA0 or n, cat(parts))

    fun oid(dotted: String): ByteArray {
        val a = dotted.split('.').map { it.toLong() }
        val out = ByteArrayOutputStream()
        out.write((a[0] * 40 + a[1]).toInt())
        for (v in a.drop(2)) {
            val bytes = ArrayList<Int>()
            var x = v
            do { bytes.add((x and 0x7F).toInt()); x = x shr 7 } while (x > 0)
            for (i in bytes.indices.reversed()) out.write(bytes[i] or if (i > 0) 0x80 else 0)
        }
        return tlv(0x06, out.toByteArray())
    }

    private fun compare(a: ByteArray, b: ByteArray): Int {
        for (i in 0 until minOf(a.size, b.size)) {
            val c = (a[i].toInt() and 255) - (b[i].toInt() and 255)
            if (c != 0) return c
        }
        return a.size - b.size
    }

    // ----- reading -----
    class Node(val src: ByteArray, val tag: Int, val start: Int, val bodyStart: Int, val bodyEnd: Int, val end: Int, val kids: List<Node>) {
        val constructed get() = tag and 0x20 != 0
        val body: ByteArray get() = src.copyOfRange(bodyStart, bodyEnd)
        /** The node's bytes as they stand in the file. */
        val raw: ByteArray get() = src.copyOfRange(start, end)
        operator fun get(i: Int) = kids[i]
        fun ctx(n: Int) = kids.firstOrNull { it.tag == (0xA0 or n) }
        val int: BigInteger get() = BigInteger(body)
        val oid: String get() {
            val parts = ArrayList<Long>()
            var v = 0L
            for (x in body) {
                v = (v shl 7) or (x.toLong() and 0x7F)
                if (x.toInt() and 0x80 == 0) { parts += v; v = 0 }
            }
            if (parts.isEmpty()) return ""
            val a = minOf(2L, parts[0] / 40)
            return (listOf(a, parts[0] - a * 40) + parts.drop(1)).joinToString(".")
        }
        /** An OCTET STRING's bytes, also when BER splits it into pieces. */
        val octets: ByteArray get() = if (constructed) kids.fold(ByteArray(0)) { a, k -> a + k.octets } else body
    }

    class Bad(msg: String) : Exception(msg)

    /** The first element in [b] from [at]; anything after it (the zero padding of a PDF signature) is ignored. */
    fun read(b: ByteArray, at: Int = 0): Node = node(b, at, 0)

    private fun node(b: ByteArray, at: Int, depth: Int): Node {
        if (depth > 40) throw Bad("too deep")
        if (at + 2 > b.size) throw Bad("cut short")
        val tag = b[at].toInt() and 255
        if (tag and 0x1F == 0x1F) throw Bad("long tags aren't used here")
        var p = at + 1
        val first = b[p++].toInt() and 255
        val constructed = tag and 0x20 != 0
        if (first == 0x80) {
            if (!constructed) throw Bad("indefinite length on a simple value")
            val kids = ArrayList<Node>()
            while (true) {
                if (p + 2 > b.size) throw Bad("no end of contents")
                if (b[p].toInt() == 0 && b[p + 1].toInt() == 0) break
                val k = node(b, p, depth + 1); kids += k; p = k.end
            }
            return Node(b, tag, at, at + 2, p, p + 2, kids)
        }
        val len: Int = if (first < 0x80) first else {
            val n = first and 0x7F
            if (n > 4 || p + n > b.size) throw Bad("bad length")
            var l = 0L
            repeat(n) { l = (l shl 8) or (b[p++].toLong() and 255) }
            if (l > Int.MAX_VALUE) throw Bad("too long")
            l.toInt()
        }
        val end = p + len
        if (end > b.size || len < 0) throw Bad("cut short")
        val kids = ArrayList<Node>()
        if (constructed) {
            var q = p
            while (q < end) { val k = node(b, q, depth + 1); kids += k; q = k.end }
            if (q != end) throw Bad("children overrun")
        }
        return Node(b, tag, at, p, end, end, kids)
    }
}
