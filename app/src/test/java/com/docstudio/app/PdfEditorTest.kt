package com.docstudio.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.docstudio.app.engine.CompressLevel
import com.docstudio.app.engine.PageRef
import com.docstudio.app.engine.PdfEditor
import com.docstudio.app.engine.PdfPasswordException
import com.docstudio.app.engine.PdfRestrictedException
import com.docstudio.app.storage.FileUtils
import com.docstudio.app.ui.base.ErrorMessages
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import com.tom_roush.pdfbox.pdmodel.interactive.action.PDActionGoTo
import com.tom_roush.pdfbox.pdmodel.interactive.action.PDActionURI
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageFitDestination
import com.tom_roush.pdfbox.text.PDFTextStripper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Joining, protecting, compressing, stamping and signing existing PDFs. */
@RunWith(AndroidJUnit4::class)
class PdfEditorTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private fun work() = FileUtils.workFile(context, "pdf")

    /** Pages of 400 × 600 points, each with its own text. */
    private fun pdf(vararg texts: String, rotation: Int = 0, more: (PDDocument) -> Unit = {}): File = work().also { file ->
        PDDocument().use { doc ->
            texts.forEach { text ->
                val page = PDPage(PDRectangle(400f, 600f)).also { it.rotation = rotation }
                doc.addPage(page)
                PDPageContentStream(doc, page).use {
                    it.beginText(); it.setFont(PDType1Font.HELVETICA, 14f); it.newLineAtOffset(40f, 500f); it.showText(text); it.endText()
                }
            }
            more(doc)
            doc.save(file)
        }
    }

    private fun photo(size: Int): Bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).also { bitmap ->
        val random = java.util.Random(4)
        val pixels = IntArray(size * size) { i -> Color.rgb((i % size) * 255 / size, (i / size) * 255 / size, 90 + random.nextInt(60)) }
        bitmap.setPixels(pixels, 0, size, 0, 0, size, size)
    }

    private fun withPhoto(size: Int = 1800) = pdf("Photo page") { doc ->
        val image = JPEGFactory.createFromImage(doc, photo(size), 0.98f)
        PDPageContentStream(doc, doc.getPage(0), PDPageContentStream.AppendMode.APPEND, true).use { it.drawImage(image, 40f, 60f, 300f, 300f) }
    }

    private fun texts(file: File, password: String = ""): List<String> = PDDocument.load(file, password).use { doc ->
        (1..doc.numberOfPages).map { n -> PDFTextStripper().apply { startPage = n; endPage = n }.getText(doc).trim() }
    }

    private fun assemble(files: List<File>, vararg pages: PageRef) = work().also { PdfEditor.assemble(files, pages.toList(), it) }

    @Test fun joinsReordersAndDeletesPages() {
        val out = assemble(listOf(pdf("A1", "A2", "A3"), pdf("B1")), PageRef(1, 1, 0), PageRef(2, 0, 2), PageRef(3, 0, 0))
        assertEquals(listOf("B1", "A3", "A1"), texts(out))
    }
    @Test fun samePageCanBeUsedTwice() = assertEquals(listOf("A", "A"), texts(assemble(listOf(pdf("A")), PageRef(1, 0, 0), PageRef(2, 0, 0))))
    @Test fun rotationIsAddedToThePagesOwn() {
        val out = assemble(listOf(pdf("A", rotation = 270)), PageRef(1, 0, 0, 180), PageRef(2, 0, 0))
        PDDocument.load(out).use { assertEquals(listOf(90, 270), it.pages.map { p -> p.rotation }) }
    }
    @Test fun deletedPageIsReallyGone() {
        // A link to the deleted page, and a form field on it, must not carry it into the new file.
        val source = pdf("Public", "SECRET") { doc ->
            val link = PDAnnotationLink().apply {
                rectangle = PDRectangle(10f, 10f, 50f, 20f)
                action = PDActionGoTo().apply { destination = PDPageFitDestination().apply { page = doc.getPage(1) } }
            }
            val web = PDAnnotationLink().apply {
                rectangle = PDRectangle(10f, 40f, 50f, 20f); action = PDActionURI().apply { uri = "https://example.com" }; page = doc.getPage(0)
            }
            doc.getPage(0).annotations = listOf(link, web)
        }
        PDDocument.load(assemble(listOf(source), PageRef(1, 0, 0))).use { doc ->
            val pages = doc.document.objects.count { (it.`object` as? COSDictionary)?.getNameAsString(COSName.TYPE) == "Page" }
            assertEquals(1, pages)
            assertEquals("the web link stays", 1, doc.getPage(0).annotations.size)
        }
    }

    @Test fun protectAndRemovePassword() {
        val locked = work().also { PdfEditor.protect(pdf("Hello"), "sécret 1", it) }
        assertTrue(PdfEditor.isLocked(locked))
        assertEquals(listOf("Hello"), texts(locked, "sécret 1"))
        assertThrows(PdfPasswordException::class.java) { PdfEditor.removePassword(locked, "wrong", work()) }
        val open = work().also { PdfEditor.removePassword(locked, "sécret 1", it) }
        assertFalse(PdfEditor.isLocked(open)); assertEquals(listOf("Hello"), texts(open))
    }
    @Test fun lockedPdfIsRefusedByTheOtherTools() {
        val locked = work().also { PdfEditor.protect(pdf("Hello"), "p", it) }
        assertThrows(PdfPasswordException::class.java) { assemble(listOf(locked), PageRef(1, 0, 0)) }
        assertThrows(PdfPasswordException::class.java) { PdfEditor.stamp(locked, "x", true, work()) }
        assertThrows(PdfPasswordException::class.java) { PdfEditor.compress(locked, CompressLevel.BALANCED, work()) }
        assertEquals(context.getString(R.string.error_pdf_locked), ErrorMessages.of(context, PdfPasswordException()))
    }
    @Test fun ownersRestrictionsAreRespected() {
        val file = pdf("Read only") { doc ->
            doc.protect(StandardProtectionPolicy("owner", "", AccessPermission().apply { setCanModify(false) }).apply { encryptionKeyLength = 128 })
        }
        assertFalse(PdfEditor.isLocked(file))
        assertThrows(PdfRestrictedException::class.java) { PdfEditor.stamp(file, "x", false, work()) }
    }

    @Test fun compressShrinksPicturesAndKeepsText() {
        val source = withPhoto()
        val sizes = CompressLevel.entries.map { level -> work().also { assertTrue("$level", PdfEditor.compress(source, level, it)) }.length() }
        assertTrue("$sizes from ${source.length()}", sizes[0] > sizes[1] && sizes[1] > sizes[2] && sizes[2] < source.length() / 4)
        assertEquals(listOf("Photo page"), texts(work().also { PdfEditor.compress(source, CompressLevel.SMALLEST, it) }))
    }
    @Test fun compressReportsWhenItCannotHelp() {
        val small = work().also { PdfEditor.compress(withPhoto(900), CompressLevel.SMALLEST, it) }
        assertFalse(PdfEditor.compress(small, CompressLevel.LIGHT, work()))
    }

    @Test fun pageNumbersAreText() {
        val out = work().also { PdfEditor.stamp(pdf("A", "B"), null, true, it) }
        assertEquals(listOf("A 1 / 2", "B 2 / 2"), texts(out).map { it.replace(Regex("\\s+"), " ") })
    }
    @Test fun watermarkInAnyLanguageKeepsTheText() {
        val out = work().also { PdfEditor.stamp(pdf("A", "B"), "গোপনীয় 🔒", false, it) }
        assertEquals(listOf("A", "B"), texts(out))
        PDDocument.load(out).use { doc -> assertTrue(doc.pages.all { it.resources.xObjectNames.any() }) }
    }
}
