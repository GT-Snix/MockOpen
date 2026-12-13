package app.folio

import org.w3c.dom.Element
import java.io.IOException
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/*
 * PowerPoint (.pptx) decks read into positioned shapes, in points. A slide's look comes from three
 * layers: the slide master, the layout and the slide itself, plus the theme's colours and fonts.
 * Placeholders (title, body) take their position and text styles from the same placeholder on the
 * layout and master. Reading resolves all of that, so drawing (SlideRender.kt) is simple.
 */

/** A colour as 0xAARRGGBB. */
typealias Argb = Int

sealed interface SFill {
    data class Solid(val color: Argb) : SFill
    /** A linear gradient from [from] to [to], at [angle] degrees. */
    data class Gradient(val from: Argb, val to: Argb, val angle: Float, val radial: Boolean = false) : SFill
    data class Picture(val path: String) : SFill
}

data class SLine(val color: Argb, val width: Float, val dashed: Boolean = false)

data class SRun(
    val text: String, val size: Float, val bold: Boolean = false, val italic: Boolean = false,
    val underline: Boolean = false, val strike: Boolean = false, val color: Argb = 0xFF000000.toInt(),
    val font: String? = null, val baseline: Int = 0,
)

data class SPara(
    val runs: List<SRun>, val align: String = "l", val marL: Float = 0f, val indent: Float = 0f,
    val bullet: String? = null, val bulletColor: Argb? = null, val bulletScale: Float = 1f,
    val lineSpacing: Float = 1f, val spaceBefore: Float = 0f, val spaceAfter: Float = 0f,
    /** Size of an empty paragraph's line. */
    val emptySize: Float = 18f,
) {
    val text: String get() = runs.joinToString("") { it.text }
}

data class SText(
    val paras: List<SPara>, val anchor: String = "t", val insets: FloatArray = floatArrayOf(7.2f, 3.6f, 7.2f, 3.6f),
    val wrap: Boolean = true, val scale: Float = 1f, val shrink: Boolean = false, val vertical: Boolean = false,
)

/** A point in a custom shape, in the path's own units. */
sealed interface PathOp {
    data class Move(val x: Float, val y: Float) : PathOp
    data class Line(val x: Float, val y: Float) : PathOp
    data class Cubic(val x1: Float, val y1: Float, val x2: Float, val y2: Float, val x: Float, val y: Float) : PathOp
    data class Quad(val x1: Float, val y1: Float, val x: Float, val y: Float) : PathOp
    data class Arc(val wr: Float, val hr: Float, val start: Float, val sweep: Float) : PathOp
    data object Close : PathOp
}
data class CustomPath(val w: Float, val h: Float, val ops: List<PathOp>, val filled: Boolean, val stroked: Boolean)

/** Where a shape sits, in points, with its rotation in degrees. */
data class Frame(val x: Float, val y: Float, val w: Float, val h: Float, val rot: Float = 0f, val flipH: Boolean = false, val flipV: Boolean = false)

sealed interface SShape {
    val frame: Frame
    data class Box(
        override val frame: Frame, val geom: String, val adj: Map<String, Float>, val custom: List<CustomPath>?,
        val fill: SFill?, val line: SLine?, val text: SText?, val arrowEnd: Boolean = false,
    ) : SShape
    data class Pic(override val frame: Frame, val path: String, val crop: FloatArray?, val line: SLine?) : SShape
    data class Table(override val frame: Frame, val cols: List<Float>, val rows: List<TRow>) : SShape
    data class Chart(override val frame: Frame, val chart: ChartData?) : SShape
}

data class TCell(val text: SText, val fill: Argb?, val span: Int = 1, val rowSpan: Int = 1, val merged: Boolean = false)
data class TRow(val h: Float, val cells: List<TCell>)

/** A chart's cached numbers, enough to draw simple bars, lines or a pie. */
data class ChartData(val kind: String, val categories: List<String>, val series: List<Pair<String, List<Double>>>, val colors: List<Argb>, val title: String?)

class Slide(val number: Int, val path: String, val background: SFill?, val shapes: List<SShape>, val notes: String, val hidden: Boolean) {
    /** All the slide's text, for Find. */
    val text: String by lazy {
        buildString {
            fun add(t: SText?) { t?.paras?.forEach { append(it.text).append('\n') } }
            for (s in shapes) when (s) {
                is SShape.Box -> add(s.text)
                is SShape.Table -> s.rows.forEach { r -> r.cells.forEach { add(it.text) } }
                else -> {}
            }
        }
    }
}

class Deck(val pkg: DocxPackage, val width: Float, val height: Float, val slides: List<Slide>)

object PptxReader {
    private const val EMU = 12700f // per point

    private fun local(e: Element) = e.tagName.substringAfter(':')
    private fun Element.all(name: String) = kids().filter { local(it) == name }
    private fun Element.one(name: String) = kids().firstOrNull { local(it) == name }
    private fun Element.path(vararg names: String): Element? { var e: Element? = this; for (n in names) e = e?.one(n); return e }
    /** An attribute by its local name ("embed" finds r:embed whatever the prefix). */
    private fun Element.relAttr(name: String): String? {
        val a = attributes
        for (i in 0 until a.length) { val n = a.item(i).nodeName; if (n.endsWith(":$name") && !n.startsWith("xmlns")) return a.item(i).nodeValue }
        return null
    }
    private fun Element.num(name: String): Float? = getAttribute(name).ifEmpty { null }?.toFloatOrNull()

