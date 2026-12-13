package app.folio

import android.app.Activity
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** An open presentation: the deck, how it draws, and which slide is shown. */
class SlidesDoc(val deck: Deck, uri: Uri?, val name: String) {
    var uri by mutableStateOf(uri)
    val render = SlideRender(deck)
    var current by mutableIntStateOf(0)
    var presenting by mutableStateOf(false)
    private val cache = object : android.util.LruCache<String, Bitmap>(64 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }

    /** Slide [i] as a bitmap [px] wide, drawn off the main thread and kept for a while. */
    suspend fun bitmap(i: Int, px: Int): Bitmap {
        val key = "$i@$px"
        cache.get(key)?.let { return it }
        return withContext(renderThread) { cache.get(key) ?: render.bitmap(deck.slides[i], px).also { cache.put(key, it) } }
    }

    fun search(q: String): List<Int> = if (q.isBlank()) emptyList() else deck.slides.indices.filter { i ->
        deck.slides[i].text.contains(q, true) || deck.slides[i].notes.contains(q, true)
    }

    companion object {
        @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
        private val renderThread = Dispatchers.Default.limitedParallelism(2)
    }
}

@Composable
private fun SlideImage(d: SlidesDoc, index: Int, px: Int, modifier: Modifier, label: String) {
    val bmp by produceState<Bitmap?>(null, index, px) { value = runCatching { d.bitmap(index, px) }.getOrNull() }
    Box(modifier.aspectRatio(d.deck.width / d.deck.height).background(Color(0xFF2A2E38)).semantics { contentDescription = label }) {
        bmp?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
    }
}

@Composable
fun SlidesScreen(vm: EditorVM, d: SlidesDoc) {
    if (d.presenting) { PresentMode(d); return }
    val ctx = LocalContext.current
    val slides = d.deck.slides
    val pager = rememberPagerState(d.current) { slides.size }
    val strip = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var menu by remember { mutableStateOf(false) }
    var finding by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var hit by remember { mutableIntStateOf(0) }
    val hits = remember(query, finding) { if (finding) d.search(query) else emptyList() }
    LaunchedEffect(pager.currentPage) {
        d.current = pager.currentPage
        if (strip.layoutInfo.visibleItemsInfo.none { it.index == pager.currentPage && it.offset >= 0 && it.offset + it.size <= strip.layoutInfo.viewportEndOffset })
            strip.animateScrollToItem((pager.currentPage - 1).coerceAtLeast(0))
    }
    fun go(i: Int) { scope.launch { pager.animateScrollToPage(i) } }
    fun jump(k: Int) { if (hits.isEmpty()) return; hit = (k + hits.size) % hits.size; go(hits[hit]) }
    BackHandler { if (finding) finding = false else vm.closeText() }

    Column(Modifier.fillMaxSize().background(Palette.Background).windowInsetsPadding(WindowInsets.safeDrawing)) {
        TopBar(d.name, { vm.closeText() }, chip = FileKind.Slides.badge, small = true) {
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Outlined.MoreVert, "More", tint = Palette.Heading) }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem({ Text("Find") }, { menu = false; finding = true })
                    d.uri?.let { u -> DropdownMenuItem({ Text("Open with") }, { menu = false; sendFile(ctx, u, d.name, openWith = true) }) }
                }
            }
        }
        if (finding) FindPanel(query, { query = it; hit = 0; d.search(it).firstOrNull()?.let(::go) }, null, {}, hits.size, hit, { jump(hit - 1) }, { jump(hit + 1) }, null) { finding = false }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val px = with(LocalDensity.current) { maxWidth.roundToPx() }.coerceAtMost(1600)
            HorizontalPager(pager, Modifier.fillMaxWidth(), key = { it }) { i ->
                SlideImage(d, i, px, Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp).clip(RoundedCornerShape(6.dp)), "Slide ${i + 1}")
            }
        }
        val s = slides[pager.currentPage]
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Slide ${pager.currentPage + 1} of ${slides.size}", color = Palette.Heading, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            if (s.hidden) Text("  Hidden in the show", color = Palette.Subtle, fontSize = 14.sp)
        }
        Column(
            Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp).clip(RoundedCornerShape(14.dp))
                .background(Palette.Card).verticalScroll(rememberScrollState()).padding(16.dp),
        ) {
            Text("Speaker notes", color = Palette.Subtle, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            Text(s.notes.ifEmpty { "This slide has no speaker notes." }, color = if (s.notes.isEmpty()) Palette.Subtle else Palette.Heading, fontSize = 16.sp, lineHeight = 23.sp)
        }
        val thumbPx = with(LocalDensity.current) { 112.dp.roundToPx() }
        LazyRow(state = strip, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp)) {
            itemsIndexed(slides, key = { i, _ -> i }) { i, sl ->
                val on = i == pager.currentPage
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.clickable(onClickLabel = "Go to slide ${i + 1}") { go(i) }) {
                    SlideImage(
                        d, i, thumbPx,
                        Modifier.width(112.dp).clip(RoundedCornerShape(6.dp)).border(if (on) 2.dp else 1.dp, if (on) Palette.Lime else Line, RoundedCornerShape(6.dp)),
                        "Slide ${i + 1} thumbnail",
                    )
                    Text("${i + 1}" + if (sl.hidden) " (hidden)" else "", color = if (on) Palette.Lime else Palette.Subtle, fontSize = 12.sp, modifier = Modifier.padding(top = 3.dp))
                }
            }
        }
        ActionBar("Present", { d.current = pager.currentPage; d.presenting = true }) {
            d.uri?.let { u -> BarAction("Share") { sendFile(ctx, u, d.name, openWith = false) } }
            BarAction("Export") { vm.textToPdf() }
        }
    }
}

