package com.docstudio.app

import com.docstudio.app.data.FileKind
import com.docstudio.app.data.Mime
import com.docstudio.app.engine.BengaliText
import com.docstudio.app.engine.DocBlock
import com.docstudio.app.engine.DocBlock.Paragraph
import com.docstudio.app.engine.PdfTextExtractor
import com.docstudio.app.storage.FileUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** File-name helpers, MIME classification, Bengali repair and PDF text → blocks. Pure JVM. */
class TextLogicTest {
    // ---- names ----
    @Test fun baseName_simple() = assertEquals("report", FileUtils.baseName("report.pdf"))
    @Test fun baseName_onlyLastExtensionRemoved() = assertEquals("a.tar", FileUtils.baseName("a.tar.gz"))
    @Test fun baseName_withoutExtension() = assertEquals("README", FileUtils.baseName("README"))
    @Test fun extension_isLowercased() = assertEquals("pdf", FileUtils.extension("A.PDF"))
    @Test fun extension_missing() = assertEquals("", FileUtils.extension("README"))
    @Test fun extension_trailingDot() = assertEquals("", FileUtils.extension("a."))
    @Test fun sanitize_replacesEveryForbiddenCharacter() =
        assertEquals("a_b_c_d_e_f_g_h_i_j_k_l_m", FileUtils.sanitize("a\\b/c:d*e?f\"g<h>i|j\nk\rl\tm"))
    @Test fun sanitize_trims() = assertEquals("a b", FileUtils.sanitize("  a b "))
    @Test fun sanitize_blankFallsBack() = assertEquals("DocStudio", FileUtils.sanitize(""))
    @Test fun sanitize_keepsUnicode() = assertEquals("পিতার নাম", FileUtils.sanitize("পিতার নাম"))
    @Test fun sanitize_blocksPathTraversal() = assertFalse(FileUtils.sanitize("../../etc/passwd").contains('/'))
    @Test fun sanitize_limitsLength() = assertEquals(120, FileUtils.sanitize("x".repeat(500)).length)
    @Test fun sanitize_doesNotCutAnEmojiInHalf() =
        assertFalse(FileUtils.sanitize("x".repeat(119) + "\uD83D\uDE00").last().isHighSurrogate())
    @Test fun sanitize_bengaliNameFitsFilesystemLimit() {
        val bytes = (FileUtils.sanitize("ক".repeat(200)) + ".docx").toByteArray().size
        assertTrue("$bytes bytes; ext4/f2fs allow 255", bytes <= 255)
    }
    @Test fun timestampName_format() =
        assertTrue(FileUtils.timestampName("Scan").matches(Regex("Scan_\\d{8}_\\d{6}")))

    // ---- sizes ----
    @Test fun size_unknown() = assertEquals("—", FileUtils.formatSize(-1))
    @Test fun size_zero() = assertEquals("0 B", FileUtils.formatSize(0))
    @Test fun size_bytesUpperEdge() = assertEquals("1023 B", FileUtils.formatSize(1023))
    @Test fun size_exactKb() = assertEquals("1.0 KB", FileUtils.formatSize(1024))
    @Test fun size_exactMb() = assertEquals("1.0 MB", FileUtils.formatSize(1L shl 20))
    @Test fun size_exactGb() = assertEquals("1.0 GB", FileUtils.formatSize(1L shl 30))
    @Test fun size_terabytesStayInGb() = assertEquals("1024.0 GB", FileUtils.formatSize(1L shl 40))
    @Test fun size_justBelowMbRollsOver() = assertEquals("1.0 MB", FileUtils.formatSize((1L shl 20) - 1))

    // ---- FileKind ----
    @Test fun kind_pdf() = assertEquals(FileKind.PDF, FileKind.of(Mime.PDF))
    @Test fun kind_images() = listOf(Mime.JPG, Mime.PNG, "image/webp").forEach { assertEquals(FileKind.IMAGE, FileKind.of(it)) }
    @Test fun kind_documents() = listOf(Mime.DOCX, Mime.DOC, Mime.TXT, "text/csv").forEach { assertEquals(FileKind.DOC, FileKind.of(it)) }
    @Test fun kind_other() = listOf("", "video/mp4", "application/zip").forEach { assertEquals(FileKind.OTHER, FileKind.of(it)) }

