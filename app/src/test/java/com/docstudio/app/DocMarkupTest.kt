package com.docstudio.app

import com.docstudio.app.engine.DocBlock
import com.docstudio.app.engine.DocBlock.Bullet
import com.docstudio.app.engine.DocBlock.Heading
import com.docstudio.app.engine.DocBlock.PageBreak
import com.docstudio.app.engine.DocBlock.Paragraph
import com.docstudio.app.engine.DocMarkup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DocMarkupTest {
    private fun one(line: String): DocBlock = DocMarkup.parse("", line).single()

    @Test fun parse_emptyInputGivesNoBlocks() = assertEquals(emptyList<DocBlock>(), DocMarkup.parse("", ""))
    @Test fun parse_blankTitleIsIgnored() = assertEquals(listOf(Paragraph("x")), DocMarkup.parse("   ", "x"))
    @Test fun parse_titleIsTrimmedLevel0() = assertEquals(listOf(Heading("T", 0)), DocMarkup.parse("  T ", ""))
    @Test fun parse_heading() = assertEquals(Heading("Intro", 1), one("# Intro"))
    @Test fun parse_subHeading() = assertEquals(Heading("Part", 2), one("## Part"))
    @Test fun parse_hashWithoutSpaceIsText() = assertEquals(Paragraph("#tag"), one("#tag"))
    @Test fun parse_threeHashesAreText() = assertEquals(Paragraph("### deep"), one("### deep"))
    @Test fun parse_dashBullet() = assertEquals(Bullet("milk"), one("- milk"))
    @Test fun parse_starBullet() = assertEquals(Bullet("milk"), one("* milk"))
    @Test fun parse_dashWithoutSpaceIsText() = assertEquals(Paragraph("-5 degrees"), one("-5 degrees"))
    @Test fun parse_boldLine() = assertEquals(Paragraph("Note", bold = true), one("**Note**"))
    @Test fun parse_onlyAsterisksIsNotBold() = assertEquals(Paragraph("****"), one("****"))
    @Test fun parse_pageBreakToleratesSpaces() = assertEquals(PageBreak, one("  ---  "))
    @Test fun parse_fourDashesIsText() = assertEquals(Paragraph("----"), one("----"))
    @Test fun parse_windowsLineEndings() =
        assertEquals(listOf(Paragraph("a"), Paragraph("b")), DocMarkup.parse("", "a\r\nb"))
    @Test fun parse_dropsTrailingBlankLinesOnly() =
        assertEquals(listOf(Paragraph(""), Paragraph("a"), Paragraph(""), Paragraph("b")), DocMarkup.parse("", "\na\n\nb\n\n \n"))
    @Test fun parse_keepsLeadingIndent() = assertEquals(Paragraph("  code"), one("  code  "))

    @Test fun parse_twoBoldSpansInOneLineAreNotOneBoldLine() {
        val block = one("**Note** see **this**") as Paragraph
        assertFalse("stray ** left inside: ${block.text}", block.bold && "**" in block.text)
    }

    @Test fun toEditor_splitsTitleFromBody() =
        assertEquals("T" to "# H\n## S\n- b\n**B**\np\n---", DocMarkup.toEditor(
            listOf(Heading("T", 0), Heading("H", 1), Heading("S", 2), Bullet("b"), Paragraph("B", true), Paragraph("p"), PageBreak)))
    @Test fun toEditor_withoutTitle() = assertEquals("" to "p", DocMarkup.toEditor(listOf(Paragraph("p"))))
    @Test fun toEditor_emptyList() = assertEquals("" to "", DocMarkup.toEditor(emptyList()))
    @Test fun toEditor_blankBoldHasNoMarkers() = assertEquals("" to " ", DocMarkup.toEditor(listOf(Paragraph(" ", true))))
    @Test fun toEditor_laterTitleBecomesHeading() =
        assertEquals("" to "p\n# T", DocMarkup.toEditor(listOf(Paragraph("p"), Heading("T", 0))))
    @Test fun toEditor_roundTrips() {
        val body = "# H\n\n- a\n**b**\n---\n## S\nend"
        assertEquals("T" to body, DocMarkup.toEditor(DocMarkup.parse("T", body)))
    }
    @Test fun toEditor_multiLineBoldStaysBold() {
        val (_, body) = DocMarkup.toEditor(listOf(Paragraph("one\ntwo", bold = true)))
        assertTrue(body, DocMarkup.parse("", body).all { it is Paragraph && it.bold })
    }

    @Test fun plainText_stripsMarkup() =
        assertEquals("H\n• b\nB\n", DocMarkup.toPlainText(listOf(Heading("H", 1), Bullet("b"), Paragraph("B", true), PageBreak)))
    @Test fun hasContent_falseForBlankBlocks() =
        assertFalse(DocMarkup.hasContent(listOf(Heading(" ", 1), Bullet(""), Paragraph("\t"), PageBreak)))
    @Test fun hasContent_falseForEmpty() = assertFalse(DocMarkup.hasContent(emptyList()))
    @Test fun hasContent_trueForAnyText() {
        assertTrue(DocMarkup.hasContent(listOf(PageBreak, Bullet("x"))))
        assertTrue(DocMarkup.hasContent(listOf(Heading("x", 2))))
        assertTrue(DocMarkup.hasContent(listOf(Paragraph("x"))))
    }
}
