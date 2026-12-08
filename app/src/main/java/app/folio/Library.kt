package app.folio

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException

/**
 * Where MockOpen's files come from and how they stay reachable: the Recent list, MockOpen's copies of
 * files it can't keep access to (in Documents/MockOpen, see [CopyFolder]), keeping access across
 * restarts, and reading from and writing to content URIs. Knows nothing about what is open on screen.
 *
 * Files shared or opened from other apps come with a grant that ends with MockOpen's process, and some
 * picker files can't be kept either. Those are copied into Documents/MockOpen so they reopen from Recent
 * and from Home's "MockOpen files"; Save writes to the copy. MockOpen never deletes a copy unless the
 * user does. The decisions themselves are in [RecentCopies], unit-tested.
 */
class Library(private val ctx: Context) {
    private val prefs = ctx.getSharedPreferences("folio", Context.MODE_PRIVATE)

    /** [time] is when the file was last opened in MockOpen (ms), 0 if unknown. */
    /** [origin] is the URI a MockOpen copy was made from, so opening the same file again reuses the copy. */
    data class Recent(val uri: String, val name: String, val time: Long = 0, val origin: String? = null)

    /** A file ready to open: [target] is what to read and where Save writes, [origin] what a copy was made from. */
    data class Resolved(val target: Uri, val title: String, val origin: String?)

    /** MockOpen wasn't allowed to read a file (the grant ended, or the file is gone). */
    class NoAccess : IOException("MockOpen wasn't allowed to read that file. Try opening it from MockOpen instead.")

    var recents by mutableStateOf(loadRecents()); private set

    /** MockOpen's own copies of files opened from other apps, for Home's "MockOpen files" list. */
    val copyFolder = CopyFolder(ctx)
    var copies by mutableStateOf<List<CopyFolder.Entry>>(emptyList()); private set

    fun displayName(uri: Uri): String = runCatching {
        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/') ?: "Document.pdf"

    private fun openInput(uri: Uri) = try {
        ctx.contentResolver.openInputStream(uri)
    } catch (e: SecurityException) {
        null
    } catch (e: IOException) {
        null
    } ?: throw NoAccess()

    /** Copies the file at [uri] into [into]. Throws [NoAccess] if it can't be read. */
    suspend fun fetch(uri: Uri, into: File) = withContext(Dispatchers.IO) {
        openInput(uri).use { i -> into.outputStream().use { i.copyTo(it) } }
    }

    /**
     * Saves over an original: writes [saved] (a finished file Document wrote) over the file at [uri]
     * through [SafeSave], keeping a backup in the cache so a write that fails halfway is undone.
     * Returns false if the original couldn't be replaced; it is then as it was, and the caller offers Save as.
     */
    suspend fun replace(saved: File, uri: Uri): Boolean = withContext(Dispatchers.IO) {
        val backup = File(saved.parentFile, "original.bak")
        try {
            SafeSave.replace(
                tempBytes = saved.length(),
                backup = { fetch(uri, backup) },
                write = { writeTo(saved, uri) },
                readBack = { bytesAt(uri) },
                restore = { writeTo(backup, uri) },
            )
        } finally {
            backup.delete()
        }
    }

    /** How many bytes the file at [uri] holds, counted by reading it (a provider's SIZE column can lag after a write). */
    private fun bytesAt(uri: Uri): Long? = runCatching {
        openInput(uri).use { i ->
            val buf = ByteArray(256 shl 10)
            var n = 0L
            while (true) { val r = i.read(buf); if (r < 0) break; n += r }
            n
        }
    }.getOrNull()

    /** Writes [file] to [uri], a new file (Save as, Export). For the original, use [replace]. */
    suspend fun writeTo(file: File, uri: Uri) = withContext(Dispatchers.IO) {
        val out = runCatching { ctx.contentResolver.openOutputStream(uri, "wt") }.getOrNull()
            ?: ctx.contentResolver.openOutputStream(uri, "w")
            ?: throw IOException("Couldn't write there")
        out.use { o -> file.inputStream().use { it.copyTo(o) } }
    }

    /**
     * Decides what to open for [uri] opened from [from]: the file itself, an earlier copy of it, or a new
     * copy (written now, reporting "Copying n%" through [progress]). [recent] is the entry it was opened
     * from, if any. Throws a readable IOException (full disk, unreadable file).
     */
    suspend fun resolve(uri: Uri, from: OpenFrom, recent: Recent?, progress: (String) -> Unit): Resolved = when {
        from == OpenFrom.Recent -> Resolved(uri, recent?.name ?: displayName(uri), null)
        !RecentCopies.needsCopy(from) { keepPermission(uri) } -> Resolved(uri, displayName(uri), null)
        else -> {
            val origin = uri.toString()
            val had = withContext(Dispatchers.IO) {
                RecentCopies.existingCopy(origin, recents.map { it.uri to it.origin }) { copyFolder.exists(Uri.parse(it)) }
            }
            val target = had?.let { Uri.parse(it) } ?: copyIn(uri, displayName(uri), progress)
            Resolved(target, displayName(target), origin)
        }
    }

    /** Copies [uri] into a new MockOpen copy, reporting progress. Throws a readable IOException on a full disk. */
    private suspend fun copyIn(uri: Uri, title: String, progress: (String) -> Unit): Uri = withContext(Dispatchers.IO) {
        val total = runCatching {
            ctx.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null
            }
        }.getOrNull()
        val full = IOException("There isn't enough free storage to open $title. Free up some space and try again.")
        if (total != null && copyFolder.freeSpace() < total + (8L shl 20)) throw full
        try {
            copyFolder.create(title) { o ->
                openInput(uri).use { i ->
                    val buf = ByteArray(256 shl 10)
                    var done = 0L
                    var shown = -1
                    while (true) {
                        val n = i.read(buf)
                        if (n < 0) break
                        o.write(buf, 0, n)
                        done += n
                        val pct = if (total != null && total > 0) (done * 100 / total).toInt().coerceAtMost(100) else -1
                        if (pct / 5 != shown / 5) {
                            shown = pct
                            withContext(Dispatchers.Main) { progress(if (pct >= 0) "Copying $pct%" else "Copying") }
                        }
                    }
                }
            }
        } catch (e: IOException) {
            if (e is NoAccess) throw e
            val noSpace = (e.message ?: "").contains("ENOSPC") || (e.message ?: "").contains("No space left", true)
            throw if (noSpace || copyFolder.freeSpace() < (1L shl 20)) full else IOException("Couldn't read $title")
        }
    }