    // ---- Bengali ----
    @Test fun bengali_movesPreBaseI() = assertEquals("পিতার", BengaliText.toLogicalOrder("িপতার"))
    @Test fun bengali_movesPreBaseAi() = assertEquals("কৈ", BengaliText.toLogicalOrder("ৈক"))
    @Test fun bengali_joinsO() = assertEquals("কো", BengaliText.toLogicalOrder("েকা"))
    @Test fun bengali_joinsAu() = assertEquals("মৌ", BengaliText.toLogicalOrder("েমৗ"))
    @Test fun bengali_movesPastConjunct() = assertEquals("ক্ষে", BengaliText.toLogicalOrder("েক্ষ"))
    @Test fun bengali_logicalTextUntouched() = assertEquals("আমেরিকা কেমন", BengaliText.toLogicalOrder("আমেরিকা কেমন"))
    @Test fun bengali_loneSignIsKept() = assertEquals("ি", BengaliText.toLogicalOrder("ি"))
    @Test fun bengali_signBeforeLatinIsKept() = assertEquals("িabc", BengaliText.toLogicalOrder("িabc"))
    @Test fun bengali_oneBrokenLineDoesNotCorruptCorrectLines() =
        assertEquals("পিতার\nপিতার", BengaliText.toLogicalOrder("পিতার\nিপতার"))

    // ---- PDF text → blocks ----
    @Test fun toBlocks_none() = assertEquals(emptyList<DocBlock>(), PdfTextExtractor.toBlocks(emptyList(), true))
    @Test fun toBlocks_pageBreakBetweenPagesOnly() = assertEquals(
        listOf(Paragraph("a", compact = true), DocBlock.PageBreak, Paragraph("b", compact = true)),
        PdfTextExtractor.toBlocks(listOf("a", "b"), true))
    @Test fun toBlocks_blankLineWhenBreaksDisabled() = assertEquals(
        listOf(Paragraph("a", compact = true), Paragraph(""), Paragraph("b", compact = true)),
        PdfTextExtractor.toBlocks(listOf("a", "b"), false))
    @Test fun toBlocks_allNewlineStyles() =
        assertEquals(listOf("a", "b", "c", "d"), PdfTextExtractor.toBlocks(listOf("a\r\nb\rc\nd  "), true).map { (it as Paragraph).text })

    // ---- edge cases of the fixes ----
    @Test fun bengali_mixedWordsOnOneLine() = assertEquals("পিতার পিতার", BengaliText.toLogicalOrder("পিতার িপতার"))
    @Test fun bengali_ambiguousWordFollowsVisualPage() = assertEquals("পিতার করতে", BengaliText.toLogicalOrder("িপতার করেত"))
    @Test fun bengali_ambiguousWordKeptOnLogicalPage() = assertEquals("কেমন করতে পিতার", BengaliText.toLogicalOrder("কেমন করতে িপতার"))
    @Test fun bengali_whitespacePreserved() = assertEquals(" পিতার \n\n\tপিতার ", BengaliText.toLogicalOrder(" িপতার \n\n\tিপতার "))
    @Test fun sanitize_keepsWholeEmoji() = assertEquals("hi \uD83D\uDE00", FileUtils.sanitize("hi \uD83D\uDE00"))
    @Test fun sanitize_dropsHalfEmoji() = assertEquals("hi", FileUtils.sanitize("hi\uD83D"))
    @Test fun sanitize_cutNameHasNoTrailingSpace() = assertEquals("x".repeat(119), FileUtils.sanitize("x".repeat(119) + " yz"))
    @Test fun size_justBelowRoundingEdgeStaysInKb() = assertEquals("1023.9 KB", FileUtils.formatSize(1_048_474))
    @Test fun size_justBelowGbRollsOver() = assertEquals("1.0 GB", FileUtils.formatSize((1L shl 30) - 1))
}