    private fun rels(pkg: DocxPackage, path: String): Map<String, Pair<String, String>> {
        val dir = path.substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" }
        val bytes = pkg.read("${dir}_rels/${path.substringAfterLast('/')}.rels") ?: return emptyMap()
        return Xml.parse(bytes).documentElement.kids().associate {
            it.getAttribute("Id") to (it.getAttribute("Type").substringAfterLast('/') to
                if (it.getAttribute("TargetMode") == "External") "" else DocxReader.resolve(dir, it.getAttribute("Target")))
        }
    }

    private fun xml(pkg: DocxPackage, path: String): Element? = pkg.read(path)?.let { runCatching { Xml.parse(it).documentElement }.getOrNull() }

    // ------------------------------------------------------------------ the theme

    private class Theme(val colors: Map<String, Argb>, val major: String?, val minor: String?, val fmt: Element? = null, val layer: Layer? = null)

    private fun theme(pkg: DocxPackage, path: String?): Theme {
        val e = path?.let { xml(pkg, it) }
        val scheme = e?.path("themeElements", "clrScheme")
        val colors = HashMap<String, Argb>()
        scheme?.kids()?.forEach { c ->
            val v = c.kids().firstOrNull() ?: return@forEach
            val hex = when (local(v)) { "srgbClr" -> v.getAttribute("val"); "sysClr" -> v.getAttribute("lastClr").ifEmpty { if (v.getAttribute("val") == "window") "FFFFFF" else "000000" }; else -> null }
            hex?.toLongOrNull(16)?.let { colors[local(c)] = (0xFF000000 or it).toInt() }
        }
        val fonts = e?.path("themeElements", "fontScheme")
        return Theme(
            colors, fonts?.path("majorFont", "latin")?.getAttribute("typeface"), fonts?.path("minorFont", "latin")?.getAttribute("typeface"),
            e?.path("themeElements", "fmtScheme"), if (e != null && path != null) Layer(path, e, rels(pkg, path)) else null,
        )
    }

    // ------------------------------------------------------------------ one layer (master, layout or slide)

    private class Layer(val path: String, val root: Element, val rels: Map<String, Pair<String, String>>) {
        val tree: Element? get() = root.kids().firstOrNull { it.tagName.endsWith("cSld") }?.kids()?.firstOrNull { it.tagName.endsWith("spTree") }
        val background: Element? get() = root.kids().firstOrNull { it.tagName.endsWith("cSld") }?.kids()?.firstOrNull { it.tagName.endsWith(":bg") || it.tagName == "bg" }
        val showMaster: Boolean get() = root.getAttribute("showMasterSp") != "0"
    }

    /** What reading a slide needs: its layout, master, the theme and the colour names it maps. */
    private class Ctx(
        val pkg: DocxPackage, val theme: Theme, val clrMap: Map<String, String>, val master: Layer, val layout: Layer?,
        val defaultText: Element?, val slideNumber: Int,
    ) {
        val images = HashMap<String, String>()
    }

    fun read(pkg: DocxPackage): Deck {
        val root = pkg.read("_rels/.rels")?.let { Xml.parse(it).documentElement.kids() }.orEmpty()
        val presPath = root.firstOrNull { it.getAttribute("Type").endsWith("/officeDocument") }?.getAttribute("Target")?.let { DocxReader.resolve("", it) } ?: "ppt/presentation.xml"
        val pres = xml(pkg, presPath) ?: throw IOException("This isn't a PowerPoint file MockOpen can read")
        val presRels = rels(pkg, presPath)
        val size = pres.one("sldSz")
        val width = (size?.num("cx") ?: 9144000f) / EMU
        val height = (size?.num("cy") ?: 6858000f) / EMU
        val ids = pres.one("sldIdLst")?.all("sldId").orEmpty()
        if (ids.size > 1000) throw IOException("This presentation has too many slides for MockOpen")
        val masters = HashMap<String, Pair<Layer, Theme>>()
        val slides = ids.mapIndexedNotNull { i, id ->
            val path = presRels[id.relAttr("id")]?.second ?: return@mapIndexedNotNull null
            val sx = xml(pkg, path) ?: return@mapIndexedNotNull null
            val sRels = rels(pkg, path)
            val slide = Layer(path, sx, sRels)
            val layoutPath = sRels.values.firstOrNull { it.first == "slideLayout" }?.second
            val layout = layoutPath?.let { p -> xml(pkg, p)?.let { Layer(p, it, rels(pkg, p)) } }
            val masterPath = layout?.rels?.values?.firstOrNull { it.first == "slideMaster" }?.second
                ?: presRels.values.firstOrNull { it.first == "slideMaster" }?.second
            val (master, theme) = masterPath?.let { mp ->
                masters.getOrPut(mp) {
                    val m = Layer(mp, xml(pkg, mp) ?: return@mapIndexedNotNull null, rels(pkg, mp))
                    m to theme(pkg, m.rels.values.firstOrNull { it.first == "theme" }?.second)
                }
            } ?: return@mapIndexedNotNull null
            val clrMap = HashMap<String, String>()
            master.root.one("clrMap")?.let { cm -> val a = cm.attributes; for (k in 0 until a.length) clrMap[a.item(k).nodeName] = a.item(k).nodeValue }
            sx.path("clrMapOvr", "overrideClrMapping")?.let { cm -> val a = cm.attributes; for (k in 0 until a.length) clrMap[a.item(k).nodeName] = a.item(k).nodeValue }
            val ctx = Ctx(pkg, theme, clrMap, master, layout, pres.one("defaultTextStyle"), i + 1)
            readSlide(ctx, slide, i + 1)
        }
        if (slides.isEmpty()) throw IOException("This presentation has no slides MockOpen can show")
        return Deck(pkg, width, height, slides)
    }