/** Full screen, sideways, one slide at a time. Tap the right side or swipe to go on; Back ends the show. */
@Composable
private fun PresentMode(d: SlidesDoc) {
    val view = LocalView.current
    val activity = LocalContext.current as? Activity
    val shown = remember { d.deck.slides.indices.filter { !d.deck.slides[it].hidden }.ifEmpty { d.deck.slides.indices.toList() } }
    val start = shown.indexOfFirst { it >= d.current }.coerceAtLeast(0)
    val pager = rememberPagerState(start) { shown.size }
    val scope = rememberCoroutineScope()
    var ended by rememberSaveable { mutableStateOf(false) }
    DisposableEffect(Unit) {
        val before = activity?.requestedOrientation
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        val controller = activity?.window?.let { WindowCompat.getInsetsController(it, view) }
        controller?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller?.hide(WindowInsetsCompat.Type.systemBars())
        view.keepScreenOn = true
        onDispose {
            controller?.show(WindowInsetsCompat.Type.systemBars())
            activity?.requestedOrientation = before ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            view.keepScreenOn = false
        }
    }
    fun stop() { d.current = shown.getOrElse(pager.currentPage) { 0 }; d.presenting = false }
    BackHandler { stop() }
    BoxWithConstraints(
        Modifier.fillMaxSize().background(Color.Black).pointerInput(Unit) {
            detectTapGestures { o ->
                scope.launch {
                    if (ended) { if (o.x < size.width / 3) ended = false else stop(); return@launch }
                    if (o.x < size.width / 3) { if (pager.currentPage > 0) pager.animateScrollToPage(pager.currentPage - 1) }
                    else if (pager.currentPage < shown.size - 1) pager.animateScrollToPage(pager.currentPage + 1) else ended = true
                }
            }
        },
        contentAlignment = Alignment.Center,
    ) {
        val px = with(LocalDensity.current) { maxWidth.roundToPx() }.coerceAtMost(2400)
        if (ended) Text("End of the show. Tap to close.", color = Color(0xFFB0B4BE), fontSize = 18.sp)
        else HorizontalPager(pager, Modifier.fillMaxSize(), key = { shown[it] }) { i ->
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                SlideImage(d, shown[i], px, Modifier, "Slide ${shown[i] + 1}")
            }
        }
        if (!ended) Text(
            "${pager.currentPage + 1} / ${shown.size}", color = Color(0x88FFFFFF), fontSize = 13.sp,
            modifier = Modifier.align(Alignment.BottomEnd).padding(12.dp),
        )
    }
}
