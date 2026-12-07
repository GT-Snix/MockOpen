package app.folio

import android.Manifest
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.max

/**
 * Spike G: a bare test screen for the scanner, not the real one. Live preview with the detected page drawn
 * over it, auto-capture once the corners hold still (AutoCapture), then the page flattened in each of the
 * five filters. "Use" hands the page to Folio's existing images-to-PDF path (ACTION_SEND_MULTIPLE, which
 * MainActivity passes to EditorVM.openImages), without changing EditorVM.
 */
class SpikeGActivity : ComponentActivity() {
    private lateinit var preview: PreviewView
    private lateinit var overlay: Overlay
    private lateinit var status: TextView
    private lateinit var result: LinearLayout
    private lateinit var shown: ImageView
    private val analysis = Executors.newSingleThreadExecutor()
    private val auto = AutoCapture()
    private var capture: ImageCapture? = null
    private var capturing = false
    private var page: Bitmap? = null
    private var corners: FloatArray? = null
    private var filter = ScanNative.Filter.Auto
    private val frameMs = ArrayList<Long>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = FrameLayout(this)
        preview = PreviewView(this).apply { scaleType = PreviewView.ScaleType.FILL_CENTER }
        overlay = Overlay(this)
        status = TextView(this).apply { setTextColor(Color.WHITE); setBackgroundColor(0x99000000.toInt()); textSize = 16f; setPadding(32, 24, 32, 24) }
        shown = ImageView(this).apply { setBackgroundColor(Color.BLACK); scaleType = ImageView.ScaleType.FIT_CENTER }
        result = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE; setBackgroundColor(Color.BLACK) }
        val filters = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        ScanNative.Filter.entries.forEach { f -> filters.addView(Button(this).apply { text = f.label; textSize = 11f; setOnClickListener { filter = f; render() } }, LinearLayout.LayoutParams(0, -2, 1f)) }
        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        actions.addView(Button(this).apply { text = "Retake"; setOnClickListener { retake() } }, LinearLayout.LayoutParams(0, -2, 1f))
        actions.addView(Button(this).apply { text = "Use this page"; setOnClickListener { handOff() } }, LinearLayout.LayoutParams(0, -2, 1f))
        result.addView(shown, LinearLayout.LayoutParams(-1, 0, 1f))
        result.addView(filters)
        result.addView(actions)
        root.addView(preview); root.addView(overlay); root.addView(status, FrameLayout.LayoutParams(-1, -2)); root.addView(result)
        setContentView(root)
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) start()
        else requestPermissions(arrayOf(Manifest.permission.CAMERA), 1)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) start() else status.text = "Camera permission is needed for the scanner spike."
    }

    private fun start() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            val provider = future.get()
            val pv = Preview.Builder().build().also { it.surfaceProvider = preview.surfaceProvider }
            val an = ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
            an.setAnalyzer(analysis, ::analyse)
            capture = ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY).build()
            provider.unbindAll()
            provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, pv, an, capture)
        }, ContextCompat.getMainExecutor(this))
    }

    /** One camera frame: detect on the Y plane, draw, and take the picture when the page has held still. */
    private fun analyse(img: ImageProxy) {
        img.use {
            if (capturing) return
            val y = it.planes[0]
            val t0 = SystemClock.elapsedRealtimeNanos()
            val q = ScanNative.detectGray(y.buffer, it.width, it.height, y.rowStride)
            val ms = (SystemClock.elapsedRealtimeNanos() - t0) / 1_000_000
            synchronized(frameMs) { frameMs += ms; if (frameMs.size > 200) frameMs.removeAt(0) }
            val rot = it.imageInfo.rotationDegrees
            val (uw, uh) = if (rot % 180 == 0) it.width to it.height else it.height to it.width
            val upright = q?.let { c -> rotate(c, rot, it.width, it.height) }
            val fire = auto.update(upright, uw)
            runOnUiThread {
                overlay.set(upright, uw, uh)
                status.text = when {
                    upright == null -> "Looking for a page  ·  ${ms} ms/frame (${it.width}x${it.height})"
                    else -> "Hold still ${auto.progress}/10  ·  ${ms} ms/frame"
                }
                if (fire) takePicture()
            }
        }
    }

    /** Frame coordinates to the upright image the user sees. */
    private fun rotate(c: FloatArray, rot: Int, w: Int, h: Int) = FloatArray(8) { i ->
        val x = c[i - i % 2]; val y = c[i - i % 2 + 1]
        val (rx, ry) = when (rot) { 90 -> (h - y) to x; 180 -> (w - x) to (h - y); 270 -> y to (w - x); else -> x to y }
        if (i % 2 == 0) rx else ry
    }

    private fun takePicture() {
        val cap = capture ?: return
        capturing = true
        status.text = "Captured, flattening..."
        cap.takePicture(analysis, object : ImageCapture.OnImageCapturedCallback() {
            override fun onCaptureSuccess(image: ImageProxy) {
                val rot = image.imageInfo.rotationDegrees
                val raw = image.toBitmap()
                image.close()
                val bmp = if (rot == 0) raw else Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, Matrix().apply { postRotate(rot.toFloat()) }, true)
                val src = bmp.copy(Bitmap.Config.ARGB_8888, false)
                val c = ScanNative.detectBitmap(src)
                runOnUiThread {
                    if (c == null) { status.text = "Lost the page in the full photo; try again"; retake(); return@runOnUiThread }
                    page = src; corners = c
                    result.visibility = View.VISIBLE
                    render()
                }
            }
            override fun onError(e: ImageCaptureException) { runOnUiThread { status.text = "Capture failed: ${e.message}"; capturing = false } }
        })
    }

    private fun render() {
        val p = page ?: return; val c = corners ?: return
        val t0 = SystemClock.elapsedRealtime()
        shown.setImageBitmap(ScanNative.process(p, c, filter))
        status.text = "${filter.label}: ${SystemClock.elapsedRealtime() - t0} ms to flatten and filter ${p.width}x${p.height}  ·  median ${median()} ms/frame"
    }

    private fun median(): Long = synchronized(frameMs) { frameMs.sorted().let { if (it.isEmpty()) 0 else it[it.size / 2] } }

    private fun retake() { result.visibility = View.GONE; page = null; corners = null; auto.reset(); capturing = false }

    /** The flattened page as a JPEG in cache, sent to Folio's images-to-PDF path. */
    private fun handOff() {
        val p = page ?: return; val c = corners ?: return
        val dir = File(cacheDir, "share").apply { mkdirs() }
        val f = File(dir, "scan-${System.currentTimeMillis()}.jpg")
        f.outputStream().use { ScanNative.process(p, c, filter).compress(Bitmap.CompressFormat.JPEG, 90, it) }
        val uri = FileProvider.getUriForFile(this, "$packageName.files", f)
        startActivity(Intent(this, MainActivity::class.java).apply {
            action = Intent.ACTION_SEND_MULTIPLE
            type = "image/jpeg"
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, arrayListOf(uri))
            clipData = ClipData.newRawUri("scan", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        })
        Log.i("SpikeG", "handed ${f.name} to openImages")
    }

    override fun onDestroy() { super.onDestroy(); analysis.shutdown() }

    /** Draws the detected page's outline and corners over the preview (FILL_CENTER mapping). */
    private class Overlay(ctx: Context) : View(ctx) {
        private var q: FloatArray? = null
        private var iw = 1; private var ih = 1
        private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFD4F25A.toInt(); strokeWidth = 8f; style = Paint.Style.STROKE }
        private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFD4F25A.toInt() }
        private val fill = Paint().apply { color = 0x33D4F25A }
        fun set(c: FloatArray?, w: Int, h: Int) { q = c; iw = w; ih = h; invalidate() }
        override fun onDraw(canvas: Canvas) {
            val c = q ?: return
            val s = max(width.toFloat() / iw, height.toFloat() / ih)
            val ox = (width - iw * s) / 2; val oy = (height - ih * s) / 2
            val path = Path()
            for (i in 0 until 4) {
                val x = ox + c[2 * i] * s; val y = oy + c[2 * i + 1] * s
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                canvas.drawCircle(x, y, 18f, dot)
            }
            path.close()
            canvas.drawPath(path, fill); canvas.drawPath(path, line)
        }
    }
}
