package app.folio

import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Print
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.zIndex
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

/** Quick Preview's two settings, and the PDF apps installed on the phone. */
object QuickPreview {
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("folio", Context.MODE_PRIVATE)

    /** On: PDFs other apps open show in the floating card first. Off: straight into the full viewer. */
    fun enabled(ctx: Context) = prefs(ctx).getBoolean("quickPreview", true)
    fun setEnabled(ctx: Context, on: Boolean) = prefs(ctx).edit().putBoolean("quickPreview", on).apply()

    /** Other PDF apps the user wants as buttons on the card, by package name. */
    fun pinned(ctx: Context): Set<String> = prefs(ctx).getStringSet("previewApps", emptySet()).orEmpty()
    fun setPinned(ctx: Context, pkgs: Set<String>) = prefs(ctx).edit().putStringSet("previewApps", pkgs).apply()

    /** Other installed apps that open PDFs: package name to label, sorted by label. */
    fun pdfApps(ctx: Context): List<Pair<String, String>> {
        val pm = ctx.packageManager
        val probe = Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse("content://${ctx.packageName}.files/x.pdf"), "application/pdf")
        return pm.queryIntentActivities(probe, PackageManager.MATCH_DEFAULT_ONLY)
            .map { it.activityInfo }
            .filter { it.exported && it.packageName != ctx.packageName }
            .distinctBy { it.packageName }
            .map { it.packageName to it.applicationInfo.loadLabel(pm).toString() }
            .sortedBy { it.second.lowercase() }
    }
}

/** Settings for Quick Preview, opened from Home. */
@Composable
fun QuickPreviewSettings(onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    var on by remember { mutableStateOf(QuickPreview.enabled(ctx)) }
    var pinned by remember { mutableStateOf(QuickPreview.pinned(ctx)) }
    val apps = remember { QuickPreview.pdfApps(ctx) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Quick Preview") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Row(Modifier.fillMaxWidth().clickable { on = !on; QuickPreview.setEnabled(ctx, on) }, verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "PDFs opened from WhatsApp, Gmail or a file manager show in a card over that app first",
                        Modifier.weight(1f).padding(end = 12.dp), style = MaterialTheme.typography.bodyMedium,
                    )
                    Switch(on, { on = it; QuickPreview.setEnabled(ctx, it) })
                }
                if (apps.isNotEmpty()) {
                    Spacer(Modifier.height(18.dp))
                    Text("Other apps on the card", style = MaterialTheme.typography.labelLarge)
                    Text("Each one you pick gets its own button next to Open in MockOpen.", style = MaterialTheme.typography.bodySmall, color = Palette.Subtle)
                    apps.forEach { (pkg, label) ->
                        val checked = pkg in pinned
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                pinned = if (checked) pinned - pkg else pinned + pkg; QuickPreview.setPinned(ctx, pinned)
                            },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(checked, { pinned = if (checked) pinned - pkg else pinned + pkg; QuickPreview.setPinned(ctx, pinned) })
                            Text(label)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
    )
}

private sealed interface Card {
    data object Loading : Card
    data class Locked(val wrong: Boolean) : Card
    data class Failed(val message: String) : Card
    data class Ready(val pages: List<PageRef>) : Card
}

/**
 * Quick Preview: a PDF another app hands to MockOpen opens in a card floating over that app, which stays
 * where it was behind it. The window is see-through and joins the other app's task; nothing draws over other
 * apps, so no special permission is needed. "Open in MockOpen" hands the file to the full app, which copies
 * it to Documents/MockOpen straight away, before the other app's permission to read it can run out.
 */
class QuickPreviewActivity : ComponentActivity() {
    private var card by mutableStateOf<Card>(Card.Loading)
    private var name by mutableStateOf("File")
    private var bytes by mutableStateOf(0L)
    /** What the file is; anything but a PDF is drawn as PDF pages first (see [PreviewPdf]). */
    private var kind by mutableStateOf(FileKind.Pdf)
    private var note by mutableStateOf<String?>(null)
    private var mime = "application/pdf"

