package app.folio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt

/** A signature from a photo of it on paper: the paper's shadows taken out, then the ink traced. */
object SignaturePhoto {
    /** The photo at [uri], at most 1600 pixels on its long side, with shadows and lamp falloff evened out. */
    fun load(ctx: Context, uri: Uri): Bitmap? = runCatching {
        val bmp = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ctx.contentResolver, uri)) { d, info, _ ->
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val m = max(info.size.width, info.size.height)
            if (m > 1600) d.setTargetSize(info.size.width * 1600 / m, info.size.height * 1600 / m)
        }
        val flat = Bitmap.createBitmap(bmp.width, bmp.height, Bitmap.Config.ARGB_8888)
        Canvas(flat).apply { drawColor(android.graphics.Color.WHITE); drawBitmap(bmp, 0f, 0f, null) }
        bmp.recycle()
        val px = IntArray(flat.width * flat.height)
        flat.getPixels(px, 0, flat.width, 0, 0, flat.width, flat.height)
        ScanEngine.removeShadows(px, flat.width, flat.height)
        flat.setPixels(px, 0, flat.width, 0, 0, flat.width, flat.height)
        flat
    }.getOrNull()

    /** How dark ink must be to count: a lighter setting picks up fainter pen. */
    enum class Ink(val label: String, val shift: Int) { Light("Faint pen", 30), Normal("Normal", 0), Dark("Dark pen only", -30) }

    /** The ink in [rect] (0..1 of [photo]) as a black-and-white mask, at most 700 pixels wide. */
    fun mask(photo: Bitmap, rect: NRect, ink: Ink): Triple<BooleanArray, Int, Int> {
        val l = (rect.l * photo.width).roundToInt().coerceIn(0, photo.width - 1)
        val t = (rect.t * photo.height).roundToInt().coerceIn(0, photo.height - 1)
        val w = ((rect.r - rect.l) * photo.width).roundToInt().coerceIn(1, photo.width - l)
        val h = ((rect.b - rect.t) * photo.height).roundToInt().coerceIn(1, photo.height - t)
        var part = Bitmap.createBitmap(photo, l, t, w, h)
        if (w > 700) part = Bitmap.createScaledBitmap(part, 700, max(1, h * 700 / w), true)
        val pw = part.width; val ph = part.height
        val px = IntArray(pw * ph)
        part.getPixels(px, 0, pw, 0, 0, pw, ph)
        val gray = IntArray(px.size) { i -> val c = px[i]; ((c shr 16 and 255) * 30 + (c shr 8 and 255) * 59 + (c and 255) * 11) / 100 }
        // Otsu splits ink from paper; on a page that is nearly all paper it can sit too high, so it is capped.
        val th = (ScanEngine.otsu(gray).coerceAtMost(200) + ink.shift).coerceIn(50, 235)
        val m = Trace.clean(Trace.ink(gray, th), pw, ph, max(6, pw * ph / 4000))
        return Triple(m, pw, ph)
    }

    /** A frame around all the ink in [photo], a little bigger than it, or the whole photo. */
    fun frame(photo: Bitmap): NRect {
        val (m, w, h) = mask(photo, NRect(0f, 0f, 1f, 1f), Ink.Normal)
        val b = Trace.bounds(m, w, h) ?: return NRect(0f, 0f, 1f, 1f)
        val px = 0.04f; val py = 0.06f
        return NRect(
            (b[0].toFloat() / w - px).coerceAtLeast(0f), (b[1].toFloat() / h - py).coerceAtLeast(0f),
            (b[2].toFloat() / w + px).coerceAtMost(1f), (b[3].toFloat() / h + py).coerceAtMost(1f),
        )
    }
}

/**
 * Signing from a photo: take or choose one, frame the signature, choose how faint the pen may be, and see
 * what will be kept. [onSignature] gets the traced signature, or null while there is none yet.
 */
@Composable
fun SignaturePhotoPanel(onSignature: (EditorVM.Signature?) -> Unit) {
    val ctx = LocalContext.current
    var uri by remember { mutableStateOf<Uri?>(null) }
    var photo by remember { mutableStateOf<Bitmap?>(null) }
    var loading by remember { mutableStateOf(false) }
    var rect by remember { mutableStateOf(NRect(0f, 0f, 1f, 1f)) }
    var ink by remember { mutableStateOf(SignaturePhoto.Ink.Normal) }
    var sig by remember { mutableStateOf<EditorVM.Signature?>(null) }
    var failed by remember { mutableStateOf(false) }

    val shot = remember { File(ctx.cacheDir, "scan").apply { mkdirs() }.let { File(it, "signature-photo.jpg") } }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        if (ok) uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", shot).buildUpon().appendQueryParameter("t", "${System.nanoTime()}").build()
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { it?.let { u -> uri = u } }

    LaunchedEffect(uri) {
        val u = uri ?: return@LaunchedEffect
        loading = true; failed = false
        val p = withContext(Dispatchers.Default) { SignaturePhoto.load(ctx, u) }
        photo = p
        if (p == null) failed = true else rect = withContext(Dispatchers.Default) { SignaturePhoto.frame(p) }
        loading = false
    }
    LaunchedEffect(photo, rect, ink) {
        val p = photo ?: return@LaunchedEffect
        sig = withContext(Dispatchers.Default) { SignaturePhoto.mask(p, rect, ink).let { (m, w, h) -> Trace.signature(m, w, h) } }
        onSignature(sig)
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { camera.launch(FileProvider.getUriForFile(ctx, ctx.packageName + ".files", shot)) }) { Text("Take a photo") }
            OutlinedButton(onClick = { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) { Text("Choose one") }
        }
        val p = photo
        when {
            loading -> Box(Modifier.fillMaxWidth().height(160.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            failed -> Text("MockOpen couldn't open that picture.", color = MaterialTheme.colorScheme.error)
            p == null -> Text(
                "Sign a plain sheet of paper with a dark pen and photograph it close up, in good light.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            else -> {
                FrameEditor(p, p.width.toFloat() / p.height, rect, Modifier.fillMaxWidth().height(170.dp)) { rect = it }
                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    SignaturePhoto.Ink.entries.forEach { k -> Chip(k.label, k == ink) { ink = k } }
                }
                Box(Modifier.fillMaxWidth().height(80.dp).clip(MaterialTheme.shapes.medium).background(Color.White).padding(10.dp)) {
                    val s = sig
                    if (s != null) SignaturePreview(s)
                    else Text("No ink in the frame", Modifier.align(Alignment.Center), color = Color(0xFF757575))
                }
            }
        }
    }
}
