package app.folio

import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue

/**
 * An open Word document being edited. One paragraph at a time is [active]: its text is in [editing], with
 * an invisible first character ([START]) so that Backspace at the start of the paragraph shows up as a
 * change (it joins the paragraph to the one before, as in Word). Enter splits the paragraph.
 */
class DocxDoc(val content: DocxContent, uri: Uri?, name: String) {
    var uri by mutableStateOf(uri)
    var name by mutableStateOf(name)
    var blocks by mutableStateOf(content.blocks); private set
    private var saved by mutableStateOf(content.blocks)
    val dirty: Boolean get() = blocks !== saved

    private var nextId = content.maxId + 1
    val addedStyles = LinkedHashSet<String>()
    val addedNums = ArrayList<AddedNum>()
    val styles get() = content.styles
    val numbering get() = content.numbering
    val formats get() = content.formats

    var active by mutableStateOf<Int?>(null); private set
    var editing by mutableStateOf(TextFieldValue(START.toString(), TextRange(1))); private set
    /** The format the next typed letters get, after B, I or U with nothing selected. */
    var typing by mutableStateOf<RunFormat?>(null); private set
    /** Bumped when the active paragraph should take the keyboard focus again. */
    var focusTick by mutableIntStateOf(0); private set

    private val undoStack = ArrayDeque<List<Block>>()
    private val redoStack = ArrayDeque<List<Block>>()
    private var lastEdit = 0L
    var canUndo by mutableStateOf(false); private set
    var canRedo by mutableStateOf(false); private set

    companion object { const val START = '​' }

    fun markSaved() { saved = blocks }

    // ---------------------------------------------------------------- finding paragraphs

    fun para(id: Int?): Para? = id?.let { find(blocks, it) }

    private fun find(list: List<Block>, id: Int): Para? {
        for (b in list) when (b) {
            is Para -> if (b.id == id) return b
            is Table -> for (r in b.rows) for (c in r) find(c.blocks, id)?.let { return it }
            is Raw -> {}
        }
        return null
    }

    /** [list] with the container holding paragraph [id] changed by [f] (given the list and the paragraph's index). */
    private fun change(list: List<Block>, id: Int, f: (List<Block>, Int) -> List<Block>): List<Block>? {
        val at = list.indexOfFirst { it is Para && it.id == id }
        if (at >= 0) return f(list, at)
        list.forEachIndexed { i, b ->
            if (b is Table) b.rows.forEachIndexed { r, row -> row.forEachIndexed { k, cell ->
                change(cell.blocks, id, f)?.let { inner ->
                    val rows = b.rows.toMutableList()
                    rows[r] = row.toMutableList().also { it[k] = cell.copy(blocks = inner) }
                    return list.toMutableList().also { it[i] = b.copy(rows = rows) }
                }
            } }
        }
        return null
    }

    private fun replace(id: Int, group: Boolean, f: (List<Block>, Int) -> List<Block>) {
        val new = change(blocks, id, f) ?: return
        commit(new, group)
    }

    private fun commit(new: List<Block>, group: Boolean) {
        val now = System.currentTimeMillis()
        if (!group || now - lastEdit > 1000 || undoStack.isEmpty()) { undoStack.addLast(blocks); if (undoStack.size > 200) undoStack.removeFirst() }
        lastEdit = if (group) now else 0
        redoStack.clear()
        blocks = new
        canUndo = true; canRedo = false
    }

    fun undo() { undoStack.removeLastOrNull()?.let { redoStack.addLast(blocks); blocks = it; afterHistory() } }
    fun redo() { redoStack.removeLastOrNull()?.let { undoStack.addLast(blocks); blocks = it; afterHistory() } }
    private fun afterHistory() {
        canUndo = undoStack.isNotEmpty(); canRedo = redoStack.isNotEmpty(); lastEdit = 0
        if (para(active) == null) active = null else sync(editing.selection.start - 1)
    }

    // ---------------------------------------------------------------- the active paragraph

    /** Starts editing paragraph [id] with the cursor at [offset] in its text. */
    fun activate(id: Int, offset: Int) {
        val p = para(id) ?: return
        active = id; typing = null
        editing = TextFieldValue(START + p.text, TextRange(offset.coerceIn(0, p.text.length) + 1))
        focusTick++
    }

    fun deactivate() { active = null; typing = null }

    private fun sync(cursor: Int, end: Int = cursor) {
        val p = para(active) ?: return
        editing = TextFieldValue(START + p.text, TextRange(cursor.coerceIn(0, p.text.length) + 1, end.coerceIn(0, p.text.length) + 1))
    }

    /** The selection in the active paragraph's own text. */
    val selection: TextRange
        get() = TextRange((editing.selection.min - 1).coerceAtLeast(0), (editing.selection.max - 1).coerceAtLeast(0))

