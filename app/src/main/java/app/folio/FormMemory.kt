package app.folio

/**
 * What the user has typed into forms, to suggest again: up to six answers per kind of field, newest first.
 * Fields count as the same kind when their names match once case, spaces, punctuation and trailing numbers
 * are ignored ("First name", "first_name" and "FirstName2" are one kind). Kept only on the phone.
 */
class FormMemory(stored: String?, private val save: (String) -> Unit) {
    private val words = LinkedHashMap<String, List<String>>()

    init {
        stored?.split(RS)?.forEach { rec ->
            val parts = rec.split(US)
            if (parts.size >= 2 && parts[0].isNotEmpty()) words[parts[0]] = parts.drop(1).filter { it.isNotEmpty() }
        }
    }

    val isEmpty: Boolean get() = words.isEmpty()

    /** Remembers [value] for fields named like [label]. Long or many-line answers aren't kept. */
    fun remember(label: String, value: String) {
        val v = value.trim().filterNot { it == RS || it == US }
        val k = key(label)
        if (k.isEmpty() || v.isEmpty() || v.length > 120 || '\n' in v) return
        words[k] = (listOf(v) + words[k].orEmpty().filter { it != v }).take(PER_FIELD)
        // Newest kinds last, so the oldest go first when there are too many.
        val list = words.remove(k)!!; words[k] = list
        while (words.size > MAX_KINDS) words.remove(words.keys.first())
        save(words.entries.joinToString(RS.toString()) { (key, vs) -> (listOf(key) + vs).joinToString(US.toString()) })
    }

    /**
     * Answers to offer for a field named [label] while [typed] is in it: this kind's own answers first (those
     * starting with what is typed), then any other answer starting with it once two letters are typed.
     */
    fun suggest(label: String, typed: String, limit: Int = 5): List<String> {
        val t = typed.trim()
        val own = words[key(label)].orEmpty().filter { t.isEmpty() || it.startsWith(t, ignoreCase = true) }
        val other = if (t.length < 2) emptyList() else words.values.flatten().filter { it.startsWith(t, ignoreCase = true) }
        return (own + other).distinct().filter { !it.equals(t, ignoreCase = false) }.take(limit)
    }

    fun forget() { words.clear(); save("") }

    companion object {
        private const val RS = '\u001E'
        private const val US = '\u001F'
        private const val PER_FIELD = 6
        private const val MAX_KINDS = 200

        fun key(label: String) = label.lowercase().filter { it.isLetterOrDigit() }.trimEnd { it.isDigit() }
    }
}
