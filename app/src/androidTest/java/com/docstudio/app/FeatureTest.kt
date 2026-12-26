package com.docstudio.app

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.docstudio.app.ui.main.MainActivity
import org.junit.Before
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.docstudio.app.data.Mime
import com.docstudio.app.data.RecentFile
import com.docstudio.app.data.RecentFilesStore
import com.docstudio.app.engine.BengaliText
import com.docstudio.app.engine.BitmapLoader
import com.docstudio.app.engine.CardPalette
import com.docstudio.app.engine.CardSize
import com.docstudio.app.engine.DocBlock
import com.docstudio.app.engine.DocMarkup
import com.docstudio.app.engine.DocxReader
import com.docstudio.app.engine.DocxWriter
import com.docstudio.app.engine.OcrEngine
import com.docstudio.app.engine.PageSize
import com.docstudio.app.engine.PdfBuilder
import com.docstudio.app.engine.PdfPages
import com.docstudio.app.engine.PdfTextExtractor
import com.docstudio.app.engine.ScanFilter
import com.docstudio.app.engine.TextImageRenderer
import com.docstudio.app.storage.FileActions
import com.docstudio.app.storage.FileSaver
import com.docstudio.app.storage.FileUtils
import com.docstudio.app.storage.OutputFile
import com.docstudio.app.ui.base.WorkState
import com.docstudio.app.ui.base.WorkViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.ceil
import kotlin.math.roundToInt

