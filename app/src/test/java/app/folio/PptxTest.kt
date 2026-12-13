package app.folio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PptxTest {
    private fun deck(): Deck {
        val f = File.createTempFile("deck", ".pptx")
        f.writeBytes(javaClass.classLoader!!.getResourceAsStream("Q4_Review.pptx").readBytes())
        return PptxReader.read(DocxPackage(f))
    }
    private fun boxes(s: Slide) = s.shapes.filterIsInstance<SShape.Box>()
    private fun withText(s: Slide, t: String) = boxes(s).first { b -> b.text?.paras?.any { it.text == t } == true }

    @Test fun readsSlidesSizeAndNotes() {
        val d = deck()
        assertEquals(7, d.slides.size)
        assertEquals(960f, d.width, 0.5f); assertEquals(540f, d.height, 0.5f)
        assertEquals("Welcome everyone.\nKeep this under two minutes.", d.slides[0].notes)
        assertEquals("", d.slides[3].notes)
        assertTrue(d.slides[5].hidden); assertFalse(d.slides[4].hidden)
    }

    @Test fun placeholdersTakeLayoutPositionAndMasterStyles() {
        val d = deck()
        val title = withText(d.slides[0], "Q4 Review")
        assertTrue("title box has a size", title.frame.w > 300 && title.frame.h > 50)
        val run = title.text!!.paras[0].runs[0]
        assertEquals(44f, run.size, 0.1f)  // the default template's title size
        assertEquals("ctr", title.text!!.paras[0].align)
        val body = withText(d.slides[1], "Revenue up 18% on Q3").text!!
        val spain = body.paras.first { it.text == "Spain" }
        val top = body.paras.first()
        assertNotNull(top.bullet)
        assertTrue("level 2 is indented further", spain.marL > top.marL)
        assertTrue("level 2 is smaller", spain.runs[0].size < top.runs[0].size)
    }

    @Test fun readsChartsTablesPicturesAndShapes() {
        val d = deck()
        val charts = d.slides[2].shapes.filterIsInstance<SShape.Chart>()
        assertEquals(2, charts.size)
        assertEquals(listOf("Oct", "Nov", "Dec"), charts[0].chart!!.categories)
        assertEquals(listOf(25.8, 23.3, 34.9), charts[0].chart!!.series[1].second)
        assertEquals("pie", charts[1].chart!!.kind)
        val table = d.slides[3].shapes.filterIsInstance<SShape.Table>().single()
        assertEquals(4, table.rows.size); assertEquals(4, table.cols.size)
        assertEquals("Marketing", table.rows[1].cells[0].text.paras[0].text)
        assertEquals(0xFFFFFFFF.toInt(), table.rows[0].cells[0].text.paras[0].runs[0].color) // header row from the table style
        val pic = d.slides[4].shapes.filterIsInstance<SShape.Pic>().single()
        assertNotNull(d.pkg.read(pic.path))
        val plan = withText(d.slides[4], "Plan")
        assertEquals("homePlate", plan.geom)
        assertEquals(SFill.Solid(0xFF2E7D32.toInt()), plan.fill)
        val oval = withText(d.slides[4], "Launch")
        assertEquals("ellipse", oval.geom)
        assertTrue("theme fill style (a gradient in this template)", oval.fill is SFill.Gradient)
        assertEquals(0xFFFFFFFF.toInt(), oval.text!!.paras[0].runs[0].color) // fontRef lt1
    }

    @Test fun findsText() {
        val d = deck()
        assertTrue(d.slides[6].text.contains("Lisbon"))
        assertTrue(d.slides[3].text.contains("Operations"))
    }
}