    private fun readSlide(ctx: Ctx, slide: Layer, number: Int): Slide {
        val shapes = ArrayList<SShape>()
        val showMaster = slide.showMaster && ctx.layout?.showMaster != false
        if (showMaster) ctx.master.tree?.let { shapes += tree(ctx, ctx.master, it, Group.NONE, decorationsOnly = true) }
        ctx.layout?.tree?.let { shapes += tree(ctx, ctx.layout, it, Group.NONE, decorationsOnly = true) }
        slide.tree?.let { shapes += tree(ctx, slide, it, Group.NONE, decorationsOnly = false) }
        val bg = listOfNotNull(slide, ctx.layout, ctx.master).firstNotNullOfOrNull { l -> l.background?.let { background(ctx, l, it) } }
        val notes = slide.rels.values.firstOrNull { it.first == "notesSlide" }?.second?.let { xml(ctx.pkg, it) }?.let { n ->
            n.kids().firstOrNull { it.tagName.endsWith("cSld") }?.kids()?.firstOrNull { it.tagName.endsWith("spTree") }?.let { t ->
                allShapes(t).filter { sp -> ph(sp)?.getAttribute("type") == "body" }.joinToString("\n\n") { sp ->
                    sp.one("txBody")?.all("p")?.joinToString("\n") { p -> paraText(p, number) }.orEmpty().trim()
                }
            }
        }.orEmpty().trim()
        return Slide(number, slide.path, bg, shapes, notes, slide.root.getAttribute("show") == "0")
    }

    private fun allShapes(tree: Element): List<Element> = tree.kids().flatMap { if (local(it) == "grpSp") allShapes(it) else listOf(it) }

    private fun paraText(p: Element, number: Int): String = p.kids().joinToString("") { r ->
        when (local(r)) {
            "r" -> r.one("t")?.textContent.orEmpty()
            "fld" -> if (r.getAttribute("type") == "slidenum") "$number" else r.one("t")?.textContent.orEmpty()
            "br" -> "\n"
            else -> ""
        }
    }

    // ------------------------------------------------------------------ colours

    private fun color(ctx: Ctx, holder: Element?, phColor: Argb? = null): Argb? {
        val c = holder?.kids()?.firstOrNull { local(it) in setOf("srgbClr", "schemeClr", "sysClr", "prstClr", "scrgbClr", "hslClr") } ?: return null
        var argb: Int = when (local(c)) {
            "srgbClr" -> c.getAttribute("val").toLongOrNull(16)?.let { (0xFF000000 or it).toInt() } ?: return null
            "sysClr" -> (c.getAttribute("lastClr").ifEmpty { "000000" }.toLongOrNull(16) ?: 0L).let { (0xFF000000 or it).toInt() }
            "schemeClr" -> {
                val name = c.getAttribute("val")
                if (name == "phClr") phColor ?: 0xFF000000.toInt()
                else {
                    val mapped = ctx.clrMap[name] ?: when (name) { "tx1" -> "dk1"; "bg1" -> "lt1"; "tx2" -> "dk2"; "bg2" -> "lt2"; else -> name }
                    ctx.theme.colors[mapped] ?: ctx.theme.colors[name] ?: 0xFF000000.toInt()
                }
            }
            "prstClr" -> PRESET[c.getAttribute("val")] ?: 0xFF000000.toInt()
            "scrgbClr" -> {
                fun ch(n: String) = ((c.num(n) ?: 0f) / 100000f * 255).roundToInt().coerceIn(0, 255)
                (0xFF shl 24) or (ch("r") shl 16) or (ch("g") shl 8) or ch("b")
            }
            else -> return null
        }
        for (m in c.kids()) {
            val v = (m.num("val") ?: continue) / 100000f
            argb = when (local(m)) {
                "lumMod" -> hsl(argb) { h, s, l -> Triple(h, s, l * v) }
                "lumOff" -> hsl(argb) { h, s, l -> Triple(h, s, (l + v).coerceIn(0f, 1f)) }
                "tint" -> mapRgb(argb) { x -> (x + (255 - x) * (1 - v)).roundToInt() }
                "shade" -> mapRgb(argb) { x -> (x * v).roundToInt() }
                "alpha" -> (argb and 0xFFFFFF) or ((v * 255).roundToInt().coerceIn(0, 255) shl 24)
                "satMod" -> hsl(argb) { h, s, l -> Triple(h, (s * v).coerceIn(0f, 1f), l) }
                else -> argb
            }
        }
        return argb
    }

    private val PRESET = mapOf(
        "black" to 0xFF000000.toInt(), "white" to 0xFFFFFFFF.toInt(), "red" to 0xFFFF0000.toInt(), "green" to 0xFF008000.toInt(),
        "blue" to 0xFF0000FF.toInt(), "yellow" to 0xFFFFFF00.toInt(), "gray" to 0xFF808080.toInt(), "grey" to 0xFF808080.toInt(),
        "orange" to 0xFFFFA500.toInt(), "purple" to 0xFF800080.toInt(), "darkGray" to 0xFFA9A9A9.toInt(), "lightGray" to 0xFFD3D3D3.toInt(),
    )

    private fun mapRgb(c: Int, f: (Int) -> Int): Int =
        (c and 0xFF000000.toInt()) or (f((c shr 16) and 255).coerceIn(0, 255) shl 16) or (f((c shr 8) and 255).coerceIn(0, 255) shl 8) or f(c and 255).coerceIn(0, 255)