    private var uri: Uri? = null
    private var password: String? = null
    private val dir by lazy { File(cacheDir, "preview").apply { mkdirs() } }
    /** The file as it came, password and all: what Share and Open with hand on. */
    private val original by lazy { File(dir, "original.pdf") }
    /** What the card draws from: the original, or a copy without its password. */
    private var shown: File? = null
    private var source: PdfSource? = null
    private val bitmaps = BitmapCache((Runtime.getRuntime().maxMemory() / 8).toInt())

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        uri = intent?.data
        if (uri == null) { finish(); return }
        if (!QuickPreview.enabled(this)) { openInApp(); return }
        PdfOps.init(this)
        blurBehind()
        setContent {
            FolioTheme {
                PreviewScreen(
                    card = card, name = name, bytes = bytes, source = source, kind = kind, note = note,
                    onClose = ::finish, onOpen = ::openInApp, onShare = ::share, onPrint = ::printIt,
                    onOpenWith = ::openWith, onUnlock = ::load,
                )
            }
        }
        load(null)
    }

    /** Android 12+ can blur the app behind a see-through window, if the phone allows it. */
    private fun blurBehind() {
        if (Build.VERSION.SDK_INT < 31) return
        val wm = getSystemService(WindowManager::class.java)
        if (!wm.isCrossWindowBlurEnabled) return
        window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
        window.attributes = window.attributes.apply { blurBehindRadius = 48 }
    }

    private fun load(pw: String?) {
        val u = uri ?: return
        card = Card.Loading
        lifecycleScope.launch {
            card = try {
                withContext(Dispatchers.IO) {
                    if (!original.exists()) {
                        val (n, size) = describe(u)
                        name = n; bytes = size
                        val tmp = File(dir, "incoming.pdf")
                        (contentResolver.openInputStream(u) ?: throw java.io.IOException("no stream")).use { i -> tmp.outputStream().use { i.copyTo(it) } }
                        tmp.renameTo(original)
                        if (bytes <= 0) bytes = original.length()
                    }
                    val type = intent?.type ?: runCatching { contentResolver.getType(u) }.getOrNull()
                    kind = FileKind.of(name, type).let { k ->
                        // a file the name doesn't place: a PDF if it starts like one, else text if it reads as text
                        if (k != FileKind.Other) k
                        else if (original.inputStream().use { i -> String(ByteArray(1024).let { b -> b.copyOf(maxOf(0, i.read(b))) }, Charsets.ISO_8859_1) }.contains("%PDF-")) FileKind.Pdf
                        else FileKind.Text
                    }
                    mime = type?.takeIf { it != "*/*" && it != "application/octet-stream" } ?: if (kind == FileKind.Pdf) "application/pdf" else "*/*"
                    if (kind != FileKind.Pdf) {
                        val preview = File(dir, "preview.pdf")
                        val made = PreviewPdf.make(kind, original, name, preview)
                        source?.close()
                        val s = PdfSource(1, preview, name, bitmaps)
                        source = s; shown = preview; note = made.note
                        return@withContext Card.Ready(s.refs())
                    }
                    val f = if (pw == null) original else File(dir, "unlocked.pdf").also { original.copyTo(it, true); PdfExtras.decrypt(it, pw) }
                    source?.close()
                    val s = PdfSource(1, f, name, bitmaps)
                    source = s; shown = f; password = pw
                    Card.Ready(s.refs())
                }
            } catch (e: SecurityException) {
                Card.Locked(wrong = false)
            } catch (e: InvalidPasswordException) {
                Card.Locked(wrong = true)
            } catch (e: PreviewPdf.CantShow) {
                Card.Failed(e.message ?: "MockOpen can't show this file.")
            } catch (e: OutOfMemoryError) {
                Card.Failed("This file is too big for a preview. Open it in MockOpen instead.")
            } catch (e: Exception) {
                when {
                    !original.exists() -> Card.Failed("MockOpen wasn't allowed to read that file.")
                    kind == FileKind.Pdf -> Card.Failed("That file isn't a PDF MockOpen can read.")
                    else -> Card.Failed("MockOpen couldn't read this file. It may be damaged.")
                }
            }
        }
    }

    private fun describe(u: Uri): Pair<String, Long> {
        var n = u.lastPathSegment?.substringAfterLast('/') ?: "PDF"
        var size = 0L
        runCatching {
            contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    c.getString(0)?.let { n = it }
                    if (!c.isNull(1)) size = c.getLong(1)
                }
            }
        }
        return n to size
    }

    /** The full viewer, in MockOpen's own task. It reads [uri] while the grant still holds and keeps a copy. */
    private fun openInApp() {
        val u = uri ?: return finish()
        val i = Intent(this, MainActivity::class.java)
            .setAction(Intent.ACTION_VIEW)
            .setDataAndType(u, mime)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        password?.let { i.putExtra(MainActivity.EXTRA_PASSWORD, it) }
        startActivity(i)
        finish()
    }

    /** A content URI for the file as it came, named as it was, for other apps. */
    private fun shareable(): Uri {
        val out = File(File(cacheDir, "share").apply { mkdirs() }, if (kind != FileKind.Pdf || name.endsWith(".pdf", true)) name else "$name.pdf")
        original.copyTo(out, true)
        return FileProvider.getUriForFile(this, "$packageName.files", out)
    }

    private fun share() {
        val send = Intent(Intent.ACTION_SEND).setType(mime)
            .putExtra(Intent.EXTRA_STREAM, shareable()).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        startActivity(Intent.createChooser(send, name))
    }

    private fun printIt() { shown?.let { print(this, name, it) } }

    /** [pkg] opens the file; null asks which app, leaving MockOpen out of the list. */
    private fun openWith(pkg: String?) {
        val view = Intent(Intent.ACTION_VIEW).setDataAndType(shareable(), mime)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try {
            if (pkg != null) startActivity(view.setPackage(pkg))
            else startActivity(Intent.createChooser(view, "Open with").putExtra(
                Intent.EXTRA_EXCLUDE_COMPONENTS,
                arrayOf(ComponentName(this, MainActivity::class.java), ComponentName(this, QuickPreviewActivity::class.java)),
            ))
            finish()
        } catch (e: ActivityNotFoundException) {
            card = Card.Failed("That app can't open this file.")
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        source?.close()
        bitmaps.clear()
        if (isFinishing) dir.deleteRecursively()
    }
}

