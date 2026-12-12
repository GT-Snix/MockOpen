package app.folio

import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/** How a text file's bytes were read, so saving writes them back the same way. */
data class TextFormat(val charset: Charset, val bom: ByteArray, val crlf: Boolean) {
    val label: String get() = when {
        charset == Charsets.UTF_8 -> "UTF-8"
        charset == Charsets.UTF_16LE || charset == Charsets.UTF_16BE -> "UTF-16"
        else -> charset.displayName().replaceFirstChar { it.uppercase() }
    }

    fun encode(text: String): ByteArray = bom + (if (crlf) text.replace("\n", "\r\n") else text).toByteArray(charset)

    override fun equals(other: Any?) = other is TextFormat && charset == other.charset && bom.contentEquals(other.bom) && crlf == other.crlf
    override fun hashCode() = charset.hashCode() * 31 + crlf.hashCode()

    companion object {
        val NEW = TextFormat(Charsets.UTF_8, ByteArray(0), crlf = false)
    }
}

/** Text from file bytes, plain Kotlin so the JVM tests can check it. */
object TextCodec {
    /** Bigger files open read-only: an editable text field slows down past this. */
    const val EDIT_LIMIT = 1_000_000
    /** Bigger files aren't opened as text at all. */
    const val OPEN_LIMIT = 8_000_000

    class NotText : Exception("This doesn't look like a text file")

    /**
     * Decodes [bytes]: a byte-order mark wins; otherwise strict UTF-8, and if that fails, Windows-1252 (what
     * older Windows editors wrote). Line endings become "\n"; [TextFormat.crlf] remembers "\r\n". A file
     * with zero bytes in it (and no UTF-16 mark) is binary, not text.
     */
    fun decode(bytes: ByteArray): Pair<String, TextFormat> {
        val (charset, bom) = when {
            bytes.startsWith(0xEF, 0xBB, 0xBF) -> Charsets.UTF_8 to bytes.copyOf(3)
            bytes.startsWith(0xFF, 0xFE) -> Charsets.UTF_16LE to bytes.copyOf(2)
            bytes.startsWith(0xFE, 0xFF) -> Charsets.UTF_16BE to bytes.copyOf(2)
            else -> null to ByteArray(0)
        }
        val body = bytes.copyOfRange(bom.size, bytes.size)
        val (text, cs) = if (charset != null) String(body, charset) to charset else {
            if (body.take(8192).any { it == 0.toByte() }) throw NotText()
            try {
                Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(body)).toString() to Charsets.UTF_8
            } catch (e: CharacterCodingException) {
                String(body, Charset.forName("windows-1252")) to Charset.forName("windows-1252")
            }
        }
        val crlf = text.contains("\r\n")
        return text.replace("\r\n", "\n") to TextFormat(cs, bom, crlf)
    }

    private fun ByteArray.startsWith(vararg b: Int) = size >= b.size && b.indices.all { this[it] == b[it].toByte() }
}

/**
 * Edit history for a text field: a new step starts after a pause or at a space or line break, so undo
 * takes back words, not letters.
 */
class TextHistory(first: TextFieldValue) {
    private val undo = ArrayDeque<TextFieldValue>()
    private val redo = ArrayDeque<TextFieldValue>()
    private var last = first
    private var lastTime = 0L
    var canUndo by mutableStateOf(false); private set
    var canRedo by mutableStateOf(false); private set

    private var lastGrew = true

    /** Takes [new] as the field's value; [force] starts a new undo step whatever the timing. */
    fun record(new: TextFieldValue, now: Long = System.currentTimeMillis(), force: Boolean = false) {
        if (new.text == last.text) { last = new; return }
        val grew = new.text.length >= last.text.length
        val typed = new.text.getOrNull(new.selection.start - 1)
        val boundary = force || undo.isEmpty() || now - lastTime > 800 || grew != lastGrew || typed == ' ' || typed == '\n'
        if (boundary) { undo.addLast(last); if (undo.size > 300) undo.removeFirst() }
        redo.clear(); last = new; lastTime = now; lastGrew = grew
        canUndo = undo.isNotEmpty(); canRedo = false
    }

    fun undo(): TextFieldValue? {
        val v = undo.removeLastOrNull() ?: return null
        redo.addLast(last); last = v; lastTime = 0
        canUndo = undo.isNotEmpty(); canRedo = true
        return v
    }

    fun redo(): TextFieldValue? {
        val v = redo.removeLastOrNull() ?: return null
        undo.addLast(last); last = v; lastTime = 0
        canUndo = true; canRedo = redo.isNotEmpty()
        return v
    }
}

/**
 * An open text, code, Markdown or CSV file. [uri] is null for a new file until it's first saved.
 * [readOnly] when the file is too big to edit comfortably.
 */
class TextDoc(
    uri: Uri?, name: String, val kind: FileKind, text: String, val format: TextFormat, val readOnly: Boolean = false,
) {
    var uri by mutableStateOf(uri)
    var name by mutableStateOf(name)
    var value by mutableStateOf(TextFieldValue(text, TextRange(0)))
        private set
    var saved by mutableStateOf(text)
    val dirty: Boolean get() = value.text != saved || uri == null && value.text.isNotEmpty()
    val history = TextHistory(value)
    val language: Language = Language.of(name)

    fun change(v: TextFieldValue) { if (readOnly && v.text != value.text) return; history.record(v); value = v }
    fun undo() { history.undo()?.let { value = it } }
    fun redo() { history.redo()?.let { value = it } }
    /** Replaces everything at once, as one undo step (Replace all). */
    fun replaceAll(text: String) { val v = value.copy(text = text, selection = TextRange(0)); history.record(v, force = true); value = v }
}