    private fun hsl(c: Int, f: (Float, Float, Float) -> Triple<Float, Float, Float>): Int {
        val r = ((c shr 16) and 255) / 255f; val g = ((c shr 8) and 255) / 255f; val b = (c and 255) / 255f
        val mx = max(r, max(g, b)); val mn = min(r, min(g, b)); val l = (mx + mn) / 2
        var h = 0f; var s = 0f
        if (mx != mn) {
            val d = mx - mn
            s = if (l > 0.5f) d / (2 - mx - mn) else d / (mx + mn)
            h = when (mx) { r -> (g - b) / d + (if (g < b) 6 else 0); g -> (b - r) / d + 2; else -> (r - g) / d + 4 } / 6
        }
        val (h2, s2, l2) = f(h, s, l)
        fun hue(p: Float, q: Float, t0: Float): Float { var t = t0; if (t < 0) t += 1; if (t > 1) t -= 1
            return when { t < 1f / 6 -> p + (q - p) * 6 * t; t < 0.5f -> q; t < 2f / 3 -> p + (q - p) * (2f / 3 - t) * 6; else -> p } }
        val (rr, gg, bb) = if (s2 == 0f) Triple(l2, l2, l2) else {
            val q = if (l2 < 0.5f) l2 * (1 + s2) else l2 + s2 - l2 * s2; val p = 2 * l2 - q
            Triple(hue(p, q, h2 + 1f / 3), hue(p, q, h2), hue(p, q, h2 - 1f / 3))
        }
        return (c and 0xFF000000.toInt()) or ((rr * 255).roundToInt().coerceIn(0, 255) shl 16) or ((gg * 255).roundToInt().coerceIn(0, 255) shl 8) or (bb * 255).roundToInt().coerceIn(0, 255)
    }

    // ------------------------------------------------------------------ fills and lines

    /** A fill from an element holding one (spPr, bgPr, tcPr). Null: none said. NO_FILL: explicitly none. */
    private fun fill(ctx: Ctx, layer: Layer, holder: Element?, phColor: Argb? = null): SFill? {
        holder ?: return null
        for (k in holder.kids()) if (local(k) in FILLS) return fillOf(ctx, layer, k, phColor)
        return null
    }

    private val FILLS = setOf("noFill", "solidFill", "gradFill", "blipFill", "pattFill")

    /** The theme's fill style [idx] (fillRef 1-3, bgRef 1001-1003), in the colour [ref] names. */
    private fun themeFill(ctx: Ctx, ref: Element, background: Boolean): SFill? {
        val idx = (ref.num("idx") ?: 0f).toInt()
        val list = ctx.theme.fmt?.one(if (background) "bgFillStyleLst" else "fillStyleLst")?.kids()?.filter { local(it) in FILLS }
        val i = if (background) idx - 1001 else idx - 1
        val el = list?.getOrNull(i)
        val c = color(ctx, ref)
        if (el == null || ctx.theme.layer == null) return c?.let { SFill.Solid(it) }
        return fillOf(ctx, ctx.theme.layer, el, c) ?: c?.let { SFill.Solid(it) }
    }

    private fun fillOf(ctx: Ctx, layer: Layer, k: Element, phColor: Argb?): SFill? {
        when (local(k)) {
            "noFill" -> return NO_FILL
            "solidFill" -> return color(ctx, k, phColor)?.let { SFill.Solid(it) }
            "gradFill" -> {
                val stops = k.one("gsLst")?.all("gs").orEmpty().sortedBy { it.num("pos") ?: 0f }.mapNotNull { color(ctx, it, phColor) }
                if (stops.isEmpty()) return null
                val radial = k.one("path")?.getAttribute("path").let { it == "circle" || it == "shape" || it == "rect" }
                return SFill.Gradient(stops.first(), stops.last(), (k.one("lin")?.num("ang") ?: 5400000f) / 60000f, radial)
            }
            "blipFill" -> {
                val id = k.one("blip")?.relAttr("embed") ?: return null
                return layer.rels[id]?.second?.takeIf { it.isNotEmpty() }?.let { SFill.Picture(it) }
            }
            "pattFill" -> return color(ctx, k.one("fgClr"), phColor)?.let { SFill.Solid(it) }
        }
        return null
    }

    private val NO_FILL = SFill.Solid(0)

    private fun line(ctx: Ctx, ln: Element?, styleColor: Argb?): SLine? {
        if (ln == null) return styleColor?.let { SLine(it, 0.75f) }
        if (ln.one("noFill") != null) return null
        val w = (ln.num("w") ?: 9525f) / EMU
        val c = ln.one("solidFill")?.let { color(ctx, it) } ?: ln.one("gradFill")?.one("gsLst")?.one("gs")?.let { color(ctx, it) } ?: styleColor ?: return null
        val dash = ln.one("prstDash")?.getAttribute("val")?.let { it != "solid" } ?: false
        return SLine(c, w, dash)
    }

    private fun background(ctx: Ctx, layer: Layer, bg: Element): SFill? {
        bg.one("bgPr")?.let { return fill(ctx, layer, it).takeIf { it != NO_FILL } }
        bg.one("bgRef")?.let { r -> return themeFill(ctx, r, background = true).takeIf { it != NO_FILL } }
        return null
    }

    // ------------------------------------------------------------------ shapes

    /** A group's mapping from its children's coordinates to the slide's. */
    private data class Group(val ox: Float, val oy: Float, val cx: Float, val cy: Float, val sx: Float, val sy: Float) {
        fun map(f: Frame) = Frame(ox + (f.x - cx) * sx, oy + (f.y - cy) * sy, f.w * sx, f.h * sy, f.rot, f.flipH, f.flipV)
        companion object { val NONE = Group(0f, 0f, 0f, 0f, 1f, 1f) }
    }

    private fun xfrm(x: Element?): Frame? {
        x ?: return null
        val off = x.one("off") ?: return null
        val ext = x.one("ext") ?: return null
        return Frame(
            (off.num("x") ?: 0f) / EMU, (off.num("y") ?: 0f) / EMU, (ext.num("cx") ?: 0f) / EMU, (ext.num("cy") ?: 0f) / EMU,
            (x.num("rot") ?: 0f) / 60000f, x.getAttribute("flipH") == "1", x.getAttribute("flipV") == "1",
        )
    }

