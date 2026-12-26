package com.docstudio.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.docstudio.app.engine.BitmapLoader
import com.docstudio.app.engine.CardPalette
import com.docstudio.app.engine.CardSize
import com.docstudio.app.engine.PageSize
import com.docstudio.app.engine.PdfTextExtractor
import com.docstudio.app.engine.ScanFilter
import com.docstudio.app.engine.TextImageRenderer
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException

@RunWith(AndroidJUnit4::class)
class ImagingTest {
    @get:Rule val tmp = TemporaryFolder()
    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun solid(w: Int, h: Int, color: Int): Bitmap =
        Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
    private fun image(w: Int, h: Int, format: Bitmap.CompressFormat = Bitmap.CompressFormat.JPEG): File =
        tmp.newFile().apply { outputStream().use { solid(w, h, Color.WHITE).compress(format, 90, it) } }
    private fun rotate(file: File, orientation: Int) = ExifInterface(file).run {
        setAttribute(ExifInterface.TAG_ORIENTATION, orientation.toString()); saveAttributes()
    }

    // ---- BitmapLoader ----
    @Test fun probe_readsSize() = assertEquals(BitmapLoader.ImageInfo(120, 80, 0), BitmapLoader.probe(context, Uri.fromFile(image(120, 80))))
    @Test fun probe_readsExifRotation() {
        val file = image(120, 80).also { rotate(it, ExifInterface.ORIENTATION_ROTATE_270) }
        assertEquals(270, BitmapLoader.probe(context, Uri.fromFile(file)).rotation)
    }
    @Test fun probe_rejectsNonImage() {
        val file = tmp.newFile().apply { writeText("not an image") }
        assertThrows(IOException::class.java) { BitmapLoader.probe(context, Uri.fromFile(file)) }
    }
    @Test fun load_smallImageNotUpscaled() = assertEquals(100, BitmapLoader.load(context, Uri.fromFile(image(100, 50)), 1000).width)
    @Test fun load_capsLongestSide() {
        val b = BitmapLoader.load(context, Uri.fromFile(image(1000, 500)), 300)
        assertEquals(300 to 150, b.width to b.height)
    }
    @Test fun load_appliesExifRotation() {
        val file = image(200, 100).also { rotate(it, ExifInterface.ORIENTATION_ROTATE_90) }
        val b = BitmapLoader.load(context, Uri.fromFile(file), 1000)
        assertEquals(100 to 200, b.width to b.height)
    }

    // ---- ScanFilter ----
    @Test fun filter_originalReturnsSameBitmap() = solid(8, 8, Color.RED).let { assertSame(it, ScanFilter.ORIGINAL.apply(it)) }
    @Test fun filter_othersReturnNewBitmapSameSize() = (ScanFilter.entries - ScanFilter.ORIGINAL).forEach { f ->
        val source = solid(33, 17, Color.GRAY)
        val out = f.apply(source)
        assertNotSame(source, out)
        assertEquals("$f", 33 to 17, out.width to out.height)
        assertEquals("$f changed its input", Color.GRAY, source.getPixel(5, 5))
    }
    @Test fun filter_onePixelImage() = ScanFilter.entries.forEach { assertEquals(1, it.apply(solid(1, 1, Color.WHITE)).width) }
    @Test fun filter_extremeAspectRatio() = ScanFilter.entries.forEach { assertEquals(2000, it.apply(solid(1, 2000, Color.WHITE)).height) }
    @Test fun filter_whitePaperStaysWhite() = ScanFilter.entries.forEach {
        assertEquals("$it", Color.WHITE, it.apply(solid(40, 40, Color.WHITE)).getPixel(20, 20))
    }
    @Test fun filter_greyPaperBecomesWhite() = listOf(ScanFilter.MAGIC, ScanFilter.GRAYSCALE, ScanFilter.BLACK_WHITE).forEach {
        assertEquals("$it", Color.WHITE, it.apply(solid(40, 40, Color.rgb(150, 150, 150))).getPixel(20, 20))
    }
    @Test fun filter_grayscaleHasNoColour() {
        val source = solid(60, 60, Color.WHITE).apply { for (i in 25..27) setPixel(i, 30, Color.RED) }
        val c = ScanFilter.GRAYSCALE.apply(source).getPixel(26, 30)
        assertTrue(Color.red(c) == Color.green(c) && Color.green(c) == Color.blue(c))
    }
    @Test fun filter_transparentPngBecomesWhiteNotBlack() = (ScanFilter.entries - ScanFilter.ORIGINAL).forEach {
        val c = it.apply(solid(40, 40, Color.TRANSPARENT)).getPixel(20, 20)
        assertTrue("$it gave #${Integer.toHexString(c)}", Color.alpha(c) == 0 || Color.red(c) > 200)
    }

