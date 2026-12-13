package app.folio

import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.Charset

/**
 * The text of an old Word file (.doc, Word 97 to 2003), for "Show text". The file is a compound file
 * (a small FAT file system); the text is in its WordDocument stream, in pieces listed by the piece table
 * in the 0Table or 1Table stream. Formatting, pictures and tables' layout aren't read.
 */
object OldDoc {
    class NotDoc(msg: String) : IOException(msg)

    fun text(bytes: ByteArray): String {
        val cf = Compound(bytes)
        val word = cf.stream("WordDocument") ?: throw NotDoc("This isn't an older Word file MockOpen can read")
        val fib = ByteBuffer.wrap(word).order(ByteOrder.LITTLE_ENDIAN)
        if (word.size < 0x1AA || fib.getShort(0).toInt() and 0xFFFF != 0xA5EC) throw NotDoc("This isn't an older Word file MockOpen can read")
        val flags = fib.getShort(0x0A).toInt()
        if (flags and 0x0100 != 0) throw NotDoc("This Word file has a password")
        val table = cf.stream(if (flags and 0x0200 != 0) "1Table" else "0Table") ?: throw NotDoc("This Word file is damaged")
        val fcClx = fib.getInt(0x1A2); val lcbClx = fib.getInt(0x1A6)
        if (fcClx < 0 || lcbClx <= 0 || fcClx + lcbClx > table.size) throw NotDoc("This Word file is damaged")
        val t = ByteBuffer.wrap(table).order(ByteOrder.LITTLE_ENDIAN)
        var i = fcClx
        val end = fcClx + lcbClx
        while (i < end && table[i].toInt() == 1) i += 3 + (t.getShort(i + 1).toInt() and 0xFFFF)
        if (i >= end || table[i].toInt() != 2) throw NotDoc("This Word file is damaged")
        val lcb = t.getInt(i + 1)
        val plc = i + 5
        val n = (lcb - 4) / 12
        val cp1252 = Charset.forName("windows-1252")
        val sb = StringBuilder()
        for (k in 0 until n) {
            val cpStart = t.getInt(plc + 4 * k); val cpEnd = t.getInt(plc + 4 * (k + 1))
            val count = cpEnd - cpStart
            if (count <= 0) continue
            val fc = t.getInt(plc + 4 * (n + 1) + 8 * k + 2)
            val compressed = fc and 0x40000000 != 0
            if (compressed) {
                val off = (fc and 0x3FFFFFFF) / 2
                if (off < 0 || off + count > word.size) continue
                sb.append(String(word, off, count, cp1252))
            } else {
                if (fc < 0 || fc + count * 2 > word.size) continue
                sb.append(String(word, fc, count * 2, Charsets.UTF_16LE))
            }
        }
        return clean(sb.toString())
    }

    /** Word's control characters to plain text: paragraph and cell marks, field codes, page breaks. */
    internal fun clean(raw: String): String {
        val sb = StringBuilder()
        var depth = 0
        val showing = ArrayList<Boolean>()
        for (c in raw) {
            when (c) {
                '\u0013' -> { depth++; showing += false; continue }
                '\u0014' -> { if (showing.isNotEmpty()) showing[showing.size - 1] = true; continue }
                '\u0015' -> { if (depth > 0) { depth--; showing.removeAt(showing.size - 1) }; continue }
            }
            if (showing.any { !it }) continue
            when (c) {
                '\r' -> sb.append('\n')
                // A cell ends with one mark; two in a row end the table row.
                '\u0007' -> if (sb.endsWith("\t")) sb.setCharAt(sb.length - 1, '\n') else sb.append('\t')
                '\u000B', '\u000C', '\u000E' -> sb.append('\n')
                '\u0001', '\u0008', '\u0002', '\u0005' -> {}
                else -> if (c >= ' ' || c == '\t') sb.append(c)
            }
        }
        return sb.toString().replace(Regex("\t\n"), "\n").replace(Regex("\n{3,}"), "\n\n").trim() + "\n"
    }

    /** A compound file (OLE2): just enough to read a stream by name. */
    private class Compound(val b: ByteArray) {
        val buf: ByteBuffer = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
        val sector: Int
        val fat: IntArray
        val dir: ByteArray
        val miniFat: IntArray
        val miniStream: ByteArray
        val miniCutoff: Int

        init {
            if (b.size < 512 || buf.getLong(0) != -0x1ee54e5e1fee3030L) throw NotDoc("This isn't an older Word file MockOpen can read")
            sector = 1 shl (buf.getShort(0x1E).toInt())
            val fatSectors = ArrayList<Int>()
            for (k in 0 until 109) { val s = buf.getInt(0x4C + 4 * k); if (s >= 0) fatSectors += s }
            var difat = buf.getInt(0x44)
            var guard = 0
            while (difat >= 0 && guard++ < 10000) {
                val base = off(difat)
                for (k in 0 until sector / 4 - 1) { val s = buf.getInt(base + 4 * k); if (s >= 0) fatSectors += s }
                difat = buf.getInt(base + sector - 4)
            }
            val fatList = ArrayList<Int>()
            for (s in fatSectors) { val base = off(s); for (k in 0 until sector / 4) if (base + 4 * k + 4 <= b.size) fatList += buf.getInt(base + 4 * k) }
            fat = fatList.toIntArray()
            dir = chain(buf.getInt(0x30))
            miniCutoff = buf.getInt(0x38)
            miniFat = ByteBuffer.wrap(chain(buf.getInt(0x3C))).order(ByteOrder.LITTLE_ENDIAN).let { m -> IntArray(m.capacity() / 4) { m.getInt(it * 4) } }
            miniStream = entry(0)?.let { (start, _) -> chain(start) } ?: ByteArray(0)
        }

        fun off(s: Int) = (s + 1) * sector

        fun chain(start: Int): ByteArray {
            val out = java.io.ByteArrayOutputStream()
            var s = start; var guard = 0
            while (s >= 0 && guard++ < 2_000_000) {
                val o = off(s)
                if (o + sector > b.size) { if (o < b.size) out.write(b, o, b.size - o); break }
                out.write(b, o, sector)
                s = fat.getOrElse(s) { -2 }
            }
            return out.toByteArray()
        }

        /** (start sector, size) of directory entry [k]. */
        fun entry(k: Int): Pair<Int, Long>? {
            val o = k * 128
            if (o + 128 > dir.size) return null
            val d = ByteBuffer.wrap(dir, o, 128).order(ByteOrder.LITTLE_ENDIAN)
            return d.getInt(o + 0x74) to (d.getInt(o + 0x78).toLong() and 0xFFFFFFFFL)
        }

        fun stream(name: String): ByteArray? {
            for (k in 0 until dir.size / 128) {
                val o = k * 128
                val len = ((dir[o + 0x40].toInt() and 0xFF) or ((dir[o + 0x41].toInt() and 0xFF) shl 8)) - 2
                if (len <= 0 || len > 64) continue
                if (String(dir, o, len, Charsets.UTF_16LE) != name) continue
                val (start, size) = entry(k) ?: return null
                if (size > 200_000_000) return null
                return if (size < miniCutoff) {
                    val out = java.io.ByteArrayOutputStream()
                    var s = start; var guard = 0
                    while (s >= 0 && guard++ < 1_000_000 && out.size() < size) {
                        val mo = s * 64
                        if (mo + 64 > miniStream.size) break
                        out.write(miniStream, mo, 64); s = miniFat.getOrElse(s) { -2 }
                    }
                    out.toByteArray().copyOf(size.toInt())
                } else chain(start).copyOf(size.toInt())
            }
            return null
        }
    }
}