    private fun ph(sp: Element): Element? =
        sp.kids().firstOrNull { local(it).startsWith("nv") }?.one("nvPr")?.one("ph")

    private fun phType(ph: Element) = ph.getAttribute("type").ifEmpty { "body" }

    /** The layout's or master's placeholder that a slide's placeholder takes after. */
    private fun match(layer: Layer?, ph: Element, byTypeOnly: Boolean = false): Element? {
        val tree = layer?.tree ?: return null
        val candidates = allShapes(tree).filter { ph(it) != null }
        val idx = ph.getAttribute("idx"); val type = phType(ph)
        if (!byTypeOnly && idx.isNotEmpty()) candidates.firstOrNull { ph(it)!!.getAttribute("idx") == idx }?.let { return it }
        val want = when (type) { "ctrTitle" -> listOf("ctrTitle", "title"); "subTitle", "obj" -> listOf(type, "body"); else -> listOf(type) }
        for (t in want) candidates.firstOrNull { phType(ph(it)!!) == t }?.let { return it }
        return null
    }

    private fun tree(ctx: Ctx, layer: Layer, tree: Element, g: Group, decorationsOnly: Boolean): List<SShape> {
        val out = ArrayList<SShape>()
        for (e in tree.kids()) {
            when (local(e)) {
                "sp", "cxnSp" -> {
                    if (decorationsOnly && ph(e) != null) continue
                    shape(ctx, layer, e, g)?.let { out += it }
                }
                "pic" -> {
                    if (decorationsOnly && ph(e) != null) continue
                    picture(ctx, layer, e, g)?.let { out += it }
                }
                "grpSp" -> {
                    val x = e.one("grpSpPr")?.one("xfrm")
                    val f = xfrm(x)
                    val ch = x?.one("chOff"); val chExt = x?.one("chExt")
                    val inner = if (f != null && ch != null && chExt != null) {
                        val cw = (chExt.num("cx") ?: 1f) / EMU; val chh = (chExt.num("cy") ?: 1f) / EMU
                        val mapped = g.map(f)
                        Group(mapped.x, mapped.y, (ch.num("x") ?: 0f) / EMU, (ch.num("y") ?: 0f) / EMU,
                            if (cw > 0) mapped.w / cw else 1f, if (chh > 0) mapped.h / chh else 1f)
                    } else g
                    out += tree(ctx, layer, e, inner, decorationsOnly)
                }
                "graphicFrame" -> {
                    if (decorationsOnly && ph(e) != null) continue
                    val f = (xfrm(e.one("xfrm")) ?: continue).let(g::map)
                    val data = e.path("graphic", "graphicData") ?: continue
                    data.one("tbl")?.let { out += table(ctx, layer, it, f) }
                    data.one("chart")?.let { c -> out += SShape.Chart(f, c.relAttr("id")?.let { layer.rels[it]?.second }?.let { chart(ctx, it) }) }
                    // SmartArt: PowerPoint keeps a ready-drawn copy of the diagram, in the frame's own coordinates.
                    data.one("relIds")?.let { ids ->
                        val dataPath = ids.relAttr("dm")?.let { layer.rels[it]?.second }
                        val drawing = dataPath?.let { dp -> rels(ctx.pkg, dp).values.firstOrNull { it.first == "diagramDrawing" }?.second }
                            ?: layer.rels.values.firstOrNull { it.first == "diagramDrawing" }?.second
                        val root = drawing?.let { xml(ctx.pkg, it) }
                        val spTree = root?.one("spTree")
                        if (drawing != null && root != null && spTree != null) {
                            out += tree(ctx, Layer(drawing, root, rels(ctx.pkg, drawing)), spTree, Group(f.x, f.y, 0f, 0f, 1f, 1f), decorationsOnly = false)
                        }
                    }
                }
                "AlternateContent" -> e.one("Fallback")?.let { out += tree(ctx, layer, it, g, decorationsOnly) }
            }
        }
        return out
    }

    private fun shape(ctx: Ctx, layer: Layer, sp: Element, g: Group): SShape? {
        val spPr = sp.one("spPr")
        val ph = ph(sp)
        val layoutPh = if (ph != null && layer !== ctx.layout && layer !== ctx.master) match(ctx.layout, ph) else null
        val masterPh = if (ph != null && layer !== ctx.master) match(ctx.master, ph, byTypeOnly = layoutPh == null && ph.getAttribute("type").isNotEmpty()) ?: layoutPh?.let { ph(it) }?.let { match(ctx.master, it, byTypeOnly = true) } else null
        val frame = (xfrm(spPr?.one("xfrm")) ?: layoutPh?.one("spPr")?.one("xfrm")?.let(::xfrm) ?: masterPh?.one("spPr")?.one("xfrm")?.let(::xfrm)) ?: return null
        val style = sp.one("style")
        val geom = spPr?.one("prstGeom")
        val custom = spPr?.one("custGeom")?.let { customPaths(it) }
        var fill = fill(ctx, layer, spPr)
            ?: layoutPh?.one("spPr")?.let { fill(ctx, ctx.layout!!, it) }
            ?: masterPh?.one("spPr")?.let { fill(ctx, ctx.master, it) }
            ?: style?.one("fillRef")?.takeIf { (it.num("idx") ?: 0f) > 0 }?.let { r -> themeFill(ctx, r, background = false) }
        if (fill == NO_FILL) fill = null
        val styleLine = style?.one("lnRef")?.takeIf { (it.num("idx") ?: 0f) > 0 }?.let { color(ctx, it) }
        val line = line(ctx, spPr?.one("ln") ?: layoutPh?.one("spPr")?.one("ln") ?: masterPh?.one("spPr")?.one("ln"), styleLine)
        val text = sp.one("txBody")?.let { textBody(ctx, it, ph, layoutPh, masterPh, style) }
        val prst = geom?.getAttribute("prst") ?: if (custom != null) "custom" else "rect"
        val adj = HashMap<String, Float>()
        geom?.one("avLst")?.all("gd")?.forEach { gd -> gd.getAttribute("fmla").removePrefix("val ").trim().toFloatOrNull()?.let { adj[gd.getAttribute("name")] = it } }
        val arrow = spPr?.one("ln")?.one("tailEnd")?.getAttribute("type")?.let { it.isNotEmpty() && it != "none" } ?: false
        if (fill == null && line == null && (text == null || text.paras.all { it.text.isBlank() })) return null
        return SShape.Box(g.map(frame), prst, adj, custom, fill, line, text, arrow)
    }