    /** Reloads the list of MockOpen's copies (the user may have deleted or renamed files in the Files app). */
    suspend fun refreshCopies() {
        copies = withContext(Dispatchers.IO) { copyFolder.list() }
    }

    /**
     * Copies kept privately by earlier versions (filesDir/recents) move to Documents/MockOpen, keeping their
     * Recent entry. Only on Android 10+, where copies are shared.
     */
    suspend fun movePrivateCopies() {
        if (!copyFolder.shared) return
        val old = File(ctx.filesDir, "recents")
        val moved = HashMap<String, String>()
        withContext(Dispatchers.IO) {
            for (r in recents) {
                val u = Uri.parse(r.uri)
                val f = File(u.path ?: continue)
                if (u.scheme != "file" || f.parentFile != old || !f.isFile) continue
                RecentCopies.moveCopy(
                    originalBytes = f.length(),
                    copy = { copyFolder.create(r.name) { o -> f.inputStream().use { it.copyTo(o) } }.toString() },
                    sizeOf = { copyFolder.size(Uri.parse(it)) },
                    discard = { copyFolder.delete(Uri.parse(it)) },
                    deleteOriginal = { f.delete() },
                )?.let { moved[r.uri] = it }
            }
        }
        if (moved.isNotEmpty()) saveRecents(recents.map { r -> moved[r.uri]?.let { r.copy(uri = it) } ?: r })
    }

    /** The Recent entry for a copy, or a new one if it has none. */
    fun recentFor(e: CopyFolder.Entry): Recent = recents.firstOrNull { it.uri == e.uri.toString() } ?: Recent(e.uri.toString(), e.name)

    /** Deletes one of MockOpen's copies for good, and its Recent entry. Returns false if it couldn't be deleted. */
    suspend fun deleteCopy(e: CopyFolder.Entry): Boolean {
        val ok = withContext(Dispatchers.IO) { copyFolder.delete(e.uri) }
        if (ok) saveRecents(recents.filter { it.uri != e.uri.toString() })
        return ok
    }

    /** Keeps access to [uri] across restarts. Returns false if not even read access could be kept. */
    fun keepPermission(uri: Uri): Boolean {
        val cr = ctx.contentResolver
        val rw = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        return runCatching { cr.takePersistableUriPermission(uri, rw) }.isSuccess ||
            runCatching { cr.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }.isSuccess
    }

    private fun loadRecents(): List<Recent> = runCatching {
        val a = JSONArray(prefs.getString("recents", "[]"))
        (0 until a.length()).map { a.getJSONObject(it).let { o -> Recent(o.getString("u"), o.getString("n"), o.optLong("t", 0), o.optString("o").ifEmpty { null }) } }
    }.getOrDefault(emptyList())

    /** Reads the Recent list again from storage. */
    fun reloadRecents() { recents = loadRecents() }

    private fun saveRecents(list: List<Recent>) {
        val a = JSONArray()
        list.forEach { a.put(JSONObject().put("u", it.uri).put("n", it.name).put("t", it.time).apply { it.origin?.let { o -> put("o", o) } }) }
        prefs.edit().putString("recents", a.toString()).apply()
        recents = list
    }

    /** Puts [uri] first in Recent (at most 20 entries), keeping the copy's [origin]. */
    fun remember(uri: Uri, name: String, origin: String? = null) {
        val keepOrigin = origin ?: recents.firstOrNull { it.uri == uri.toString() }?.origin
        val others = recents.filter { it.uri != uri.toString() && (keepOrigin == null || it.origin != keepOrigin) }
        saveRecents((listOf(Recent(uri.toString(), name, System.currentTimeMillis(), keepOrigin)) + others).take(20))
    }

    /** Removes [r] from Recent. The file itself stays, including a MockOpen copy (delete those under "MockOpen files"). */
    fun forget(r: Recent) {
        saveRecents(recents.filter { it.uri != r.uri })
    }

    /** Where a Recent entry's file is, if it is one of MockOpen's copies (e.g. "Documents/MockOpen"). Off the main thread. */
    fun locationOf(r: Recent): String? = copyFolder.folderOf(Uri.parse(r.uri))

    /** File size in bytes, or null if the provider won't say or access was lost. Call off the main thread. */
    fun sizeOf(r: Recent): Long? = runCatching {
        Uri.parse(r.uri).takeIf { it.scheme == "file" }?.let { return@runCatching File(it.path!!).length() }
        ctx.contentResolver.query(Uri.parse(r.uri), arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null
        }
    }.getOrNull()
}
