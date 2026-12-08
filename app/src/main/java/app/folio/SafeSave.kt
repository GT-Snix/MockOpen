package app.folio

// How Save writes over the original without ever leaving it half-written. Plain Kotlin with no
// Android types, so it is unit-tested on the JVM (SafeSaveTest). Library supplies the file operations.

object SafeSave {
    /**
     * Writes a saved file of [tempBytes] bytes over the original. In order:
     *  1. the saved file must not be empty, otherwise nothing is touched;
     *  2. [backup] keeps a copy of the original, otherwise nothing is touched;
     *  3. [write] writes the saved file over the original, and [readBack] must then report exactly
     *     [tempBytes] bytes there;
     *  4. if step 3 fails in any way (an exception halfway, or a different size), [restore] writes the
     *     backup back.
     * Returns true when the original now holds the saved file. False means the original is as it was
     * and the caller should offer Save as.
     */
    suspend fun replace(
        tempBytes: Long,
        backup: suspend () -> Unit,
        write: suspend () -> Unit,
        readBack: suspend () -> Long?,
        restore: suspend () -> Unit,
    ): Boolean {
        if (tempBytes <= 0) return false
        if (runCatching { backup() }.isFailure) return false
        val ok = runCatching { write(); readBack() == tempBytes }.getOrDefault(false)
        if (!ok) runCatching { restore() }
        return ok
    }
}
