package com.docstudio.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.docstudio.app.engine.DocxReader
import com.docstudio.app.engine.LayoutPage
import com.docstudio.app.engine.OcrLine
import com.docstudio.app.engine.PdfLayoutReader
import com.docstudio.app.engine.PdfToWord
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.image.LosslessFactory
import com.tom_roush.pdfbox.util.Matrix
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory

@RunWith(AndroidJUnit4::class)
class PdfToWordTest {
    @get:Rule val tmp = TemporaryFolder()
    private val context: Context = ApplicationProvider.getApplicationContext()

    private class Canvas(val doc: PDDocument, val out: PDPageContentStream) {
        fun text(x: Float, top: Float, text: String, size: Float = 12f, font: PDFont = PDType1Font.HELVETICA, color: Int = 0) {
            out.beginText(); out.setFont(font, size)
            out.setNonStrokingColor(Color.red(color), Color.green(color), Color.blue(color))
            out.newLineAtOffset(x, H - top); out.showText(text); out.endText()
        }
        fun box(x: Float, top: Float, w: Float, h: Float, color: Int) {
            out.setNonStrokingColor(Color.red(color), Color.green(color), Color.blue(color))
            out.addRect(x, H - top - h, w, h); out.fill()
        }
        fun image(x: Float, top: Float, w: Float, h: Float, color: Int) {
            val b = Bitmap.createBitmap(40, 40, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
            out.drawImage(LosslessFactory.createFromImage(doc, b), x, H - top - h, w, h)
        }
    }

    private fun pdf(vararg pages: Canvas.() -> Unit): File = tmp.newFile().also { file ->
        PDDocument().use { doc ->
            pages.forEach { draw ->
                val page = PDPage(PDRectangle(W, H)).also(doc::addPage)
                PDPageContentStream(doc, page).use { Canvas(doc, it).draw() }
            }
            doc.save(file)
        }
    }

    private fun onePage(draw: Canvas.() -> Unit) = pdf(draw)

    private fun read(file: File, index: Int = 0): LayoutPage =
        PDDocument.load(file).use { runBlocking { PdfLayoutReader(it, null, null).read(index) } }

    private fun convert(file: File, keepPages: Boolean = true): ByteArray =
        ByteArrayOutputStream().also { out -> runBlocking { PdfToWord.convert(file, out, keepPages, null) { _, _ -> } } }.toByteArray()

    private fun parts(docx: ByteArray) = ZipInputStream(ByteArrayInputStream(docx)).use { zip ->
        generateSequence { zip.nextEntry }.associate { it.name to zip.readBytes() }
    }

