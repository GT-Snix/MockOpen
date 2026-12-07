package app.folio

import android.graphics.Bitmap
import java.nio.ByteBuffer

/** Spike G: the native scanner (app/src/main/cpp). Corners are 8 floats: TL, TR, BR, BL as x, y. */
object ScanNative {
    init { System.loadLibrary("folioscan") }

    /** Filters, in the order scan.hpp numbers them. Every one includes shadow removal. */
    enum class Filter(val label: String) { Original("Original"), Auto("Auto"), BlackWhite("B&W"), Grayscale("Grayscale"), ColourBoost("Colour boost") }

    /** Finds the page in a YUV_420_888 camera frame (U and V give saturation). Null if there is none. */
    external fun detectYuv(y: ByteBuffer, u: ByteBuffer, v: ByteBuffer, width: Int, height: Int, yStride: Int, uvStride: Int, uvPixelStride: Int): FloatArray?
    /** Finds the page in an ARGB_8888 photo, with the sides refined on the full-resolution image. */
    external fun detectBitmap(bitmap: Bitmap): FloatArray?
    external fun outputSize(corners: FloatArray): IntArray
    external fun processInto(src: Bitmap, corners: FloatArray, filter: Int, dst: Bitmap): Boolean
    /** [ms per 640x480 frame, ms per full photo, 8 corners or NaN], medians of [reps] runs. */
    external fun bench(bitmap: Bitmap, reps: Int): FloatArray

    /** The page cut out, flattened and filtered. [src] must be ARGB_8888. */
    fun process(src: Bitmap, corners: FloatArray, filter: Filter): Bitmap {
        val (w, h) = outputSize(corners)
        val dst = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        check(processInto(src, corners, filter.ordinal, dst)) { "scan failed" }
        return dst
    }
}