    // ---- TextImageRenderer / sizes ----
    @Test fun card_everySizeAndPalette() = CardSize.entries.forEach { s -> CardPalette.entries.forEach { p ->
        val b = TextImageRenderer.render("Hi", s, p, 72f, true, 0.1f)
        assertEquals(s.width / 10 to s.height / 10, b.width to b.height)
    } }
    @Test fun card_blankTextStillRenders() = assertEquals(108, TextImageRenderer.render("", CardSize.SQUARE, CardPalette.PAPER, 72f, false, 0.1f).width)
    @Test fun card_hugeTextTerminates() =
        assertEquals(108, TextImageRenderer.render("word ".repeat(3000), CardSize.SQUARE, CardPalette.OCEAN, 160f, true, 0.1f).width)
    @Test fun pageSizes_matchStandards() {
        assertEquals(595 to 842, PageSize.A4.widthPt to PageSize.A4.heightPt)
        assertEquals(612 to 792, PageSize.LETTER.widthPt to PageSize.LETTER.heightPt)
    }

    // ---- PDF text extraction ----
    private fun pdf(vararg pages: String?): File = tmp.newFile().also { file ->
        PDDocument().use { doc ->
            pages.forEach { text ->
                val page = PDPage().also(doc::addPage)
                if (text != null) PDPageContentStream(doc, page).use {
                    it.beginText(); it.setFont(PDType1Font.HELVETICA, 12f); it.newLineAtOffset(72f, 700f); it.showText(text); it.endText()
                }
            }
            doc.save(file)
        }
    }
    @Test fun extract_textPerPageInOrder() = runBlocking {
        assertEquals(listOf("First page", "Second page"), PdfTextExtractor.extractPages(pdf("First page", "Second page"), false) { _, _ -> })
    }
    @Test fun extract_blankPageGivesEmptyText() = runBlocking {
        assertEquals(listOf("a", "", "c"), PdfTextExtractor.extractPages(pdf("a", null, "c"), false) { _, _ -> })
    }
    @Test fun extract_reportsProgress() = runBlocking {
        val seen = mutableListOf<Pair<Int, Int>>()
        PdfTextExtractor.extractPages(pdf("a", "b"), false) { c, t -> seen += c to t }
        assertEquals(listOf(1 to 2, 2 to 2), seen)
    }
    @Test fun extract_corruptPdfFails() {
        val file = tmp.newFile().apply { writeText("not a pdf") }
        assertThrows(IOException::class.java) { runBlocking { PdfTextExtractor.extractPages(file, false) { _, _ -> } } }
    }

    @Test fun filter_inkOnTransparentPngStaysDark() = (ScanFilter.entries - ScanFilter.ORIGINAL).forEach {
        val source = solid(600, 600, Color.TRANSPARENT).apply { for (x in 100..500) for (y in 300..303) setPixel(x, y, Color.BLACK) }
        val out = it.apply(source)
        assertTrue("$it ink", Color.red(out.getPixel(300, 301)) < 90)
        assertTrue("$it paper", Color.red(out.getPixel(300, 100)) > 235)
    }
}