    @Test fun imageIconOnTheLeftIsKeptInPlace() {
        val icon = read(onePage { image(40f, 50f, 24f, 24f, Color.RED); text(80f, 66f, "Phone") }).pictures.single()
        assertEquals(40f, icon.x, 2.1f); assertEquals(50f, icon.y, 2.1f); assertEquals(24f, icon.width, 4.1f)
        // Exact colours of embedded images are checked on Android; desktop bitmaps swap red and blue.
        val b = BitmapFactory.decodeByteArray(icon.data, 0, icon.data.size)
        assertTrue(Color.green(b.getPixel(b.width / 2, b.height / 2)) < 60)
    }
    @Test fun vectorIconOnTheRightIsKeptInPlace() {
        val icon = read(onePage { text(40f, 66f, "Email"); box(520f, 50f, 20f, 20f, Color.BLUE) }).pictures.single()
        assertEquals(520f, icon.x, 2.1f); assertEquals(50f, icon.y, 2.1f)
    }
    @Test fun iconsOnBothSidesStaySeparate() {
        val page = read(onePage { image(40f, 50f, 20f, 20f, Color.RED); text(80f, 66f, "Middle"); box(520f, 50f, 20f, 20f, Color.BLUE) })
        assertEquals(2, page.pictures.size)
        assertEquals("Middle", page.rows.single().text)
    }
    @Test fun symbolFontGlyphBecomesPictureNotText() {
        val page = read(onePage { text(40f, 66f, "\u2714", 20f, PDType1Font.ZAPF_DINGBATS); text(80f, 66f, "Done") })
        assertEquals("Done", page.rows.single().text)
        assertEquals(1, page.pictures.size)
    }
    @Test fun normalTextIsNotDuplicatedInPictures() = assertTrue(read(onePage { text(40f, 66f, "Only text") }).pictures.isEmpty())
    @Test fun textOverColouredBoxStaysTextAndBoxHasNoLetters() {
        val page = read(onePage { box(30f, 40f, 300f, 40f, Color.rgb(0, 80, 160)); text(40f, 66f, "HEADER", 20f, color = Color.WHITE) })
        assertEquals(0xFFFFFF, page.rows.single().segments.single().runs.single().style.color)
        val data = page.pictures.single().data
        val b = BitmapFactory.decodeByteArray(data, 0, data.size)
        for (x in 20 until b.width - 20) assertTrue("white letter found", Color.red(b.getPixel(x, b.height / 2)) < 60)
    }
    @Test fun leftAndRightTextAreSeparateSegments() {
        val row = read(onePage { text(40f, 66f, "Invoice"); text(480f, 66f, "No 42") }).rows.single()
        assertEquals(listOf("Invoice", "No 42"), row.segments.map { it.text })
        assertEquals(480f, row.segments[1].left, 1f)
    }
    @Test fun wordsOfOneSentenceStayTogether() =
        assertEquals("The quick brown fox", read(onePage { text(40f, 66f, "The quick brown fox") }).rows.single().segments.single().text)
    @Test fun stylesAreRead() {
        val s = read(onePage { text(40f, 66f, "Big", 24f, PDType1Font.TIMES_BOLD_ITALIC, Color.RED) }).rows.single().segments.single().runs.single().style
        assertEquals("Times New Roman", s.font); assertEquals(24f, s.size); assertTrue(s.bold && s.italic); assertEquals(0xFF0000, s.color)
    }
    @Test fun rotatedTextIsKeptAsPicture() {
        val page = read(onePage {
            text(40f, 66f, "Upright")
            out.beginText(); out.setFont(PDType1Font.HELVETICA, 20f)
            out.setTextMatrix(Matrix.getRotateInstance(Math.PI / 2, 500f, 300f)); out.showText("SIDE"); out.endText()
        })
        assertEquals("Upright", page.rows.single().text); assertTrue(page.pictures.isNotEmpty())
    }
    @Test fun differentSizedBlocksSideBySideAreNotMixed() {
        val page = read(onePage { text(40f, 80f, "BIG", 36f); text(300f, 62f, "first", 9f); text(300f, 74f, "second", 9f) })
        assertTrue(page.rows.none { "first" in it.text && "second" in it.text })
    }
    @Test fun docxContainsPicturesAndIsWellFormed() {
        val parts = parts(convert(pdf(SAMPLE)))
        assertTrue(parts.keys.any { it.startsWith("word/media/") })
        parts.filterKeys { it.endsWith("xml") || it.endsWith("rels") }.values
            .forEach { DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(it.inputStream()) }
        val rels = parts.getValue("word/_rels/document.xml.rels").decodeToString()
        parts.keys.filter { "media" in it }.forEach { assertTrue(it, it.removePrefix("word/") in rels) }
    }
    @Test fun everyWordIsPresentExactlyOnce() {
        val text = DocxReader.read(context, ByteArrayInputStream(convert(pdf(SAMPLE)))).toString()
        listOf("Rahim", "Dhaka", "INVOICE", "Total", "small").forEach { assertEquals(it, 1, Regex(it).findAll(text).count()) }
    }
    @Test fun keepPagesMakesOneSectionPerPage() {
        val file = pdf({ text(40f, 66f, "a") }, { text(40f, 66f, "b") }, { text(40f, 66f, "c") })
        fun sections(keep: Boolean) = Regex("<w:sectPr>").findAll(parts(convert(file, keep)).getValue("word/document.xml").decodeToString()).count()
        assertEquals(3, sections(true)); assertEquals(1, sections(false))
    }
    @Test fun pdfWithoutTextIsReported() = runBlocking {
        assertFalse(PdfToWord.convert(onePage { box(40f, 40f, 50f, 50f, Color.RED) }, ByteArrayOutputStream(), true, null) { _, _ -> })
    }

