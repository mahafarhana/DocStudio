package com.docstudio.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.docstudio.app.engine.DocMarkup
import com.docstudio.app.engine.LayoutPage
import com.docstudio.app.engine.OcrEngine
import com.docstudio.app.engine.PageSize
import com.docstudio.app.engine.PdfBuilder
import com.docstudio.app.engine.PdfLayoutReader
import com.docstudio.app.engine.PdfPages
import com.docstudio.app.engine.PdfToWord
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.image.LosslessFactory
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * PDF → Word with the real Android renderer and OCR. The converted files are left in
 * Android/data/com.docstudio.app/files/word so they can be opened in Word and compared.
 */
@RunWith(AndroidJUnit4::class)
class PdfToWordDeviceTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val dir = File(context.getExternalFilesDir(null), "word").apply { mkdirs() }

    private fun read(file: File, ocr: Boolean): LayoutPage = PdfPages(file).use { pdfium ->
        PDDocument.load(file).use { runBlocking { PdfLayoutReader(it, pdfium, if (ocr) OcrEngine::linesFromBitmap else null).read(0) } }
    }

    private fun convert(file: File, name: String) = File(dir, "$name.docx").outputStream().use { out ->
        runBlocking { PdfToWord.convert(file, out, true, OcrEngine::linesFromBitmap) { _, _ -> } }
    }

    private fun decode(data: ByteArray): Bitmap = BitmapFactory.decodeByteArray(data, 0, data.size)

    @Test
    fun iconsKeepColourAndSymbolsAreDrawn() {
        val file = File(dir, "icons.pdf")
        PDDocument().use { doc ->
            val page = PDPage(PDRectangle.A4).also(doc::addPage)
            PDPageContentStream(doc, page).use { out ->
                val icon = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888)
                Canvas(icon).drawCircle(24f, 24f, 22f, Paint().apply { color = Color.rgb(230, 120, 0) })
                out.drawImage(LosslessFactory.createFromImage(doc, icon), 40f, 740f, 40f, 40f)
                out.beginText(); out.setFont(PDType1Font.HELVETICA_BOLD, 18f); out.newLineAtOffset(100f, 754f); out.showText("Company name"); out.endText()
                out.beginText(); out.setFont(PDType1Font.ZAPF_DINGBATS, 24f); out.newLineAtOffset(520f, 750f); out.showText("\u2714"); out.endText()
            }
            doc.save(file)
        }
        val page = read(file, ocr = false)
        assertEquals("Company name", page.rows.single().text)
        assertEquals(2, page.pictures.size)
        val (left, right) = page.pictures.sortedBy { it.x }
        val centre = decode(left.data).let { it.getPixel(it.width / 2, it.height / 2) }
        assertTrue("orange, not blue: ${Integer.toHexString(centre)}", Color.red(centre) > 200 && Color.blue(centre) < 60)
        val tick = decode(right.data)
        val dark = (0 until tick.width).sumOf { x -> (0 until tick.height).count { y -> Color.red(tick.getPixel(x, y)) < 100 } }
        val share = dark.toFloat() / (tick.width * tick.height)
        assertTrue("tick is drawn, not an empty box ($share)", share > 0.15f)
        convert(file, "icons")
    }

    @Test
    fun scannedPageKeepsLogoAndGetsText() {
        val scan = Bitmap.createBitmap(1240, 1754, Bitmap.Config.ARGB_8888)
        Canvas(scan).apply {
            drawColor(Color.rgb(250, 249, 246))
            drawCircle(150f, 150f, 70f, Paint().apply { color = Color.rgb(200, 30, 30) })
            drawText("SCANNED INVOICE", 300f, 170f, Paint().apply { textSize = 64f; color = Color.BLACK; isAntiAlias = true })
            drawText("Total amount 4200", 300f, 400f, Paint().apply { textSize = 44f; color = Color.BLACK; isAntiAlias = true })
        }
        val png = File(dir, "scan.png").apply { outputStream().use { scan.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        val file = File(dir, "scan.pdf")
        PdfBuilder.imagesToPdf(context, listOf(Uri.fromFile(png)), PageSize.A4, 0f, 2400, file) { _, _ -> }
        convert(file, "scan")
        val page = read(file, ocr = true)
        assertTrue(page.rows.toString(), page.rows.any { "INVOICE" in it.text })
        val boxes = page.pictures.map { "${it.x},${it.y} ${it.width}x${it.height}" }
        assertEquals("only the logo is left as a picture: $boxes, text ${page.rows}", 1, boxes.size)
        assertTrue(page.pictures.single().width < 100)
        // Drawn at 64 px and 44 px on a page of 1240 px, which is 595 pt wide.
        assertEquals(30.7f, page.rows[0].size, 3f)
        assertEquals(21.1f, page.rows[1].size, 2f)
    }

    @Test
    fun bengaliDocumentKeepsItsText() {
        val file = File(dir, "bengali.pdf")
        PdfBuilder.blocksToPdf(DocMarkup.parse("সোনালী সেবা ফরম", "# আবেদনকারীর তথ্য\n- পিতার নাম সংশোধন\nবাংলাদেশ ২০২৬\nPlain English line"), PageSize.A4, file)
        val text = read(file, ocr = false).rows.joinToString("\n") { it.text }
        for (part in listOf("সোনালী সেবা ফরম", "আবেদনকারীর তথ্য", "পিতার নাম সংশোধন", "বাংলাদেশ ২০২৬", "Plain English line")) assertTrue("$part in $text", part in text)
        convert(file, "bengali")
    }
}