    /** What the keyboard did to the active paragraph. */
    fun typed(id: Int, v: TextFieldValue) {
        // A field that was just replaced (after Enter or Backspace) can still send one last update: ignore it.
        if (id != active) return
        val p = para(active) ?: return
        if (!v.text.startsWith(START)) return backspaceAtStart(p)
        val text = v.text.substring(1)
        if (text == p.text) {
            val sel = if (v.selection.min == 0) TextRange(1, maxOf(1, v.selection.max)) else v.selection
            if (sel != editing.selection) typing = null
            editing = v.copy(selection = sel)
            return
        }
        var pre = 0
        val max = minOf(text.length, p.text.length)
        while (pre < max && text[pre] == p.text[pre]) pre++
        var suf = 0
        while (suf < max - pre && text[text.length - 1 - suf] == p.text[p.text.length - 1 - suf]) suf++
        val inserted = text.substring(pre, text.length - suf)
        val insFmt = typing?.let { formats.intern(it) } ?: inherit(p, pre)
        val fmt = p.fmt.subList(0, pre) + List(inserted.length) { insFmt } + p.fmt.subList(p.text.length - suf, p.text.length)
        if ('\n' !in inserted) {
            replace(p.id, group = true) { list, i -> list.toMutableList().also { it[i] = p.copy(text = text, fmt = fmt) } }
            editing = v
            return
        }
        // Enter: one paragraph per line. An empty list item ends the list instead, as in Word.
        if (p.text.isEmpty() && p.style.numId != null && text.all { it == '\n' }) {
            replace(p.id, group = false) { list, i -> list.toMutableList().also { it[i] = p.copy(style = p.style.copy(numId = null)) } }
            sync(0); return
        }
        val parts = ArrayList<Para>()
        var from = 0
        for ((k, line) in text.split('\n').withIndex()) {
            val f = fmt.subList(from, from + line.length)
            from += line.length + 1
            val heading = styles.level(p.style.styleId) != 0
            parts += if (k == 0) p.copy(text = line, fmt = f) else Para(nextId++, line, f, if (heading) p.style.copy(styleId = null) else p.style, p.src)
        }
        replace(p.id, group = false) { list, i -> list.toMutableList().also { it.removeAt(i); it.addAll(i, parts) } }
        val cursor = v.selection.start - 1 - (text.lastIndexOf('\n') + 1)
        active = parts.last().id
        sync(cursor)
        focusTick++
    }

    /** The format for letters typed at [at]: the letter before's, without its picture or link. */
    private fun inherit(p: Para, at: Int): Int {
        val src = when {
            at > 0 -> p.fmt[at - 1]
            p.fmt.isNotEmpty() -> p.fmt[0]
            else -> return formats.intern(RunFormat())
        }
        val f = formats[src]
        val nextLink = p.fmt.getOrNull(at)?.let { formats[it].link } ?: -1
        return formats.intern(f.copy(obj = -1, link = if (f.link == nextLink) f.link else -1))
    }

    private fun backspaceAtStart(p: Para) {
        if (p.style.numId != null) {
            replace(p.id, group = false) { list, i -> list.toMutableList().also { it[i] = p.copy(style = p.style.copy(numId = null)) } }
            sync(0); return
        }
        var target: Para? = null
        replace(p.id, group = false) { list, i ->
            val prev = list.getOrNull(i - 1) as? Para ?: return@replace list
            target = prev
            list.toMutableList().also { it[i - 1] = prev.copy(text = prev.text + p.text, fmt = prev.fmt + p.fmt); it.removeAt(i) }
        }
        val t = target
        if (t == null) sync(0) else { active = t.id; sync(t.text.length); focusTick++ }
    }

    // ---------------------------------------------------------------- formatting

    enum class Mark { Bold, Italic, Underline }

    private fun value(f: RunFormat, m: Mark, look: DocStyles.Look): Boolean = when (m) {
        Mark.Bold -> f.b ?: look.b
        Mark.Italic -> f.i ?: look.i
        Mark.Underline -> f.u ?: false
    }
    private fun with(f: RunFormat, m: Mark, on: Boolean) = when (m) {
        Mark.Bold -> f.copy(b = on); Mark.Italic -> f.copy(i = on); Mark.Underline -> f.copy(u = on)
    }

    /** Whether the selection (or the letter before the cursor) is bold, italic or underlined. */
    fun isOn(m: Mark): Boolean {
        val p = para(active) ?: return false
        val look = styles.look(p.style.styleId)
        typing?.let { return value(it, m, look) }
        val s = selection
        val idx = if (s.collapsed) listOfNotNull((s.start - 1).takeIf { it >= 0 } ?: (0).takeIf { p.text.isNotEmpty() }) else (s.min until s.max).toList()
        if (idx.isEmpty()) return false
        return idx.all { value(formats[p.fmt[it]], m, look) }
    }