private fun sizeText(b: Long): String = when {
    b >= 1_000_000 -> String.format(Locale.US, "%.1f MB", b / 1e6)
    b >= 1000 -> "${b / 1000} KB"
    b > 0 -> "$b bytes"
    else -> ""
}

@Composable
private fun PreviewScreen(
    card: Card, name: String, bytes: Long, source: PdfSource?, kind: FileKind, note: String?,
    onClose: () -> Unit, onOpen: () -> Unit, onShare: () -> Unit, onPrint: () -> Unit,
    onOpenWith: (String?) -> Unit, onUnlock: (String) -> Unit,
) {
    val ctx = LocalContext.current
    // the PDF apps pinned in Settings, for PDFs only
    val pinned = remember(kind) {
        if (kind != FileKind.Pdf) emptyList()
        else QuickPreview.pinned(ctx).let { want -> QuickPreview.pdfApps(ctx).filter { it.first in want } }
    }
    BoxWithConstraints(
        Modifier.fillMaxSize().background(Color(0x8C000000))
            .clickable(remember { MutableInteractionSource() }, null, onClick = onClose)
            .windowInsetsPadding(WindowInsets.safeDrawing),
        contentAlignment = Alignment.Center,
    ) {
        val cardW = minOf(maxWidth - 24.dp, 560.dp)
        Column(
            Modifier.width(cardW).heightIn(max = maxHeight * 0.88f)
                .clip(RoundedCornerShape(24.dp)).background(Palette.Card)
                .clickable(remember { MutableInteractionSource() }, null) {}, // taps on the card don't close it
        ) {
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 6.dp, top = 10.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(name, maxLines = 1, overflow = TextOverflow.MiddleEllipsis, fontSize = 17.sp, color = Palette.Heading)
                    val pages = (card as? Card.Ready)?.pages?.size
                    Text(
                        listOfNotNull(kind.badge.takeIf { kind != FileKind.Pdf }, pages?.let { plural(it, if (kind == FileKind.Slides) "slide" else "page") }, sizeText(bytes).ifEmpty { null }).joinToString(" · ").ifEmpty { "Quick Preview" },
                        style = MaterialTheme.typography.bodySmall, color = Palette.Subtle,
                    )
                }
                IconButton(onClick = onClose) { Icon(Icons.Outlined.Close, "Close") }
            }
            HorizontalDivider(color = Palette.Divider)
            Box(Modifier.weight(1f, fill = false).fillMaxWidth().heightIn(min = 160.dp), contentAlignment = Alignment.Center) {
                when (card) {
                    Card.Loading -> CircularProgressIndicator(Modifier.padding(40.dp).size(32.dp), strokeWidth = 3.dp)
                    is Card.Failed -> Text(card.message, Modifier.padding(28.dp), color = Palette.Subtle)
                    is Card.Locked -> Unlock(card.wrong, name, onUnlock)
                    is Card.Ready -> {
                        val px = with(LocalDensity.current) { (cardW - 32.dp).toPx() }
                        if (note != null) Text(
                            note, Modifier.align(Alignment.TopCenter).fillMaxWidth().background(Palette.Card).padding(horizontal = 20.dp, vertical = 6.dp).zIndex(1f),
                            style = MaterialTheme.typography.bodySmall, color = Palette.Subtle,
                        )
                        LazyColumn(
                            Modifier.fillMaxWidth().background(Palette.Background),
                            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp, top = if (note != null) 44.dp else 16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            itemsIndexed(card.pages, key = { _, p -> p.key }) { _, p -> PageView(page = p, source = source, displayWidthPx = px) }
                        }
                    }
                }
            }
            HorizontalDivider(color = Palette.Divider)
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = onOpen, modifier = Modifier.fillMaxWidth().height(48.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Palette.Lime, contentColor = Palette.OnLime),
                ) { Text("Open in MockOpen", fontSize = 16.sp) }
                val ready = card is Card.Ready
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(pinned, key = { it.first }) { (pkg, label) ->
                        OutlinedButton(onClick = { onOpenWith(pkg) }) { Text(label, maxLines = 1) }
                    }
                    item { QuietButton("Share", Icons.Outlined.Share, ready, onShare) }
                    item { QuietButton("Print", Icons.Outlined.Print, ready, onPrint) }
                    item { QuietButton("Open with", Icons.AutoMirrored.Outlined.OpenInNew, ready) { onOpenWith(null) } }
                }
            }
        }
    }
}

@Composable
private fun QuietButton(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, enabled: Boolean, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, enabled = enabled, contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)) {
        Icon(icon, null, Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text(label)
    }
}

@Composable
private fun Unlock(wrong: Boolean, name: String, onUnlock: (String) -> Unit) {
    var pw by remember { mutableStateOf("") }
    Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(if (wrong) "That password didn't open it. Try again." else "$name is protected with a password.", color = Palette.Subtle)
        OutlinedTextField(
            pw, { pw = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Password") },
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), isError = wrong,
        )
        TextButton(onClick = { onUnlock(pw) }, enabled = pw.isNotEmpty(), modifier = Modifier.align(Alignment.End)) { Text("Unlock") }
    }
}
