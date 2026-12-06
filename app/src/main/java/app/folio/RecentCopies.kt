package app.folio

// Decisions behind Folio's private copies of opened files (see EditorVM's "private copies" section).
// Plain Kotlin with no Android types, so they are unit-tested on the JVM.

/** Where a file to open came from: the system picker, another app (VIEW or SEND), or Folio's Recent list. */
enum class OpenFrom { Picker, OtherApp, Recent }

object RecentCopies {
    const val MAX_COPIES = 20
    const val MAX_BYTES = 500L shl 20

    /**
     * Whether a file must be copied before opening. Files from other apps always are (their grant ends
     * with Folio's process); picker files only if [keepPermission] fails; Recent entries never are.
     * [keepPermission] is only called for picker files.
     */
    fun needsCopy(from: OpenFrom, keepPermission: () -> Boolean): Boolean = when (from) {
        OpenFrom.Recent -> false
        OpenFrom.Picker -> !keepPermission()
        OpenFrom.OtherApp -> true
    }

    /** One private copy: its path, when its Recent entry was last opened (ms) and its size. */
    data class Copy(val path: String, val time: Long, val bytes: Long)

    /**
     * The copies to delete so that at most [maxCount] remain and they total at most [maxBytes], oldest
     * first. The copy at [openPath] (the open document) is never chosen, even if that leaves the limits
     * exceeded.
     */
    fun toEvict(copies: List<Copy>, openPath: String?, maxCount: Int = MAX_COPIES, maxBytes: Long = MAX_BYTES): Set<String> {
        var count = copies.size
        var bytes = copies.sumOf { it.bytes }
        val drop = LinkedHashSet<String>()
        for (c in copies.sortedBy { it.time }) {
            if (count <= maxCount && bytes <= maxBytes) break
            if (c.path == openPath) continue
            drop += c.path
            count--
            bytes -= c.bytes
        }
        return drop
    }
}
