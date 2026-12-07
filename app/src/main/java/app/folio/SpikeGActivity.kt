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
import android.view.MotionEvent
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
    private lateinit var editor: CornerEditor
    private lateinit var editBar: LinearLayout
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
        actions.addView(Button(this).apply { text = "Corners"; setOnClickListener { editCorners() } }, LinearLayout.LayoutParams(0, -2, 1f))
        actions.addView(Button(this).apply { text = "Use this page"; setOnClickListener { handOff() } }, LinearLayout.LayoutParams(0, -2, 1f))
        result.addView(shown, LinearLayout.LayoutParams(-1, 0, 1f))
        result.addView(filters)
        result.addView(actions)
        editor = CornerEditor(this)
        editBar = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE; setBackgroundColor(Color.BLACK) }
        val editActions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        editActions.addView(Button(this).apply { text = "Reset"; setOnClickListener { editor.reset() } }, LinearLayout.LayoutParams(0, -2, 1f))
        editActions.addView(Button(this).apply { text = "Done"; setOnClickListener { doneEditing() } }, LinearLayout.LayoutParams(0, -2, 1f))
        editBar.addView(editor, LinearLayout.LayoutParams(-1, 0, 1f))
        editBar.addView(editActions)
        root.addView(preview); root.addView(overlay); root.addView(result); root.addView(editBar); root.addView(status, FrameLayout.LayoutParams(-1, -2))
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
            val (y, u, v) = it.planes
            val t0 = SystemClock.elapsedRealtimeNanos()
            val q = ScanNative.detectYuv(y.buffer, u.buffer, v.buffer, it.width, it.height, y.rowStride, u.rowStride, u.pixelStride)
            val ms = (SystemClock.elapsedRealtimeNanos() - t0) / 1_000_000
            synchronized(frameMs) { frameMs += ms; if (frameMs.size > 200) frameMs.removeAt(0) }
            val rot = it.imageInfo.rotationDegrees
            val (uw, uh) = if (rot % 180 == 0) it.width to it.height else it.height to it.width
            val upright = q?.let { c -> rotate(c, rot, it.width, it.height) }
            val fire = auto.update(upright, uw)
            val shownCorners = auto.corners
            runOnUiThread {
                overlay.set(shownCorners, uw, uh)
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
                    page = src
                    if (c == null) { corners = CornerDrag.default(src.width, src.height); status.text = "No page found in the full photo: drag the corners"; editCorners(); return@runOnUiThread }
                    corners = c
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

    private fun retake() { result.visibility = View.GONE; editBar.visibility = View.GONE; page = null; corners = null; auto.reset(); capturing = false }

    /** The "drag the corners" mode: the whole photo with the outline, 4 corner and 4 side handles. */
    private fun editCorners() {
        val p = page ?: return; val c = corners ?: CornerDrag.default(p.width, p.height)
        editor.set(p, c)
        editBar.visibility = View.VISIBLE
    }

    private fun doneEditing() {
        corners = editor.corners
        editBar.visibility = View.GONE
        result.visibility = View.VISIBLE
        render()
    }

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

    /** Shows the captured photo (fit inside the view) and lets the user drag the 8 handles (rules in CornerDrag). */
    private class CornerEditor(ctx: Context) : View(ctx) {
        private var photo: Bitmap? = null
        private var start = FloatArray(8)
        var corners = FloatArray(8); private set
        private var handle = -1
        private var lastX = 0f; private var lastY = 0f
        private var s = 1f; private var ox = 0f; private var oy = 0f
        private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFD4F25A.toInt(); strokeWidth = 6f; style = Paint.Style.STROKE }
        private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFD4F25A.toInt() }
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; strokeWidth = 4f; style = Paint.Style.STROKE }

        fun set(p: Bitmap, c: FloatArray) { photo = p; start = c.copyOf(); corners = c.copyOf(); invalidate() }
        fun reset() { corners = start.copyOf(); invalidate() }

        override fun onDraw(canvas: Canvas) {
            val p = photo ?: return
            s = minOf(width.toFloat() / p.width, height.toFloat() / p.height)
            ox = (width - p.width * s) / 2; oy = (height - p.height * s) / 2
            canvas.save(); canvas.translate(ox, oy); canvas.scale(s, s); canvas.drawBitmap(p, 0f, 0f, null); canvas.restore()
            val path = Path()
            for (i in 0 until 4) { val x = ox + corners[2 * i] * s; val y = oy + corners[2 * i + 1] * s; if (i == 0) path.moveTo(x, y) else path.lineTo(x, y) }
            path.close()
            canvas.drawPath(path, line)
            val hs = CornerDrag.handles(corners)
            for (h in 0 until 8) {
                val x = ox + hs[2 * h] * s; val y = oy + hs[2 * h + 1] * s
                val r = if (h < 4) 26f else 18f
                canvas.drawCircle(x, y, r, dot); canvas.drawCircle(x, y, r, ring)
            }
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            val p = photo ?: return false
            val px = (e.x - ox) / s; val py = (e.y - oy) / s
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    handle = CornerDrag.nearest(corners, px, py, 56f / s) // about 56 screen px to grab a handle
                    lastX = px; lastY = py
                    return handle >= 0
                }
                MotionEvent.ACTION_MOVE -> if (handle >= 0) {
                    corners = CornerDrag.drag(corners, handle, px - lastX, py - lastY, p.width, p.height)
                    lastX = px; lastY = py
                    invalidate()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { handle = -1; performClick() }
            }
            return true
        }

        override fun performClick(): Boolean = super.performClick()
    }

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