    private fun customPaths(cust: Element): List<CustomPath>? {
        val paths = cust.one("pathLst")?.all("path").orEmpty().map { p ->
            val ops = ArrayList<PathOp>()
            fun pt(e: Element?): Pair<Float, Float> = (e?.num("x") ?: 0f) to (e?.num("y") ?: 0f)
            for (o in p.kids()) when (local(o)) {
                "moveTo" -> pt(o.one("pt")).let { ops += PathOp.Move(it.first, it.second) }
                "lnTo" -> pt(o.one("pt")).let { ops += PathOp.Line(it.first, it.second) }
                "cubicBezTo" -> o.all("pt").map(::pt).takeIf { it.size == 3 }?.let { (a, b, c) -> ops += PathOp.Cubic(a.first, a.second, b.first, b.second, c.first, c.second) }
                "quadBezTo" -> o.all("pt").map(::pt).takeIf { it.size == 2 }?.let { (a, b) -> ops += PathOp.Quad(a.first, a.second, b.first, b.second) }
                "arcTo" -> ops += PathOp.Arc(o.num("wR") ?: 0f, o.num("hR") ?: 0f, (o.num("stAng") ?: 0f) / 60000f, (o.num("swAng") ?: 0f) / 60000f)
                "close" -> ops += PathOp.Close
            }
            CustomPath(p.num("w") ?: 0f, p.num("h") ?: 0f, ops, p.getAttribute("fill") != "none", p.getAttribute("stroke") != "false")
        }
        return paths.ifEmpty { null }
    }

    private fun picture(ctx: Ctx, layer: Layer, pic: Element, g: Group): SShape? {
        val spPr = pic.one("spPr")
        val ph = ph(pic)
        val frame = xfrm(spPr?.one("xfrm")) ?: ph?.let { p -> (match(ctx.layout, p) ?: match(ctx.master, p))?.one("spPr")?.one("xfrm")?.let(::xfrm) } ?: return null
        val blipFill = pic.one("blipFill") ?: return null
        val id = blipFill.one("blip")?.relAttr("embed") ?: return null
        val path = layer.rels[id]?.second?.takeIf { it.isNotEmpty() } ?: return null
        val crop = blipFill.one("srcRect")?.let { r -> floatArrayOf((r.num("l") ?: 0f) / 100000f, (r.num("t") ?: 0f) / 100000f, (r.num("r") ?: 0f) / 100000f, (r.num("b") ?: 0f) / 100000f) }
        return SShape.Pic(g.map(frame), path, crop, line(ctx, spPr?.one("ln"), null))
    }

    // ------------------------------------------------------------------ text

    /** The list styles that apply to a shape's paragraphs, most specific first. */
    /** The list styles, and how many of them belong to this shape and its placeholders (the rest are deck-wide). */
    private fun levelSources(ctx: Ctx, body: Element, ph: Element?, layoutPh: Element?, masterPh: Element?): Pair<List<Element>, Int> {
        val out = ArrayList<Element>()
        body.one("lstStyle")?.let { out += it }
        layoutPh?.one("txBody")?.one("lstStyle")?.let { out += it }
        masterPh?.one("txBody")?.one("lstStyle")?.let { out += it }
        val own = out.size
        val styles = ctx.master.root.one("txStyles")
        if (ph != null) {
            when (phType(ph)) {
                "title", "ctrTitle" -> styles?.one("titleStyle")
                "body", "subTitle", "obj" -> styles?.one("bodyStyle")
                else -> styles?.one("otherStyle")
            }?.let { out += it }
        } else {
            ctx.defaultText?.let { out += it }
            styles?.one("otherStyle")?.let { out += it }
        }
        return out to own
    }

