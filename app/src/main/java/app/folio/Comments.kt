package app.folio

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Build
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.io.File
import java.text.DateFormat
import java.util.Date

/** Records one voice clip at a time as AAC in an .m4a file. */
class VoiceRecorder(private val ctx: Context) {
    private var rec: MediaRecorder? = null
    private var started = 0L
    var file: File? = null; private set
    val recording: Boolean get() = rec != null

    /** Starts recording into [f]; false if the microphone couldn't be opened. */
    fun start(f: File): Boolean {
        stop()
        return runCatching {
            @Suppress("DEPRECATION")
            val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(ctx) else MediaRecorder()
            r.setAudioSource(MediaRecorder.AudioSource.MIC)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setAudioChannels(1)
            r.setAudioSamplingRate(32000)
            r.setAudioEncodingBitRate(48000)
            r.setOutputFile(f.absolutePath)
            r.prepare()
            r.start()
            rec = r; file = f; started = SystemClock.elapsedRealtime()
            true
        }.getOrElse { f.delete(); false }
    }

    /** Stops; the length in milliseconds, or 0 if nothing usable was recorded (the file is then deleted). */
    fun stop(): Int {
        val r = rec ?: return 0
        rec = null
        val ms = (SystemClock.elapsedRealtime() - started).toInt()
        val ok = runCatching { r.stop() }.isSuccess
        r.release()
        if (!ok || ms < 400) { file?.delete(); file = null; return 0 }
        return ms
    }

    fun elapsed(): Int = if (rec == null) 0 else (SystemClock.elapsedRealtime() - started).toInt()
}

/** A play / stop button for a voice clip, with its length. */
@Composable
fun VoiceClip(path: String, ms: Int, onRemove: (() -> Unit)? = null) {
    var player by remember { mutableStateOf<MediaPlayer?>(null) }
    DisposableEffect(path) { onDispose { player?.release(); player = null } }
    Row(
        Modifier.clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.secondaryContainer)
            .clickable {
                val p = player
                if (p != null) { p.release(); player = null }
                else player = runCatching {
                    MediaPlayer().apply {
                        setDataSource(path); prepare(); start()
                        setOnCompletionListener { it.release(); player = null }
                    }
                }.getOrNull()
            }
            .padding(start = 8.dp, end = if (onRemove == null) 14.dp else 4.dp, top = 4.dp, bottom = 4.dp)
            .semantics { contentDescription = if (player != null) "Stop voice comment" else "Play voice comment" },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(if (player != null) Icons.Outlined.Stop else Icons.Outlined.PlayArrow, null, Modifier.size(20.dp))
        Spacer(Modifier.width(4.dp))
        Text("Voice · ${PdfAnnots.clock(ms)}", fontSize = 14.sp)
        if (onRemove != null) IconButton(onClick = onRemove, modifier = Modifier.size(28.dp)) {
            Icon(Icons.Outlined.Close, "Remove the voice clip", Modifier.size(16.dp))
        }
    }
}

private fun whenText(t: Long): String =
    if (t <= 0) "" else DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(t))

/**
 * A comment's thread, or a new comment when [comment] is null. [onSave] gets the comment as it should be
 * now (with an answer added, or new); [onDelete] removes the whole thread.
 */
