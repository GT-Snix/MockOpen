package app.folio

// Decisions behind MockOpen's copies of opened files (CopyFolder and Library).
// Plain Kotlin with no Android types, so they are unit-tested on the JVM.

/** Where a file to open came from: the system picker, another app (VIEW or SEND), or MockOpen's own lists. */
enum class OpenFrom { Picker, OtherApp, Recent }

object RecentCopies {
    /**
     * Whether a file must be copied before opening. Files from other apps always are (their grant ends
     * with MockOpen's process); picker files only if [keepPermission] fails; Recent entries never are.
     * [keepPermission] is only called for picker files.
     */
    fun needsCopy(from: OpenFrom, keepPermission: () -> Boolean): Boolean = when (from) {
        OpenFrom.Recent -> false
        OpenFrom.Picker -> !keepPermission()
        OpenFrom.OtherApp -> true
    }

    /**
     * The copy MockOpen already made of [origin], if any: [entries] are Recent's (uri, origin) pairs, newest
     * first, and [exists] says whether a copy is still there. Opening the same file from WhatsApp twice
     * then opens one copy instead of making "Name (1).pdf".
     */
    fun existingCopy(origin: String, entries: List<Pair<String, String?>>, exists: (String) -> Boolean): String? =
        entries.firstOrNull { it.second == origin && exists(it.first) }?.first

    /**
     * Moves one private copy of [originalBytes] bytes: [copy] writes the new shared file and returns its URI,
     * [sizeOf] reads that file's size back (null if it can't be read). The private file is deleted
     * ([deleteOriginal]) only once the new file reads back with exactly the original's size; otherwise a
     * new file that was written is removed ([discard]) and the private one stays for the next try.
     * Returns the new file's URI, or null if the private copy was kept.
     */
    suspend fun moveCopy(
        originalBytes: Long,
        copy: suspend () -> String,
        sizeOf: (String) -> Long?,
        discard: (String) -> Unit,
        deleteOriginal: () -> Unit,
    ): String? {
        val made = runCatching { copy() }.getOrNull() ?: return null
        if (sizeOf(made) != originalBytes) { discard(made); return null }
        deleteOriginal()
        return made
    }
}

/** Names and places of MockOpen's copies. */
object CopyNames {
    /** Where new copies go. */
    const val RELATIVE_PATH = "Documents/MockOpen/"
    const val SHARED_FOLDER = "Documents/MockOpen"
    const val PRIVATE_FOLDER = "Inside MockOpen (not in the Files app)"

    /** Where copies made before the app was renamed from Folio are. They are still listed, reused and saved in place. */
    const val OLD_RELATIVE_PATH = "Documents/Folio/"

    /** Every folder holding copies, as MediaStore's RELATIVE_PATH writes them. */
    val COPY_FOLDERS = listOf(RELATIVE_PATH, OLD_RELATIVE_PATH)

    /** The folder as the user sees it ("Documents/MockOpen") for a copy at [relativePath], or null if it isn't a copy folder. */
    fun folderOf(relativePath: String?): String? = relativePath?.takeIf { it in COPY_FOLDERS }?.removeSuffix("/")
    private const val MAX_NAME = 120

    /** The extensions a copy keeps; any other name gets ".pdf", since PDFs are what MockOpen writes most. */
    val KEPT = setOf(
        "pdf", "txt", "log", "md", "markdown", "csv", "tsv", "json", "xml", "html", "htm", "css", "js", "ts", "tsx", "jsx",
        "py", "kt", "kts", "java", "c", "h", "cpp", "hpp", "cs", "go", "rs", "rb", "php", "swift", "sh", "yaml", "yml",
        "toml", "ini", "sql", "gradle", "docx", "doc", "odt", "rtf", "xlsx", "xls", "ods", "pptx", "ppt", "odp",
        "jpg", "jpeg", "png", "webp",
    )

    /** "name.ext" split into ("name", "ext") when ext is one MockOpen keeps, else (name, "pdf"). */
    private fun split(title: String): Pair<String, String> {
        val dot = title.lastIndexOf('.')
        val ext = if (dot >= 0) title.substring(dot + 1).lowercase() else ""
        return if (ext in KEPT) title.substring(0, dot) to ext else title to "pdf"
    }

    /** A file name for a copy of a document titled [title]: no path characters; keeps a known extension, else ends in .pdf. */
    fun copyName(title: String): String {
        val clean = title.replace(Regex("[/\\\\:*?\"<>|\\p{Cntrl}]"), "_").trim()
        var (base, ext) = split(clean)
        base = base.trim().trim('.').trim()
        if (base.isEmpty()) base = "Document"
        return base.take(MAX_NAME - ext.length - 1) + "." + ext
    }

    /** [name], or "Name (1).ext", "Name (2).ext"... whichever isn't in [taken]. */
    fun unique(name: String, taken: Set<String>): String {
        if (name !in taken) return name
        val (base, ext) = split(name)
        return generateSequence(1) { it + 1 }.map { "$base ($it).$ext" }.first { it !in taken }
    }
}
