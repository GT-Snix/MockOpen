package app.folio

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import java.io.File
import java.io.IOException
import java.io.OutputStream

/**
 * MockOpen's own copies of PDFs opened from other apps (WhatsApp, Gmail, Share, Open with) and of picker
 * files MockOpen can't keep access to. On Android 10 and later they are ordinary files in
 * Documents/MockOpen on the phone's storage: visible in the Files app, kept if MockOpen is uninstalled,
 * and never deleted by MockOpen unless the user deletes one. MockOpen needs no storage permission for
 * this, but it only sees the files it created itself (after a reinstall, older ones open through the
 * picker). Copies made before the rename stay in Documents/Folio and are still listed and reused.
 *
 * On Android 9 writing there needs a storage permission MockOpen doesn't ask for, so copies stay private
 * inside the app (filesDir/recents), as before.
 */
class CopyFolder(private val ctx: Context) {
    /** One copy: [location] is the folder as the user sees it, e.g. "Documents/MockOpen". */
    data class Entry(val uri: Uri, val name: String, val bytes: Long, val modified: Long, val location: String)

    val shared = Build.VERSION.SDK_INT >= 29
    val location = if (shared) CopyNames.SHARED_FOLDER else CopyNames.PRIVATE_FOLDER
    private val privateDir = File(ctx.filesDir, "recents").apply { mkdirs() }
    private val collection: Uri
        get() = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)

    /** Every copy, newest first. Call off the main thread. */
    fun list(): List<Entry> = runCatching {
        if (!shared) return@runCatching privateDir.listFiles().orEmpty().filter { it.isFile }
            .sortedByDescending { it.lastModified() }
            .map { Entry(Uri.fromFile(it), it.name, it.length(), it.lastModified(), location) }
        val cols = arrayOf(
            MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.DATE_MODIFIED, MediaStore.MediaColumns.RELATIVE_PATH,
        )
        val folders = CopyNames.COPY_FOLDERS
        ctx.contentResolver.query(
            collection, cols,
            folders.joinToString(" OR ") { "${MediaStore.MediaColumns.RELATIVE_PATH}=?" }, folders.toTypedArray(),
            "${MediaStore.MediaColumns.DATE_MODIFIED} DESC",
        )?.use { c ->
            buildList {
                while (c.moveToNext()) add(
                    Entry(
                        ContentUris.withAppendedId(collection, c.getLong(0)), c.getString(1), c.getLong(2), c.getLong(3) * 1000,
                        CopyNames.folderOf(c.getString(4)) ?: location,
                    ),
                )
            }
        }.orEmpty()
    }.getOrDefault(emptyList())

    /** Whether [uri] is one of MockOpen's copies (in Documents/MockOpen, or Documents/Folio from before the rename). */
    fun owns(uri: Uri): Boolean = folderOf(uri) != null

    /** The folder, as the user sees it, of the copy at [uri]; null if it isn't one of MockOpen's copies. */
    fun folderOf(uri: Uri): String? = when (uri.scheme) {
        "file" -> location.takeIf { File(uri.path ?: "").parentFile == privateDir }
        "content" -> if (!shared || uri.authority != MediaStore.AUTHORITY) null else runCatching {
            ctx.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.RELATIVE_PATH), null, null, null)?.use { c ->
                if (c.moveToFirst()) CopyNames.folderOf(c.getString(0)) else null
            }
        }.getOrNull()
        else -> null
    }

    /** Whether [uri] still exists and can be read. */
    fun exists(uri: Uri): Boolean = when (uri.scheme) {
        "file" -> File(uri.path ?: "").isFile
        else -> runCatching { ctx.contentResolver.openFileDescriptor(uri, "r")?.use { true } }.getOrNull() == true
    }

    /** The size of the file at [uri] as it reads back now, or null if it can't be read. */
    fun size(uri: Uri): Long? = runCatching {
        if (uri.scheme == "file") File(uri.path!!).takeIf { it.isFile }?.length()
        else ctx.contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize }
    }.getOrNull()?.takeIf { it >= 0 }

    /** Free space where copies go, in bytes. */
    fun freeSpace(): Long = (if (shared) ctx.getExternalFilesDir(null) else privateDir)?.usableSpace ?: privateDir.usableSpace

    /**
     * Creates a copy named after [title] and fills it with [write]. If [write] throws, the half-written
     * file is removed and the exception passes on. Returns the new file's URI.
     */
    suspend fun create(title: String, write: suspend (OutputStream) -> Unit): Uri {
        val name = CopyNames.copyName(title)
        if (!shared) {
            val taken = privateDir.list().orEmpty().toSet()
            val f = File(privateDir, CopyNames.unique(name, taken))
            try {
                f.outputStream().use { write(it) }
            } catch (e: Throwable) {
                f.delete(); throw e
            }
            return Uri.fromFile(f)
        }
        val cr = ctx.contentResolver
        val uri = cr.insert(collection, ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeOf(name))
            put(MediaStore.MediaColumns.RELATIVE_PATH, CopyNames.RELATIVE_PATH)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }) ?: throw IOException("Couldn't create a file in ${CopyNames.SHARED_FOLDER}")
        try {
            (cr.openOutputStream(uri, "w") ?: throw IOException("Couldn't write to ${CopyNames.SHARED_FOLDER}")).use { write(it) }
            cr.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (e: Throwable) {
            runCatching { cr.delete(uri, null, null) }
            throw e
        }
        return uri
    }

    /** Deletes one copy. Returns false if it couldn't be deleted. */
    fun delete(uri: Uri): Boolean = runCatching {
        if (uri.scheme == "file") File(uri.path!!).delete() else ctx.contentResolver.delete(uri, null, null) > 0
    }.getOrDefault(false)

    /** The type MediaStore gets for a new copy. A type it doesn't know would make it add ".bin" to the name. */
    private fun mimeOf(name: String): String =
        android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase())
            ?: "application/octet-stream"
}