    private fun textBody(ctx: Ctx, body: Element, ph: Element?, layoutPh: Element?, masterPh: Element?, style: Element?): SText {
        val (sources, ownSources) = levelSources(ctx, body, ph, layoutPh, masterPh)
        val bodyPrs = listOfNotNull(body.one("bodyPr"), layoutPh?.one("txBody")?.one("bodyPr"), masterPh?.one("txBody")?.one("bodyPr"))
        fun bodyAttr(n: String) = bodyPrs.firstNotNullOfOrNull { it.getAttribute(n).ifEmpty { null } }
        val fontRefColor = style?.one("fontRef")?.let { color(ctx, it) }
        val auto = bodyPrs.firstNotNullOfOrNull { b -> b.kids().firstOrNull { local(it) in setOf("normAutofit", "spAutoFit", "noAutofit") } }
        val scale = auto?.takeIf { local(it) == "normAutofit" }?.num("fontScale")?.div(100000f) ?: 1f
        val lnReduce = auto?.takeIf { local(it) == "normAutofit" }?.num("lnSpcReduction")?.div(100000f) ?: 0f
        val counters = IntArray(10)
        val paras = body.all("p").map { p ->
            val pPr = p.one("pPr")
            val lvl = (pPr?.num("lvl") ?: 0f).toInt().coerceIn(0, 8)
            val chain = listOfNotNull(pPr) + sources.mapNotNull { it.one("lvl${lvl + 1}pPr") } + sources.mapNotNull { it.one("defPPr") }
            fun pAttr(n: String) = chain.firstNotNullOfOrNull { it.getAttribute(n).ifEmpty { null } }
            fun pKid(vararg n: String) = chain.firstNotNullOfOrNull { c -> c.kids().firstOrNull { local(it) in n } }
            val runChain = chain.mapNotNull { it.one("defRPr") }
            // The paragraph's and this shape's own styles, which come before the shape style's text colour.
            val ownRun = (listOfNotNull(pPr) + sources.take(ownSources).mapNotNull { it.one("lvl${lvl + 1}pPr") }).mapNotNull { it.one("defRPr") }
            fun run(rPr: Element?, text: String): SRun {
                val rc = listOfNotNull(rPr) + runChain
                fun rAttr(n: String) = rc.firstNotNullOfOrNull { it.getAttribute(n).ifEmpty { null } }
                fun fillOf(r: Element) = r.kids().firstOrNull { local(it) in setOf("solidFill", "gradFill", "noFill") }
                val ownFill = (listOfNotNull(rPr) + ownRun).firstNotNullOfOrNull(::fillOf)
                val fillEl = ownFill ?: if (fontRefColor != null) null else rc.firstNotNullOfOrNull(::fillOf)
                val col = when {
                    fillEl == null -> fontRefColor
                    local(fillEl) == "solidFill" -> color(ctx, fillEl)
                    local(fillEl) == "gradFill" -> fillEl.one("gsLst")?.one("gs")?.let { color(ctx, it) }
                    else -> 0
                } ?: color(ctx, null) ?: (ctx.theme.colors[ctx.clrMap["tx1"] ?: "dk1"] ?: 0xFF000000.toInt())
                val face = rc.firstNotNullOfOrNull { it.one("latin")?.getAttribute("typeface")?.ifEmpty { null } }?.let {
                    when (it) { "+mj-lt" -> ctx.theme.major; "+mn-lt" -> ctx.theme.minor; else -> it }
                }
                return SRun(
                    text, (rAttr("sz")?.toFloatOrNull() ?: 1800f) / 100f * scale,
                    rAttr("b") == "1" || rAttr("b") == "true", rAttr("i") == "1" || rAttr("i") == "true",
                    rAttr("u")?.let { it != "none" } ?: false, rAttr("strike")?.let { it != "noStrike" } ?: false,
                    col, face, (rAttr("baseline")?.toIntOrNull() ?: 0) / 1000,
                )
            }
            val runs = ArrayList<SRun>()
            for (k in p.kids()) when (local(k)) {
                "r" -> runs += run(k.one("rPr"), k.one("t")?.textContent.orEmpty())
                "fld" -> runs += run(k.one("rPr"), if (k.getAttribute("type") == "slidenum") "${ctx.slideNumber}" else k.one("t")?.textContent.orEmpty())
                "br" -> runs += run(k.one("rPr"), "\n")
            }
            val firstSize = runs.firstOrNull()?.size ?: run(p.one("endParaRPr"), "").size
            val bu = pKid("buNone", "buChar", "buAutoNum", "buBlip")
            val hasText = runs.any { it.text.isNotBlank() }
            val bullet = when {
                bu == null || local(bu) == "buNone" || !hasText -> { if (bu != null && local(bu) == "buAutoNum") Unit; null }
                local(bu) == "buChar" -> bu.getAttribute("char").let { c ->
                    val font = pKid("buFont")?.getAttribute("typeface")
                    if (font != null && (font.contains("Wingdings") || font.contains("Symbol"))) "•" else c.ifEmpty { "•" }
                }
                local(bu) == "buAutoNum" -> {
                    val start = (bu.num("startAt") ?: 1f).toInt()
                    for (i in lvl + 1 until counters.size) counters[i] = 0
                    val n = start + counters[lvl]++
                    autoNum(bu.getAttribute("type"), n)
                }
                else -> "•"
            }
            if (bu == null || local(bu) != "buAutoNum") { if (hasText) for (i in lvl until counters.size) counters[i] = 0 }
            fun spacing(name: String): Float {
                val s = pKid(name) ?: return 0f
                s.one("spcPts")?.num("val")?.let { return it / 100f }
                s.one("spcPct")?.num("val")?.let { return it / 100000f * firstSize * 1.2f }
                return 0f
            }
            val lineSpacing = (pKid("lnSpc")?.one("spcPct")?.num("val")?.div(100000f) ?: 1f) * (1f - lnReduce)
            SPara(
                runs, pAttr("algn") ?: "l", (pAttr("marL")?.toFloatOrNull() ?: 0f) / EMU, (pAttr("indent")?.toFloatOrNull() ?: 0f) / EMU,
                bullet, pKid("buClr")?.let { color(ctx, it) }, pKid("buSzPct")?.num("val")?.div(100000f) ?: 1f,
                lineSpacing, spacing("spcBef"), spacing("spcAft"), firstSize,
            )
        }
        val insets = floatArrayOf(
            (bodyAttr("lIns")?.toFloatOrNull() ?: 91440f) / EMU, (bodyAttr("tIns")?.toFloatOrNull() ?: 45720f) / EMU,
            (bodyAttr("rIns")?.toFloatOrNull() ?: 91440f) / EMU, (bodyAttr("bIns")?.toFloatOrNull() ?: 45720f) / EMU,
        )
        return SText(
            paras, bodyAttr("anchor") ?: "t", insets, bodyAttr("wrap") != "none", scale,
            shrink = auto != null && local(auto) == "normAutofit" && auto.getAttribute("fontScale").isEmpty(),
            vertical = bodyAttr("vert")?.let { it != "horz" } ?: false,
        )
    }

