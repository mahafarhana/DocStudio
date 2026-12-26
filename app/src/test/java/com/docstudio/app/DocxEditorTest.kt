package com.docstudio.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.docstudio.app.engine.DocxEditor
import com.docstudio.app.storage.FileUtils
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** Changing words in a Word file without touching anything else. */
@RunWith(AndroidJUnit4::class)
class DocxEditorTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val picture = ByteArray(5000) { (it * 31).toByte() }

    private fun run(text: String, props: String = "") = "<w:r>$props<w:t>$text</w:t></w:r>"
    private fun par(vararg runs: String) = "<w:p><w:pPr><w:tabs><w:tab w:val=\"left\" w:pos=\"9\"/></w:tabs></w:pPr>${runs.joinToString("")}</w:p>"
    private fun xml(body: String) = "<?xml version=\"1.0\"?><w:document xmlns:w=\"w\"><w:body>$body<w:sectPr/></w:body></w:document>"

    private fun docx(body: String, vararg more: Pair<String, String>): File {
        val file = FileUtils.workFile(context, "docx")
        ZipOutputStream(file.outputStream()).use { zip ->
            fun put(name: String, data: ByteArray) { zip.putNextEntry(ZipEntry(name)); zip.write(data); zip.closeEntry() }
            put("[Content_Types].xml", "<Types/>".toByteArray())
            put("word/document.xml", xml(body).toByteArray())
            put("word/media/image1.png", picture)
            more.forEach { put(it.first, it.second.toByteArray()) }
        }
        return file
    }

    private fun edit(file: File, change: (MutableList<String>) -> Unit): File {
        val editor = DocxEditor.open(context, file)
        val out = FileUtils.workFile(context, "docx")
        out.outputStream().use { editor.save(editor.texts.toMutableList().also(change), it) }
        return out
    }

    private fun part(file: File, name: String = "word/document.xml") = ZipFile(file).use { it.getInputStream(it.getEntry(name)).readBytes() }
    private fun body(file: File) = part(file).decodeToString().substringAfter("<w:body>").substringBefore("<w:sectPr/>")
    private fun texts(body: String) = DocxEditor.open(context, docx(body)).texts
    private val keep = "<w:t xml:space=\"preserve\">"

    @Test fun oneWordChangesAndTheRestIsUntouched() {
        val title = par(run("Dr. Rahman", "<w:rPr><w:b/></w:rPr>"))
        val out = edit(docx(title + par(run("Assistant Professor", "<w:rPr><w:sz w:val=\"20\"/></w:rPr>")))) { it[1] = "Associate Professor" }
        assertEquals(title + par("<w:r><w:rPr><w:sz w:val=\"20\"/></w:rPr>${keep}Associate Professor</w:t></w:r>"), body(out))
    }
    @Test fun picturesStayIdentical() = assertArrayEquals(picture, part(edit(docx(par(run("a")))) { it[0] = "b" }, "word/media/image1.png"))
    @Test fun nothingChangedGivesTheSameXml() = par(run("a &amp; b"), run("c")).let { assertEquals(it, body(edit(docx(it)) {})) }

    @Test fun changeStaysInsideTheBoldWord() {
        val bold = "<w:rPr><w:b/></w:rPr>"
        val out = edit(docx(par(run("I know "), run("Farhana", bold), run(" well")))) { it[0] = "I know Fatima well" }
        assertEquals(listOf("I know Fatima well"), DocxEditor.open(context, out).texts)
        assertTrue(body(out), body(out).contains("$bold${keep}Fatima</w:t>"))
        assertTrue(body(out).contains("<w:t>I know </w:t>"))
    }
    @Test fun changeAcrossSeveralRuns() {
        val out = edit(docx(par(run("one "), run("two "), run("three")))) { it[0] = "one 2 and 3" }
        assertEquals(listOf("one 2 and 3"), DocxEditor.open(context, out).texts)
    }
    @Test fun wordsAddedAtBothEnds() {
        val out = edit(docx(par(run("b"), run("c")))) { it[0] = "a b" + "c d" }
        assertEquals(listOf("a bc d"), DocxEditor.open(context, out).texts)
    }
    @Test fun repeatedLettersAreNotLost() {
        for ((from, to) in listOf("aaa" to "aa", "aa" to "aaaa", "abab" to "ab", "" + "x" to "xx")) {
            val out = edit(docx(par(run(from.take(1)), run(from.drop(1))))) { it[0] = to }
            assertEquals(listOf(to), DocxEditor.open(context, out).texts)
        }
    }
    @Test fun textCanBeDeleted() {
        val out = edit(docx(par(run("gone")) + par(run("stays")))) { it[0] = "" }
        assertEquals(listOf("stays"), DocxEditor.open(context, out).texts)
    }

    @Test fun tabsAndBreaksSeparateFields() =
        assertEquals(listOf("Name: Rahim", "Date: 26 Dec", "Dhaka"), texts(par(run("Name: Rahim"), "<w:r><w:tab/></w:r>", run("Date: 26 Dec"), "<w:r><w:br/></w:r>", run("Dhaka"))))
    @Test fun emptyParagraphsAreNotOffered() = assertEquals(listOf("a"), texts("<w:p/>" + par() + par(run(" ")) + par(run("a"))))
    @Test fun specialCharactersReadAndWritten() {
        val file = docx(par(run("A &amp; B &lt;c&gt; &#8217;&#x9;x")))
        assertEquals(listOf("A & B <c> ’\tx"), DocxEditor.open(context, file).texts)
        assertEquals(listOf("<b> & \"q\""), DocxEditor.open(context, edit(file) { it[0] = "<b> & \"q\"" }).texts)
    }
    @Test fun newLineBecomesALineBreak() {
        val out = edit(docx(par(run("ab")))) { it[0] = "a\nb" }
        assertTrue(body(out), body(out).contains("a</w:t><w:br/>${keep}b</w:t>"))
        assertEquals(listOf("a", "b"), DocxEditor.open(context, out).texts)
    }
    @Test fun controlCharactersAreDropped() = assertEquals(listOf("xy"), DocxEditor.open(context, edit(docx(par(run("a")))) { it[0] = "x\u0001\u000By" }).texts)
    @Test fun bengaliAndEmoji() {
        val out = edit(docx(par(run("ঢাকা 😀 ok")))) { it[0] = "সিলেট 😁 ok" }
        assertEquals(listOf("সিলেট 😁 ok"), DocxEditor.open(context, out).texts)
    }
    @Test fun textBoxInsideParagraph() {
        val box = "<w:r><mc:AlternateContent><mc:Choice><w:txbxContent>${par(run("box"))}</w:txbxContent></mc:Choice>" +
            "<mc:Fallback><w:txbxContent>${par(run("box"))}</w:txbxContent></mc:Fallback></mc:AlternateContent></w:r>"
        assertEquals(listOf("before", "box", "after").sorted(), texts(par(run("before")) + par(box, run("after"))).sorted())
    }
    @Test fun headersAndFootersCanBeEdited() {
        val header = "<w:hdr>${par(run("Old name"))}</w:hdr>"
        val out = edit(docx(par(run("x")), "word/header1.xml" to header)) { assertEquals("Old name", it[1]); it[1] = "New name" }
        assertTrue(part(out, "word/header1.xml").decodeToString().contains("New name"))
        assertEquals(par(run("x")), body(out))
    }
    @Test fun otherFilesAreRefused() {
        val text = FileUtils.workFile(context, "docx").apply { writeText("not a zip") }
        assertEquals(context.getString(R.string.error_invalid_docx), assertThrows(IOException::class.java) { DocxEditor.open(context, text) }.message)
        val zip = FileUtils.workFile(context, "docx")
        ZipOutputStream(zip.outputStream()).use { it.putNextEntry(ZipEntry("a.txt")); it.closeEntry() }
        assertThrows(IOException::class.java) { DocxEditor.open(context, zip) }
    }
}
