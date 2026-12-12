package app.folio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import java.io.File
import java.io.IOException
import kotlin.math.max
import kotlin.math.roundToInt

/** Pages to JPEG files in a folder the user picked. */
object Pictures {
    private const val DPI = 200f
    private const val MAX_SIDE = 4000

    /** Renders every page of [pdf] into [tree] as "<base>-p01.jpg" and so on. Returns how many were written. */
    fun write(ctx: Context, pdf: File, tree: Uri, base: String): Int {
        val cr = ctx.contentResolver
        val dir = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        ParcelFileDescriptor.open(pdf, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            PdfRenderer(fd).use { r ->
                val digits = max(2, r.pageCount.toString().length)
                for (i in 0 until r.pageCount) {
                    r.openPage(i).use { page ->
                        var w = page.width / 72f * DPI
                        var h = page.height / 72f * DPI
                        val big = max(w, h)
                        if (big > MAX_SIDE) { w = w * MAX_SIDE / big; h = h * MAX_SIDE / big }
                        val bmp = Bitmap.createBitmap(w.roundToInt().coerceAtLeast(1), h.roundToInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
                        try {
                            bmp.eraseColor(Color.WHITE)
                            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                            val name = "$base-p${(i + 1).toString().padStart(digits, '0')}.jpg"
                            val doc = DocumentsContract.createDocument(cr, dir, "image/jpeg", name)
                                ?: throw IOException("Couldn't make $name in that folder")
                            cr.openOutputStream(doc)?.use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
                                ?: throw IOException("Couldn't write $name")
                        } finally {
                            bmp.recycle()
                        }
                    }
                }
                return r.pageCount
            }
        }
    }
}