    private fun bengali() = tmp.newFile().apply { writeBytes(this@PdfToWordTest.javaClass.getResource("/bengali.pdf")!!.readBytes()) }
    @Test fun androidMadeBengaliPdfKeepsEveryLetter() {
        val page = read(bengali())
        assertEquals(
            listOf("সোনালী সেবা ফরম", "আবেদনকারীর তথ্য", "• পিতার নাম সংশোধন", "বাংলাদেশ ২০২৬", "Plain English line", "1"),
            page.rows.map { it.text.replace(Regex("\\s+"), " ") })
        assertTrue("no letters left as pictures", page.pictures.isEmpty())
    }
    @Test fun androidMadePdfKeepsFontSizes() = assertEquals(listOf(22f, 17f, 11f, 11f, 11f, 9f), read(bengali()).rows.map { it.size })
    @Test fun scanLeavesOnlyTheLogoAsPicture() {
        // The box cuts the first letter in half and shaves the rest, as Android's recogniser does.
        val scan = Bitmap.createBitmap(1200, 1600, Bitmap.Config.ARGB_8888)
        android.graphics.Canvas(scan).apply {
            drawColor(Color.WHITE)
            drawCircle(150f, 150f, 60f, android.graphics.Paint().apply { color = Color.RED })
            for (i in 0..9) drawRect(300f + i * 40, 120f, 325f + i * 40, 180f, android.graphics.Paint())
        }
        val file = tmp.newFile()
        PDDocument().use { doc ->
            val page = PDPage(PDRectangle(600f, 800f)).also(doc::addPage)
            PDPageContentStream(doc, page).use { it.drawImage(LosslessFactory.createFromImage(doc, scan), 0f, 0f, 600f, 800f) }
            doc.save(file)
        }
        val result = PDDocument.load(file).use { doc ->
            runBlocking {
                PdfLayoutReader(doc, null, null).readScan(scan, 600f, 800f) { listOf(OcrLine("TEXT", android.graphics.Rect(314, 125, 683, 175))) }
            }
        }
        assertEquals("TEXT", result.rows.single().text); assertEquals(1, result.pictures.size)
        assertEquals("starts at the whole first letter", 150f, result.rows.single().segments.single().left, 1f)
    }

    private fun paragraphs(draw: Canvas.() -> Unit) = Regex("<w:p>.*?</w:p>").findAll(
        parts(convert(onePage(draw))).getValue("word/document.xml").decodeToString()
    ).map { p -> Regex("<w:t [^>]*>([^<]*)").findAll(p.value).joinToString("") { it.groupValues[1] } }.filter { it.isNotEmpty() }.toList()

    @Test fun wrappedLinesBecomeOneEditableParagraph() = assertEquals(listOf(LETTER.joinToString(" "), "Regards"), paragraphs {
        LETTER.forEachIndexed { i, line -> text(40f, 100f + i * 15, line) }
        text(40f, 100f + LETTER.size * 15, "Regards")
    })
    @Test fun shortLinesStaySeparateParagraphs() = assertEquals(listOf("House 12", "Road 5", "Dhaka 1207"), paragraphs {
        text(40f, 100f, "House 12"); text(40f, 115f, "Road 5"); text(40f, 130f, "Dhaka 1207")
    })
    @Test fun headingIsNotJoinedToTheTextBelow() {
        val result = paragraphs { text(40f, 100f, LETTER[0], font = PDType1Font.HELVETICA_BOLD); LETTER.forEachIndexed { i, l -> text(40f, 115f + i * 15, l) } }
        assertEquals(2, result.size)
    }
    @Test fun listItemsStaySeparate() {
        val result = paragraphs { text(40f, 100f, "1. " + LETTER[0]); text(40f, 115f, "2. " + LETTER[1]) }
        assertEquals(2, result.size)
    }