    fun toggle(m: Mark) {
        val p = para(active) ?: return
        val s = selection
        val on = !isOn(m)
        if (s.collapsed) {
            val cur = typing ?: formats[inherit(p, s.start)]
            typing = with(cur, m, on)
            return
        }
        val fmt = p.fmt.mapIndexed { i, f -> if (i in s.min until s.max && formats[f].obj < 0) formats.intern(with(formats[f], m, on)) else f }
        replace(p.id, group = false) { list, i -> list.toMutableList().also { it[i] = p.copy(fmt = fmt) } }
        focusTick++
    }

    private fun restyle(f: (PStyle) -> PStyle) {
        val p = para(active) ?: return
        val s = editing.selection
        replace(p.id, group = false) { list, i -> list.toMutableList().also { it[i] = p.copy(style = f(p.style)) } }
        editing = editing.copy(selection = s)
        focusTick++
    }

    /** -1 Title, 0 Normal, 1 to 3 Heading n. */
    val headingLevel: Int get() = styles.level(para(active)?.style?.styleId)

    fun setHeading(level: Int) {
        val id = if (level == 0) null else styleFor(if (level < 0) "Title" else "Heading$level")
        restyle { it.copy(styleId = id) }
    }

    /** The document's style for a built-in name, adding MockOpen's definition when the document has none. */
    private fun styleFor(builtin: String): String {
        val def = DocxWriter.ADDABLE.getValue(builtin)
        styles.idByName(def.name)?.let { return it }
        val id = if (styles.byId.containsKey(builtin)) "MockOpen$builtin" else builtin
        styles.byId[id] = def.copy(id = id)
        addedStyles += id
        return id
    }

    /** null, true for a bulleted list, false for a numbered one. */
    val listKind: Boolean? get() = para(active)?.style?.numId?.let { numbering.bullet(it) }

    fun setList(bullet: Boolean) {
        if (listKind == bullet) return restyle { it.copy(numId = null) }
        val id = numbering.nums.keys.firstOrNull { n -> numbering.level(n, 0)?.let { (it.fmt == "bullet") == bullet && (bullet || it.fmt == "decimal") } == true }
            ?: run {
                val n = AddedNum((numbering.nums.keys.maxOrNull() ?: 0) + 1, (numbering.abstracts.keys.maxOrNull() ?: 0) + 1, bullet)
                addedNums += n
                numbering.abstracts[n.abstractId] = (0..2).associateWith { k ->
                    Numbering.Level(if (bullet) "bullet" else listOf("decimal", "lowerLetter", "lowerRoman")[k], if (bullet) listOf("•", "◦", "▪")[k] else "%${k + 1}.", 1)
                }
                numbering.nums[n.numId] = n.abstractId
                n.numId
            }
        restyle { it.copy(numId = id, ilvl = 0) }
    }

    val align: String get() = para(active)?.let { it.style.jc ?: styles.look(it.style.styleId).jc } ?: "left"

    fun setAlign(jc: String) = restyle { it.copy(jc = jc) }

    // ---------------------------------------------------------------- search

    data class Hit(val para: Int, val range: IntRange)

    fun search(q: String): List<Hit> {
        if (q.isEmpty()) return emptyList()
        val out = ArrayList<Hit>()
        fun walk(list: List<Block>) {
            for (b in list) when (b) {
                is Para -> findAll(b.text, q).forEach { out += Hit(b.id, it) }
                is Table -> b.rows.forEach { r -> r.forEach { walk(it.blocks) } }
                is Raw -> {}
            }
        }
        walk(blocks)
        return out
    }

    /** The index in [blocks] of the top-level block holding paragraph [id] (for scrolling to it). */
    fun topIndex(id: Int): Int = blocks.indexOfFirst { b -> b.id == id || (b is Table && find(listOf(b), id) != null) }

    /** All text, for "Show as text" and word counts. */
    fun plainText(): String = buildString {
        fun walk(list: List<Block>) {
            for (b in list) when (b) {
                is Para -> append(b.text.filter { it != Marks.HIDDEN && it != Marks.OBJECT }.replace(Marks.LINE, '\n')).append('\n')
                is Table -> b.rows.forEach { r -> r.forEach { walk(it.blocks) } }
                is Raw -> if (b.text.isNotEmpty()) append(b.text).append('\n')
            }
        }
        walk(blocks)
    }

    fun bytes(): Map<String, ByteArray> = DocxWriter(content, addedStyles, addedNums).parts(blocks)
}