/** Exercises every tool's engine and the save flow on a real device. */
@RunWith(AndroidJUnit4::class)
class FeatureTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val temp = mutableListOf<File>()
    private val saved = mutableListOf<Uri>()

    // Keeps the app in the foreground: some OEM power managers (e.g. Transsion HiOS) freeze a
    // background-only process mid-test.
    private var screen: ActivityScenario<MainActivity>? = null

    @Before
    fun showApp() {
        screen = ActivityScenario.launch(MainActivity::class.java)
    }

    @After
    fun cleanUp() {
        screen?.close()
        temp.forEach { it.delete() }
        saved.forEach { FileActions.delete(context, it) }
    }

    // ---------- helpers ----------

    private fun file(ext: String) = FileUtils.workFile(context, ext).also { temp += it }

    private fun imageUri(width: Int, height: Int, format: Bitmap.CompressFormat = Bitmap.CompressFormat.JPEG): Uri {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)
        val paint = Paint().apply { color = Color.BLACK; textSize = 48f }
        var y = 60f
        while (y < height) {
            canvas.drawText("Line at $y", 20f, y, paint)
            y += 120f
        }
        val out = file(if (format == Bitmap.CompressFormat.PNG) "png" else "jpg")
        out.outputStream().use { bitmap.compress(format, 90, it) }
        bitmap.recycle()
        return Uri.fromFile(out)
    }

    private fun pageSizes(pdf: File): List<Pair<Int, Int>> =
        PdfPages(pdf).use { pages ->
            (0 until pages.pageCount).map { index ->
                val bitmap = pages.render(index, 1f)
                (bitmap.width to bitmap.height).also { bitmap.recycle() }
            }
        }

    // ---------- 1. PDF Maker ----------

    @Test
    fun pdfMaker_allPageSizesAndQualities() {
        val uris = listOf(
            imageUri(1200, 1600),
            imageUri(1600, 1200),
            imageUri(800, 800, Bitmap.CompressFormat.PNG)
        )
        for (quality in listOf(1100, 1600, 2400)) {
            val a4 = file("pdf")
            PdfBuilder.imagesToPdf(context, uris, PageSize.A4, 24f, quality, a4) { _, _ -> }
            assertEquals(listOf(595 to 842, 842 to 595, 595 to 842), pageSizes(a4))
        }

        val letter = file("pdf")
        PdfBuilder.imagesToPdf(context, uris, PageSize.LETTER, 0f, 1600, letter) { _, _ -> }
        assertEquals(listOf(612 to 792, 792 to 612, 612 to 792), pageSizes(letter))

        val fit = file("pdf")
        PdfBuilder.imagesToPdf(context, uris, null, 24f, 1600, fit) { _, _ -> }
        val fitSizes = pageSizes(fit)
        assertEquals(3, fitSizes.size)
        assertTrue("fit pages follow image aspect", fitSizes[0].second > fitSizes[1].second)
    }

    @Test
    fun pdfMaker_longScreenshotIsSplitIntoReadablePages() {
        val uri = imageUri(1080, 8000, Bitmap.CompressFormat.PNG)
        val out = file("pdf")
        PdfBuilder.imagesToPdf(context, listOf(uri), PageSize.A4, 24f, 1600, out) { _, _ -> }
        val aspect = (842 - 48f) / (595 - 48f)
        val expected = ceil(8000 / (1080 * aspect).roundToInt().toDouble()).toInt()
        assertEquals(expected, pageSizes(out).size)

        val fit = file("pdf")
        PdfBuilder.imagesToPdf(context, listOf(uri), null, 0f, 1600, fit) { _, _ -> }
        assertTrue(pageSizes(fit).all { it.second <= 14400 })
    }

    @Test
    fun pdfMaker_honoursExifRotation() {
        val uri = imageUri(1600, 1200)
        ExifInterface(uri.path!!).apply {
            setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_ROTATE_90.toString())
            saveAttributes()
        }
        val bitmap = BitmapLoader.load(context, uri, 1600)
        assertTrue("rotated to portrait", bitmap.height > bitmap.width)
        bitmap.recycle()
    }

    // ---------- 6/7. Scan modes ----------

    /** A grey "paper" page whose right half sits in a heavy shadow, with black text bars on both halves. */
    private fun shadowedPage(width: Int = 1200, height: Int = 1600): Bitmap {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.rgb(205, 200, 190))
        canvas.drawRect(width / 2f, 0f, width.toFloat(), height.toFloat(), Paint().apply { color = Color.rgb(110, 105, 100) })
        val ink = Paint().apply { color = Color.rgb(20, 20, 25) }
        var y = 100f
        while (y < height - 100) {
            canvas.drawRect(80f, y, width - 80f, y + 14f, ink)
            y += 90f
        }
        return bitmap
    }

    private fun luma(c: Int) = (Color.red(c) * 299 + Color.green(c) * 587 + Color.blue(c) * 114) / 1000

    @Test
    fun scanModes_cleanShadowsAndKeepText() {
        val page = shadowedPage()
        val litPaper = 300 to 160
        val shadowPaper = 900 to 160
        val litInk = 300 to 107
        val shadowInk = 900 to 107

        assertTrue(ScanFilter.ORIGINAL.apply(page) === page)

        for (filter in listOf(ScanFilter.MAGIC, ScanFilter.GRAYSCALE, ScanFilter.BLACK_WHITE)) {
            val out = filter.apply(page)
            fun at(p: Pair<Int, Int>) = luma(out.getPixel(p.first, p.second))
            assertTrue("$filter lit paper ${at(litPaper)}", at(litPaper) > 235)
            assertTrue("$filter shadowed paper ${at(shadowPaper)}", at(shadowPaper) > 235)
            assertTrue("$filter lit text ${at(litInk)}", at(litInk) < 90)
            assertTrue("$filter shadowed text ${at(shadowInk)}", at(shadowInk) < 90)
            // Just inside the hard shadow edge (x=600) the paper must not turn into a dark band.
            assertTrue("$filter shadow edge ${at(640 to 160)}", at(640 to 160) > 200)
            if (filter != ScanFilter.MAGIC) {
                val c = out.getPixel(450, 400)
                assertTrue(Color.red(c) == Color.green(c) && Color.green(c) == Color.blue(c))
            }
            if (filter == ScanFilter.BLACK_WHITE) {
                for (x in 0 until out.width step 37) for (y in 0 until out.height step 41) {
                    val v = luma(out.getPixel(x, y))
                    assertTrue("pure black/white", v == 0 || v == 255)
                }
            }
            out.recycle()
        }

        val dark = Bitmap.createBitmap(400, 400, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(50, 45, 40)) }
        Canvas(dark).drawRect(0f, 0f, 200f, 400f, Paint().apply { color = Color.rgb(90, 80, 70) })
        val lightened = ScanFilter.LIGHTEN.apply(dark)
        assertTrue(luma(lightened.getPixel(300, 200)) < luma(lightened.getPixel(100, 200)))
        assertTrue(luma(lightened.getPixel(100, 200)) > luma(dark.getPixel(100, 200)) + 60)
        page.recycle()
    }

    @Test
    fun scanModes_fastEnoughForFullScans() {
        val page = shadowedPage(2250, 3000)
        for (filter in ScanFilter.entries) {
            val start = System.nanoTime()
            val out = filter.apply(page)
            val ms = (System.nanoTime() - start) / 1_000_000
            android.util.Log.i("DSDiag", "$filter on 2250x3000: $ms ms")
            assertTrue("$filter took $ms ms", ms < 6000)
            if (out !== page) out.recycle()
        }
        page.recycle()
    }

    @Test
    fun scanModes_appliedInPdfMaker() {
        val png = file("png")
        val page = shadowedPage()
        png.outputStream().use { page.compress(Bitmap.CompressFormat.PNG, 100, it) }
        page.recycle()
        val pdf = file("pdf")
        PdfBuilder.imagesToPdf(context, listOf(Uri.fromFile(png)), null, 0f, 1600, pdf, ScanFilter.BLACK_WHITE) { _, _ -> }
        val rendered = PdfPages(pdf).use { it.render(0, 2f) }
        val shadowPaper = luma(rendered.getPixel(rendered.width * 3 / 4, rendered.height / 10))
        assertTrue("shadow removed in PDF: $shadowPaper", shadowPaper > 235)
        rendered.recycle()
    }

    // ---------- 2. Doc Maker ----------

    private val sampleBody = """
        # Meeting notes
        - Budget approved
        - Launch on Friday
        **Action items**
        Plain paragraph with <xml> & "quotes"
        ---
        ## Appendix
        Last line
    """.trimIndent()

    @Test
    fun docMaker_docxRoundTrip() {
        val blocks = DocMarkup.parse("Quarterly Plan", sampleBody)
        val out = file("docx")
        out.outputStream().use { DocxWriter.write(blocks, it) }
        val read = out.inputStream().use { DocxReader.read(context, it) }

        assertEquals(DocBlock.Heading("Quarterly Plan", 0), read[0])
        assertTrue(read.contains(DocBlock.Heading("Meeting notes", 1)))
        assertTrue(read.contains(DocBlock.Heading("Appendix", 2)))
        assertTrue(read.contains(DocBlock.Bullet("Budget approved")))
        assertTrue(read.any { it is DocBlock.Paragraph && it.bold && it.text == "Action items" })
        assertTrue(read.any { it is DocBlock.Paragraph && it.text == "Plain paragraph with <xml> & \"quotes\"" })
        assertTrue(read.contains(DocBlock.PageBreak))

        val (title, body) = DocMarkup.toEditor(read)
        assertEquals("Quarterly Plan", title)
        assertEquals(DocMarkup.parse(title, body), DocMarkup.parse("Quarterly Plan", sampleBody))
    }

    @Test
    fun docMaker_pdfAndTxt() {
        val blocks = DocMarkup.parse("Title", sampleBody)
        for (size in PageSize.entries) {
            val pdf = file("pdf")
            PdfBuilder.blocksToPdf(blocks, size, pdf)
            assertEquals("page break gives 2 pages", 2, PdfPages(pdf).use { it.pageCount })
        }
        val text = DocMarkup.toPlainText(blocks)
        assertTrue(text.contains("• Budget approved"))
    }

    @Test
    fun docMaker_longDocumentPaginates() {
        val body = (1..400).joinToString("\n") { "Paragraph $it with enough words to wrap across the line width of the page." }
        val pdf = file("pdf")
        PdfBuilder.blocksToPdf(DocMarkup.parse("Long", body), PageSize.A4, pdf)
        assertTrue(PdfPages(pdf).use { it.pageCount } > 5)
    }

    // ---------- 4. PDF -> Word ----------

    @Test
    fun pdfToWord_textPdf() = runBlocking {
        val pdf = file("pdf")
        PdfBuilder.blocksToPdf(
            DocMarkup.parse("Report", "The quick brown fox jumps\n---\nSecond page text"), PageSize.A4, pdf
        )
        val pages = PdfTextExtractor.extractPages(pdf, useOcr = false) { _, _ -> }
        assertEquals(2, pages.size)
        assertTrue(pages[0], pages[0].contains("quick brown fox"))
        assertTrue(pages[1], pages[1].contains("Second page"))

        val docx = file("docx")
        docx.outputStream().use { DocxWriter.write(PdfTextExtractor.toBlocks(pages, true), it) }
        val read = docx.inputStream().use { DocxReader.read(context, it) }
        assertTrue(read.any { it is DocBlock.Paragraph && it.text.contains("quick brown fox") })
        assertTrue(read.contains(DocBlock.PageBreak))
    }

    @Test
    fun bengaliText_survivesDocxPdfAndExtraction() = runBlocking {
        val title = "সোনালী সেবা ফরম"
        val body = "# আবেদনকারীর তথ্য\n- পিতার নাম সংশোধন\nবাংলাদেশ ২০২৬"
        val blocks = DocMarkup.parse(title, body)

        val docx = file("docx")
        docx.outputStream().use { DocxWriter.write(blocks, it) }
        assertEquals(blocks, docx.inputStream().use { DocxReader.read(context, it) })

        val pdf = file("pdf")
        PdfBuilder.blocksToPdf(blocks, PageSize.A4, pdf)
        val text = PdfTextExtractor.extractPages(pdf, useOcr = false) { _, _ -> }.single()
        assertTrue(text, text.contains("বাংলাদেশ ২০২৬"))
        assertTrue(text, text.contains("পিতার নাম সংশোধন"))
        assertTrue(text, text.contains("আবেদনকারীর"))
    }

    @Test
    fun bengaliText_visualOrderIsRepaired() {
        assertEquals("আবেদনকারীর", BengaliText.toLogicalOrder("আেবদনকারীর"))
        assertEquals("পিতার নাম সংশোধন", BengaliText.toLogicalOrder("িপতার নাম সংেশাধন"))
        assertEquals("বাংলাদেশ", BengaliText.toLogicalOrder("বাংলােদশ"))
        assertEquals("আমেরিকা", BengaliText.toLogicalOrder("আেমিরকা"))
        assertEquals("ক্ষেত্র কৈ মৌ", BengaliText.toLogicalOrder("েক্ষত্র ৈক েমৗ"))
        // Correctly ordered text (e.g. from a well-made PDF) must be left untouched.
        for (logical in listOf("পিতার নাম সংশোধন", "আমেরিকা কেমন", "Hello World", "")) {
            assertEquals(logical, BengaliText.toLogicalOrder(logical))
        }
    }

    @Test
    fun pdfToWord_scannedPdfUsesOcr() = runBlocking {
        val card = TextImageRenderer.render("SCANNED INVOICE 2026", CardSize.WIDE, CardPalette.PAPER, 120f, true)
        val png = file("png")
        png.outputStream().use { card.compress(Bitmap.CompressFormat.PNG, 100, it) }
        card.recycle()
        val pdf = file("pdf")
        PdfBuilder.imagesToPdf(context, listOf(Uri.fromFile(png)), PageSize.A4, 24f, 2400, pdf) { _, _ -> }

        val withoutOcr = PdfTextExtractor.extractPages(pdf, useOcr = false) { _, _ -> }
        assertTrue(withoutOcr.all { it.isBlank() })
        val withOcr = PdfTextExtractor.extractPages(pdf, useOcr = true) { _, _ -> }
        assertTrue(withOcr.joinToString(), withOcr[0].contains("INVOICE", ignoreCase = true))
    }

    // ---------- 5. Word -> PDF (third-party style .docx) ----------

    @Test
    fun wordToPdf_wordStyledDocx() {
        val xml = """<?xml version="1.0" encoding="UTF-8"?>
<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body>
<w:p><w:pPr><w:pStyle w:val="Title"/></w:pPr><w:r><w:t>Annual Report</w:t></w:r></w:p>
<w:p><w:pPr><w:pStyle w:val="Heading1"/></w:pPr><w:r><w:t>Summary</w:t></w:r></w:p>
<w:p><w:pPr><w:numPr><w:ilvl w:val="0"/><w:numId w:val="1"/></w:numPr></w:pPr><w:r><w:t>First point</w:t></w:r></w:p>
<w:p><w:r><w:rPr><w:b/></w:rPr><w:t xml:space="preserve">Bold </w:t></w:r><w:r><w:rPr><w:b/></w:rPr><w:t>line</w:t></w:r></w:p>
<w:tbl><w:tr><w:tc><w:p><w:r><w:t>Cell text</w:t></w:r></w:p></w:tc></w:tr></w:tbl>
<w:p><w:r><w:br w:type="page"/></w:r></w:p>
<w:p><w:hyperlink><w:r><w:t>Linked text</w:t></w:r></w:hyperlink></w:p>
</w:body></w:document>"""
        val bytes = ByteArrayOutputStream().also { buffer ->
            ZipOutputStream(buffer).use { zip ->
                zip.putNextEntry(ZipEntry("word/document.xml"))
                zip.write(xml.toByteArray())
                zip.closeEntry()
            }
        }.toByteArray()
        val blocks = DocxReader.read(context, ByteArrayInputStream(bytes))

        assertEquals(DocBlock.Heading("Annual Report", 0), blocks[0])
        assertEquals(DocBlock.Heading("Summary", 1), blocks[1])
        assertEquals(DocBlock.Bullet("First point"), blocks[2])
        assertEquals(DocBlock.Paragraph("Bold line", bold = true), blocks[3])
        assertTrue(blocks.contains(DocBlock.Paragraph("Cell text")))
        assertTrue(blocks.contains(DocBlock.PageBreak))
        assertTrue(blocks.contains(DocBlock.Paragraph("Linked text")))

        val pdf = file("pdf")
        PdfBuilder.blocksToPdf(blocks, PageSize.A4, pdf)
        assertEquals(2, PdfPages(pdf).use { it.pageCount })
    }

    @Test
    fun wordToPdf_rejectsNonDocx() {
        val result = runCatching { DocxReader.read(context, ByteArrayInputStream("not a zip".toByteArray())) }
        assertTrue(result.isFailure)
    }

    // ---------- 3. Image Maker ----------

    @Test
    fun imageMaker_pdfPagesToImages() {
        val pdf = file("pdf")
        PdfBuilder.blocksToPdf(DocMarkup.parse("Pages", "one\n---\ntwo\n---\nthree"), PageSize.A4, pdf)
        PdfPages(pdf).use { pages ->
            assertEquals(3, pages.pageCount)
            for (scale in listOf(1.5f, 2f, 3f)) {
                val bitmap = pages.render(0, scale)
                assertEquals((595 * scale).roundToInt(), bitmap.width)
                for (format in listOf(Bitmap.CompressFormat.JPEG, Bitmap.CompressFormat.PNG)) {
                    val out = file("img")
                    out.outputStream().use { bitmap.compress(format, 90, it) }
                    assertTrue(BitmapFactory.decodeFile(out.path) != null)
                }
                bitmap.recycle()
            }
        }
    }

    @Test
    fun imageMaker_textCardsAllSizesAndStyles() {
        for (size in CardSize.entries) for (palette in CardPalette.entries) {
            val bitmap = TextImageRenderer.render("Hello\nWorld", size, palette, 72f, centered = true)
            assertEquals(size.width, bitmap.width)
            assertEquals(size.height, bitmap.height)
            bitmap.recycle()
        }
        // Very long text must shrink to fit rather than overflow or hang.
        val long = TextImageRenderer.render("word ".repeat(2000), CardSize.SQUARE, CardPalette.OCEAN, 160f, false)
        assertEquals(1080, long.width)
        long.recycle()
    }

    // ---------- 6. Image Scanner OCR ----------

    @Test
    fun scanner_ocrReadsText() = runBlocking {
        val card = TextImageRenderer.render("RECEIPT TOTAL 42", CardSize.WIDE, CardPalette.PAPER, 120f, true)
        val png = file("png")
        png.outputStream().use { card.compress(Bitmap.CompressFormat.PNG, 100, it) }
        card.recycle()
        val text = OcrEngine.fromUri(context, Uri.fromFile(png))
        assertTrue(text, text.contains("RECEIPT", ignoreCase = true))
    }

    // ---------- 9. Saving ----------

    @Test
    fun saving_toDeviceForEveryType() {
        val sources = listOf(
            OutputFile(file("pdf").apply { PdfBuilder.blocksToPdf(DocMarkup.parse("Save", "x"), PageSize.A4, this) }, "DSTest.pdf", Mime.PDF),
            OutputFile(file("docx").apply { outputStream().use { DocxWriter.write(DocMarkup.parse("Save", "x"), it) } }, "DSTest.docx", Mime.DOCX),
            OutputFile(file("txt").apply { writeText("hello") }, "DSTest.txt", Mime.TXT),
            OutputFile(File(imageUri(400, 300).path!!), "DSTest.jpg", Mime.JPG),
            OutputFile(File(imageUri(400, 300, Bitmap.CompressFormat.PNG).path!!), "DSTest.png", Mime.PNG)
        )
        for (source in sources) {
            val item = FileSaver.saveToDevice(context, source)
            saved += item.uri
            assertTrue(source.displayName, FileActions.exists(context, item.uri))
            val bytes = context.contentResolver.openInputStream(item.uri)!!.use { it.readBytes() }
            assertEquals(source.displayName, source.file.length(), bytes.size.toLong())
        }
        // Saving the same name twice must not overwrite.
        val again = FileSaver.saveToDevice(context, sources[0])
        saved += again.uri
        assertFalse(again.uri == saved[0])

        saved.toList().forEach { assertTrue(FileActions.delete(context, it)) }
        saved.forEach { assertFalse(FileActions.exists(context, it)) }
        saved.clear()
    }

    @Test
    fun saving_fullFlowThroughWorkViewModel() = runBlocking {
        val vm = withContext(Dispatchers.Main) { WorkViewModel(context as Application) }
        withContext(Dispatchers.Main) {
            vm.run("Working", "Suggested") {
                val pdf = FileUtils.workFile(context, "pdf")
                PdfBuilder.blocksToPdf(DocMarkup.parse("Flow", "body"), PageSize.A4, pdf)
                listOf(OutputFile(pdf, "x.pdf", Mime.PDF))
            }
        }
        withTimeout(30_000) { vm.state.first { it is WorkState.Ready } }
        val work = vm.pending.single().file
        withContext(Dispatchers.Main) {
            vm.consume()
            vm.applyName("My: Report?")
            assertEquals("My_ Report_.pdf", vm.pending.single().displayName)
            vm.saveToDevice()
        }
        val state = withTimeout(30_000) { vm.state.first { it is WorkState.Saved || it is WorkState.Failed } }
        assertTrue(state.toString(), state is WorkState.Saved)
        val item = (state as WorkState.Saved).items.single()
        saved += item.uri
        assertTrue(item.name.startsWith("My_ Report_"))
        assertFalse("working copy deleted after save", work.exists())
        assertTrue(RecentFilesStore.files.value.any { it.uri == item.uri.toString() })
        RecentFilesStore.remove(item.uri.toString())
    }

    // ---------- 10. Recent files ----------

    @Test
    fun recentFiles_addDedupRemove() {
        val before = RecentFilesStore.files.value
        val a = RecentFile("content://test/a", "a.pdf", Mime.PDF, 10, 1, "Documents")
        RecentFilesStore.add(listOf(a))
        RecentFilesStore.add(listOf(a.copy(savedAt = 2)))
        assertEquals(1, RecentFilesStore.files.value.count { it.uri == a.uri })
        assertEquals(2L, RecentFilesStore.files.value.first().savedAt)
        RecentFilesStore.remove(a.uri)
        assertEquals(before, RecentFilesStore.files.value)
    }

    @Test
    fun utils_namesAndSizes() {
        assertEquals("a_b_c", FileUtils.sanitize("a/b:c"))
        assertEquals("DocStudio", FileUtils.sanitize("   "))
        assertEquals("1.5 KB", FileUtils.formatSize(1536))
        assertEquals("—", FileUtils.formatSize(-1))
        assertTrue(FileUtils.isPlainText(context, Uri.fromFile(file("txt").apply { writeText("x") }), "notes.txt"))
    }
}