    /** Writes a sample PDF and its conversions for comparing by eye in Word: -DkeepSamples=folder. */
    @Test fun writeSamples() {
        val dir = File(System.getProperty("keepSamples") ?: return)
        val file = pdf(SAMPLE, { text(40f, 66f, "Second page", 18f); text(40f, 100f, "Back to normal text.") })
        file.copyTo(File(dir, "sample.pdf"), overwrite = true)
        val letter = onePage {
            image(40f, 40f, 40f, 40f, Color.RED); text(100f, 66f, "Editable letter", 20f, PDType1Font.HELVETICA_BOLD)
            LETTER.forEachIndexed { i, line -> text(40f, 120f + i * 15, line) }
            text(40f, 120f + LETTER.size * 15 + 12, "Name: Rahim"); text(480f, 120f + LETTER.size * 15 + 12, "Date: 26 Dec")
        }
        letter.copyTo(File(dir, "letter.pdf"), overwrite = true); File(dir, "letter.docx").writeBytes(convert(letter))
        bengali().let { it.copyTo(File(dir, "bengali.pdf"), overwrite = true); File(dir, "bengali.docx").writeBytes(convert(it)) }
        File(dir, "pages.docx").writeBytes(convert(file)); File(dir, "flow.docx").writeBytes(convert(file, false))
    }

    private companion object {
        const val W = 595f
        const val H = 842f
        val LETTER = listOf(
            "We are pleased to confirm that your order has been received and is now being prepared by our",
            "team in Dhaka. The goods will leave our warehouse on Monday and should reach your office in",
            "three working days. Please check every box when it arrives and tell us at once if anything is",
            "missing or damaged."
        )
        val SAMPLE: Canvas.() -> Unit = {
            image(40f, 40f, 48f, 48f, Color.rgb(230, 120, 0))
            text(100f, 62f, "Rahim Trading", 20f, PDType1Font.HELVETICA_BOLD)
            text(100f, 80f, "Dhaka, Bangladesh", 10f, color = Color.GRAY)
            box(507f, 40f, 48f, 48f, Color.rgb(0, 120, 200))
            box(40f, 100f, 515f, 1.5f, Color.BLACK)
            text(255f, 130f, "INVOICE", 18f, PDType1Font.TIMES_BOLD)
            box(40f, 156f, 10f, 10f, Color.RED); text(58f, 165f, "Phone: 0123456")
            text(470f, 165f, "Date: 26 Dec")
            text(40f, 190f, "\u2714", 14f, PDType1Font.ZAPF_DINGBATS); text(58f, 190f, "Paid in full")
            box(40f, 220f, 515f, 24f, Color.rgb(0, 70, 140))
            text(50f, 237f, "Item", 12f, PDType1Font.HELVETICA_BOLD, Color.WHITE)
            text(300f, 237f, "Qty", 12f, PDType1Font.HELVETICA_BOLD, Color.WHITE)
            text(500f, 237f, "Price", 12f, PDType1Font.HELVETICA_BOLD, Color.WHITE)
            for (i in 0..3) { text(50f, 262f + i * 18, "Row $i"); text(300f, 262f + i * 18, "$i"); text(500f, 262f + i * 18, "${i * 5}.00") }
            text(40f, 380f, "Total", 36f); text(300f, 362f, "small note one", 9f); text(300f, 374f, "tiny note two", 9f)
            text(40f, 780f, "Footer left", 9f); text(500f, 780f, "Page 1", 9f)
        }
    }
}
