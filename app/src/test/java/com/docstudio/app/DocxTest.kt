package com.docstudio.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.docstudio.app.engine.DocBlock
import com.docstudio.app.engine.DocBlock.Bullet
import com.docstudio.app.engine.DocBlock.Heading
import com.docstudio.app.engine.DocBlock.PageBreak
import com.docstudio.app.engine.DocBlock.Paragraph
import com.docstudio.app.engine.DocxReader
import com.docstudio.app.engine.DocxWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.xml.parsers.DocumentBuilderFactory

@RunWith(AndroidJUnit4::class)
class DocxTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun zip(name: String, content: String) = ByteArrayOutputStream().also { buffer ->
        ZipOutputStream(buffer).use { it.putNextEntry(ZipEntry(name)); it.write(content.toByteArray()); it.closeEntry() }
    }.toByteArray()

    private fun read(body: String): List<DocBlock> = DocxReader.read(
        context, ByteArrayInputStream(zip("word/document.xml", "<w:document xmlns:w=\"w\" xmlns:mc=\"mc\"><w:body>$body</w:body></w:document>"))
    )

    private fun write(vararg blocks: DocBlock) = ByteArrayOutputStream().also { DocxWriter.write(blocks.toList(), it) }.toByteArray()
    private fun roundTrip(vararg blocks: DocBlock) = DocxReader.read(context, ByteArrayInputStream(write(*blocks)))
    private fun entries(bytes: ByteArray) = ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
        generateSequence { zip.nextEntry }.associate { it.name to zip.readBytes().decodeToString() }
    }
    private fun run(text: String, props: String = "") = "<w:r><w:rPr>$props</w:rPr><w:t>$text</w:t></w:r>"

    // ---- writer ----
    @Test fun writer_hasRequiredParts() =
        assertEquals(listOf("[Content_Types].xml", "_rels/.rels", "word/document.xml"), entries(write(Paragraph("x"))).keys.toList())
    @Test fun writer_everyPartIsWellFormedXml() {
        val parts = entries(write(Heading("a<b>&\"c\"", 0), Paragraph("t\tn\nx\u0001\uFFFF"), Bullet("'q'"), PageBreak))
        parts.values.forEach { DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(it.byteInputStream()) }
    }
    @Test fun writer_doesNotCloseCallersStream() {
        var closed = false
        DocxWriter.write(emptyList(), object : ByteArrayOutputStream() { override fun close() { closed = true } })
        assertEquals(false, closed)
    }

    // ---- round trips ----
    @Test fun roundTrip_empty() = assertEquals(emptyList<DocBlock>(), roundTrip())
    @Test fun roundTrip_headingLevels() =
        assertEquals(listOf(Heading("a", 0), Heading("b", 1), Heading("c", 2)), roundTrip(Heading("a", 0), Heading("b", 1), Heading("c", 2)))
    @Test fun roundTrip_boldAndPlain() =
        assertEquals(listOf(Paragraph("b", true), Paragraph("p")), roundTrip(Paragraph("b", true), Paragraph("p")))
    @Test fun roundTrip_bullet() = assertEquals(listOf(Bullet("x")), roundTrip(Bullet("x")))
    @Test fun roundTrip_blankLinesKept() = assertEquals(listOf(Paragraph("a"), Paragraph(""), Paragraph("b")), roundTrip(Paragraph("a"), Paragraph(""), Paragraph("b")))
    @Test fun roundTrip_pageBreak() = assertEquals(listOf(Paragraph("a"), PageBreak, Paragraph("b")), roundTrip(Paragraph("a"), PageBreak, Paragraph("b")))
    @Test fun roundTrip_specialCharacters() = assertEquals(listOf(Paragraph("<a> & \"b\" 'c'")), roundTrip(Paragraph("<a> & \"b\" 'c'")))
    @Test fun roundTrip_tabsNewlinesAndSpaces() = assertEquals(listOf(Paragraph("  a\tb\nc  ")), roundTrip(Paragraph("  a\tb\nc  ")))
    @Test fun roundTrip_controlCharactersDropped() = assertEquals(listOf(Paragraph("ab")), roundTrip(Paragraph("a\u0000\u0007\r\uFFFEb")))
    @Test fun roundTrip_unicode() = assertEquals(listOf(Paragraph("বাংলা 😀 é 漢字")), roundTrip(Paragraph("বাংলা 😀 é 漢字")))
    @Test fun roundTrip_largeDocument() {
        val blocks = Array<DocBlock>(3000) { Paragraph("line $it") }
        assertEquals(blocks.toList(), roundTrip(*blocks))
    }

    // ---- reader: files made by Word and others ----
    @Test fun reader_headingStyles() = assertEquals(
        listOf(Heading("x", 0), Heading("x", 1), Heading("x", 2), Heading("x", 2)),
        read(listOf("Title", "Heading1", "Heading2", "Heading5").joinToString("") { "<w:p><w:pPr><w:pStyle w:val=\"$it\"/></w:pPr>${run("x")}</w:p>" }))
    @Test fun reader_listStyleIsBullet() =
        assertEquals(listOf(Bullet("x")), read("<w:p><w:pPr><w:pStyle w:val=\"ListParagraph\"/></w:pPr>${run("x")}</w:p>"))
    @Test fun reader_joinsRuns() = assertEquals(listOf(Paragraph("ab")), read("<w:p>${run("a")}${run("b")}</w:p>"))
    @Test fun reader_partlyBoldIsNotBold() = assertEquals(listOf(Paragraph("ab")), read("<w:p>${run("a", "<w:b/>")}${run("b")}</w:p>"))
    @Test fun reader_boldSwitchedOff() =
        listOf("0", "false", "off").forEach { assertEquals(listOf(Paragraph("a")), read("<w:p>${run("a", "<w:b w:val=\"$it\"/>")}</w:p>")) }
    @Test fun reader_lineBreakAndTab() =
        assertEquals(listOf(Paragraph("a\nb\tc")), read("<w:p><w:r><w:t>a</w:t><w:br/><w:t>b</w:t><w:tab/><w:t>c</w:t></w:r></w:p>"))
    @Test fun reader_deletedTrackedTextIgnored() =
        assertEquals(listOf(Paragraph("kept")), read("<w:p><w:del><w:r><w:delText>gone</w:delText></w:r></w:del>${run("kept")}</w:p>"))
    @Test fun reader_missingDocumentXml() {
        assertThrows(IOException::class.java) { DocxReader.read(context, ByteArrayInputStream(zip("other.xml", "<a/>"))) }
    }
    @Test fun reader_emptyStream() {
        assertThrows(IOException::class.java) { DocxReader.read(context, ByteArrayInputStream(ByteArray(0))) }
    }
    @Test fun reader_malformedXmlFails() {
        assertThrows(Exception::class.java) { DocxReader.read(context, ByteArrayInputStream(zip("word/document.xml", "<w:document><w:p></w:x></w:document>"))) }
    }
    @Test fun reader_tabStopDefinitionsAreNotText() = assertEquals(
        listOf(Paragraph("a")),
        read("<w:p><w:pPr><w:tabs><w:tab w:val=\"left\" w:pos=\"720\"/></w:tabs></w:pPr>${run("a")}</w:p>"))
    @Test fun reader_pageBreakBeforeTextInSameParagraph() = assertEquals(
        listOf(PageBreak, Paragraph("next")), read("<w:p><w:r><w:br w:type=\"page\"/></w:r>${run("next")}</w:p>"))
    @Test fun reader_textBoxFallbackNotDuplicated() {
        val box = "<w:txbxContent><w:p>${run("box")}</w:p></w:txbxContent>"
        val text = read("<w:p><w:r><mc:AlternateContent><mc:Choice>$box</mc:Choice><mc:Fallback>$box</mc:Fallback></mc:AlternateContent></w:r></w:p>").toString()
        assertEquals(text, 1, Regex("box").findAll(text).count())
    }
    @Test fun reader_numIdZeroMeansNoList() = assertEquals(
        listOf(Paragraph("a")), read("<w:p><w:pPr><w:numPr><w:numId w:val=\"0\"/></w:numPr></w:pPr>${run("a")}</w:p>"))
    @Test fun reader_paragraphMarkSizeDoesNotMakeHeading() = assertEquals(
        listOf(Paragraph("a")), read("<w:p><w:pPr><w:rPr><w:sz w:val=\"48\"/></w:rPr></w:pPr>${run("a", "<w:sz w:val=\"22\"/>")}</w:p>"))

    // ---- edge cases of the fixes ----
    private val pageBreak = "<w:r><w:br w:type=\"page\"/></w:r>"
    @Test fun reader_pageBreakBetweenTextInOneParagraph() =
        assertEquals(listOf(Paragraph("a", true), PageBreak, Paragraph("b")), read("<w:p>${run("a", "<w:b/>")}$pageBreak${run("b")}</w:p>"))
    @Test fun reader_pageBreakAfterText() =
        assertEquals(listOf(Paragraph("a"), PageBreak, Paragraph("b")), read("<w:p>${run("a")}$pageBreak</w:p><w:p>${run("b")}</w:p>"))
    @Test fun reader_listRemovedFromListStyledParagraph() = assertEquals(listOf(Paragraph("a")), read(
        "<w:p><w:pPr><w:pStyle w:val=\"ListParagraph\"/><w:numPr><w:numId w:val=\"0\"/></w:numPr></w:pPr>${run("a")}</w:p>"))
    @Test fun reader_textAfterTextBoxKept() = assertEquals("[Paragraph(text=boxafter, bold=false, compact=false)]", read(
        "<w:p><w:r><mc:AlternateContent><mc:Choice><w:p>${run("box")}</w:p></mc:Choice><mc:Fallback><w:p>${run("box")}</w:p></mc:Fallback></mc:AlternateContent></w:r>${run("after")}</w:p>").toString())
    @Test fun reader_realTabStillReadWhenStopsDefined() = assertEquals(listOf(Paragraph("a\tb")), read(
        "<w:p><w:pPr><w:tabs><w:tab w:val=\"left\"/></w:tabs></w:pPr>${run("a")}<w:r><w:tab/></w:r>${run("b")}</w:p>"))
}