@Composable
fun CommentDialog(
    comment: Comment?,
    name: String,
    newVoiceFile: () -> File,
    onName: (String) -> Unit,
    onSave: (Comment) -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
    newAt: Pt = Pt(0f, 0f),
    color: Int = PdfAnnots.COMMENT_COLOR,
) {
    val ctx = LocalContext.current
    var text by remember { mutableStateOf("") }
    var who by remember { mutableStateOf(name) }
    var clip by remember { mutableStateOf<Pair<String, Int>?>(null) }
    val recorder = remember { VoiceRecorder(ctx) }
    var recording by remember { mutableStateOf(false) }
    var elapsed by remember { mutableIntStateOf(0) }
    var thread by remember { mutableStateOf(comment) }
    var refused by remember { mutableStateOf(false) }
    var tick by remember { mutableLongStateOf(0L) }
    DisposableEffect(Unit) { onDispose { if (recorder.recording) recorder.stop().let { recorder.file?.delete() } } }

    fun startRec() {
        if (!recorder.start(newVoiceFile())) { refused = true; return }
        recording = true
    }
    fun stopRec() {
        val f = recorder.file
        val ms = recorder.stop()
        recording = false
        clip = if (ms > 0 && f != null) f.absolutePath to ms else null
    }
    val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) startRec() else refused = true }
    LaunchedEffect(recording) {
        while (recording) {
            elapsed = recorder.elapsed()
            if (elapsed >= MAX_CLIP_MS) stopRec()
            delay(200)
            tick++
        }
    }

    fun send(): Comment? {
        if (recording) stopRec()
        val words = text.trim()
        val c = clip
        if (words.isEmpty() && c == null) return null
        if (who.trim() != name) onName(who.trim())
        val now = System.currentTimeMillis()
        val t = thread
        return if (t == null) Comment(Ids.next(), newAt, color, who.trim(), words, now, audio = c?.first, audioMs = c?.second ?: 0)
        else t.copy(replies = t.replies + Reply(Ids.next(), who.trim(), words, now, c?.first, c?.second ?: 0))
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (comment == null) "Add a comment" else "Comment") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                thread?.let { t ->
                    Said(t.author, t.time, t.text, t.audio, t.audioMs)
                    for (r in t.replies) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        Said(r.author, r.time, r.text, r.audio, r.audioMs, onDelete = {
                            thread = t.copy(replies = t.replies - r)
                        })
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
                if (name.isBlank()) OutlinedTextField(
                    who, { who = it }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text("Your name") }, supportingText = { Text("Shown with your comments. You can change it in Settings.") },
                )
                OutlinedTextField(
                    text, { text = it }, Modifier.fillMaxWidth().heightIn(min = 80.dp),
                    placeholder = { Text(if (thread == null) "Write a comment" else "Write an answer") },
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val c = clip
                    when {
                        recording -> {
                            Box(Modifier.size(10.dp).clip(CircleShape).background(Color(0xFFE53935)))
                            Spacer(Modifier.width(8.dp))
                            Text("Recording ${PdfAnnots.clock(elapsed)}", Modifier.weight(1f))
                            TextButton(onClick = { stopRec() }) { Text("Stop") }
                        }
                        c != null -> {
                            VoiceClip(c.first, c.second) { File(c.first).delete(); clip = null }
                            Spacer(Modifier.weight(1f))
                        }
                        else -> {
                            TextButton(onClick = {
                                if (ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) startRec()
                                else askMic.launch(Manifest.permission.RECORD_AUDIO)
                            }) {
                                Icon(Icons.Outlined.Mic, null, Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Record voice")
                            }
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }
                if (refused) Text(
                    "MockOpen can't use the microphone. You can allow it in the phone's settings for MockOpen.",
                    color = MaterialTheme.colorScheme.error, fontSize = 13.sp,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val next = send()
                when {
                    next != null -> onSave(next)
                    thread != comment && thread != null -> onSave(thread!!)
                    else -> onDismiss()
                }
            }) { Text(if (comment == null) "Add" else if (text.isBlank() && clip == null && !recording) "Done" else "Answer") }
        },
        dismissButton = {
            Row {
                if (comment != null) TextButton(onClick = onDelete) { Text("Delete") }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
    )
}

/** Five minutes is plenty for a comment, and about 1.8 MB. */
private const val MAX_CLIP_MS = 5 * 60 * 1000

@Composable
private fun Said(author: String, time: Long, text: String, audio: String?, ms: Int, onDelete: (() -> Unit)? = null) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(author.ifBlank { "No name" }, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            Spacer(Modifier.width(8.dp))
            Text(whenText(time), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp, modifier = Modifier.weight(1f))
            if (onDelete != null) IconButton(onClick = onDelete, modifier = Modifier.size(28.dp)) {
                Icon(Icons.Outlined.Close, "Delete this answer", Modifier.size(16.dp))
            }
        }
        if (text.isNotBlank()) Text(text, fontSize = 15.sp)
        if (audio != null && File(audio).exists()) VoiceClip(audio, ms)
    }
}

/** Every comment in the document, page by page. Tapping one opens it. */
@Composable
fun CommentsListDialog(pages: List<PageRef>, onOpen: (PageRef, Comment) -> Unit, onDismiss: () -> Unit) {
    val all = pages.flatMapIndexed { i, p -> p.annots.filterIsInstance<Comment>().map { Triple(i, p, it) } }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (all.isEmpty()) "No comments" else plural(all.size, "comment")) },
        text = {
            if (all.isEmpty()) Text("Pick Comment in the tools and tap the page to add one.")
            else LazyColumn(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                items(all, key = { it.third.id }) { (i, p, c) ->
                    Column(
                        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).clickable { onOpen(p, c) }.padding(vertical = 8.dp, horizontal = 4.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(10.dp).clip(CircleShape).background(Color(c.color)))
                            Spacer(Modifier.width(8.dp))
                            Text("Page ${i + 1} · ${c.author.ifBlank { "No name" }}", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, modifier = Modifier.weight(1f))
                            if (c.replies.isNotEmpty()) Text(plural(c.replies.size, "answer"), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text(
                            c.text.ifBlank { if (c.audio != null) "Voice comment" else "" },
                            maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 14.sp,
                            modifier = Modifier.padding(start = 18.dp),
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}