    private fun autoNum(type: String, n: Int): String {
        fun alpha(n: Int): String { var x = n; val sb = StringBuilder(); while (x > 0) { x--; sb.insert(0, 'a' + x % 26); x /= 26 }; return sb.toString() }
        fun roman(n: Int): String {
            val v = listOf(1000 to "m", 900 to "cm", 500 to "d", 400 to "cd", 100 to "c", 90 to "xc", 50 to "l", 40 to "xl", 10 to "x", 9 to "ix", 5 to "v", 4 to "iv", 1 to "i")
            var x = n; val sb = StringBuilder(); for ((k, s) in v) while (x >= k) { sb.append(s); x -= k }; return sb.toString()
        }
        val core = when {
            type.startsWith("alphaLc") -> alpha(n); type.startsWith("alphaUc") -> alpha(n).uppercase()
            type.startsWith("romanLc") -> roman(n); type.startsWith("romanUc") -> roman(n).uppercase()
            else -> "$n"
        }
        return when {
            type.endsWith("ParenBoth") -> "($core)"
            type.endsWith("ParenR") -> "$core)"
            type.endsWith("Plain") -> core
            else -> "$core."
        }
    }

    // ------------------------------------------------------------------ tables and charts

    private fun table(ctx: Ctx, layer: Layer, tbl: Element, f: Frame): SShape.Table {
        val cols = tbl.one("tblGrid")?.all("gridCol").orEmpty().map { (it.num("w") ?: 0f) / EMU }
        val tblPr = tbl.one("tblPr")
        val firstRow = tblPr?.getAttribute("firstRow") == "1"
        val banded = tblPr?.getAttribute("bandRow") == "1"
        val accent = ctx.theme.colors["accent1"] ?: 0xFF4472C4.toInt()
        val light1 = mapRgb(accent) { x -> (x + (255 - x) * 0.8f).roundToInt() }
        val light2 = mapRgb(accent) { x -> (x + (255 - x) * 0.9f).roundToInt() }
        val styled = tblPr?.one("tableStyleId") != null || firstRow || banded
        val rows = tbl.all("tr").mapIndexed { ri, tr ->
            val header = firstRow && ri == 0
            TRow((tr.num("h") ?: 0f) / EMU, tr.all("tc").map { tc ->
                val own = fill(ctx, layer, tc.one("tcPr"))
                val bg = when {
                    own == NO_FILL -> null
                    own is SFill.Solid -> own.color
                    own is SFill.Gradient -> own.from
                    !styled -> null
                    header -> accent
                    banded && (ri - if (firstRow) 1 else 0) % 2 == 0 -> light1
                    else -> light2
                }
                val body = tc.one("txBody")?.let { textBody(ctx, it, null, null, null, null) } ?: SText(emptyList())
                val text = if (header && own == null && styled) body.copy(paras = body.paras.map { p -> p.copy(runs = p.runs.map { it.copy(color = 0xFFFFFFFF.toInt(), bold = true) }) }) else body
                val mar = tc.one("tcPr")
                TCell(
                    text.copy(insets = floatArrayOf((mar?.num("marL") ?: 91440f) / EMU, (mar?.num("marT") ?: 45720f) / EMU, (mar?.num("marR") ?: 91440f) / EMU, (mar?.num("marB") ?: 45720f) / EMU), anchor = mar?.getAttribute("anchor")?.ifEmpty { null } ?: "t"),
                    bg, (tc.num("gridSpan") ?: 1f).toInt(), (tc.num("rowSpan") ?: 1f).toInt(), tc.getAttribute("hMerge") == "1" || tc.getAttribute("vMerge") == "1",
                )
            })
        }
        return SShape.Table(f, cols, rows)
    }

    private fun chart(ctx: Ctx, path: String): ChartData? = runCatching {
        val root = xml(ctx.pkg, path) ?: return null
        val plot = root.path("chart", "plotArea") ?: return null
        val kindEl = plot.kids().firstOrNull { local(it).endsWith("Chart") } ?: return null
        val kind = local(kindEl).removeSuffix("Chart").removeSuffix("3D")
        fun cache(e: Element?): List<String> = e?.let { x ->
            val c = x.kids().firstNotNullOfOrNull { r -> r.kids().firstOrNull { local(it) in setOf("strCache", "numCache") } }
                ?: x.kids().firstOrNull { local(it) in setOf("strCache", "numCache", "strLit", "numLit") }
            c?.all("pt")?.sortedBy { it.num("idx") ?: 0f }?.map { it.one("v")?.textContent.orEmpty() }
        }.orEmpty()
        val sers = kindEl.all("ser")
        val cats = cache(sers.firstOrNull()?.one("cat"))
        val series = sers.map { s -> (cache(s.one("tx")).firstOrNull() ?: "") to cache(s.one("val")).map { it.toDoubleOrNull() ?: 0.0 } }
        val colors = sers.mapIndexed { i, s -> s.one("spPr")?.one("solidFill")?.let { color(ctx, it) } ?: (ctx.theme.colors["accent${i % 6 + 1}"] ?: 0xFF4472C4.toInt()) }
        val dir = kindEl.one("barDir")?.getAttribute("val")
        val title = root.path("chart", "title", "tx", "rich")?.all("p")?.joinToString(" ") { paraText(it, 0) }?.ifBlank { null }
        ChartData(if (kind == "bar" && dir == "bar") "hbar" else kind, cats, series, colors, title)
    }.getOrNull()
}
