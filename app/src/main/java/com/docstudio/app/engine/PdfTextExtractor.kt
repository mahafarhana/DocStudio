package com.docstudio.app.engine

import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.io.File

/** Point 4: extracts text per page with PDFBox and falls back to OCR for scanned pages. */
object PdfTextExtractor {

    suspend fun extractPages(file: File, useOcr: Boolean, onProgress: (Int, Int) -> Unit): List<String> {
        val renderer = if (useOcr) runCatching { PdfPages(file) }.getOrNull() else null
        try {
            // Temp-file buffering keeps large PDFs from exhausting the heap.
            val document = PDDocument.load(file, MemoryUsageSetting.setupTempFileOnly())
            try {
                val total = document.numberOfPages
                val stripper = PDFTextStripper().apply { sortByPosition = true }
                val result = ArrayList<String>(total)
                for (pageNumber in 1..total) {
                    onProgress(pageNumber, total)
                    stripper.startPage = pageNumber
                    stripper.endPage = pageNumber
                    var text = BengaliText.toLogicalOrder(stripper.getText(document)).trimEnd()
                    if (text.isBlank() && renderer != null && pageNumber - 1 < renderer.pageCount) {
                        val bitmap = renderer.render(pageNumber - 1, 2.5f, 3000)
                        text = try {
                            OcrEngine.fromBitmap(bitmap).trimEnd()
                        } finally {
                            bitmap.recycle()
                        }
                    }
                    result += text
                }
                return result
            } finally {
                document.close()
            }
        } finally {
            renderer?.close()
        }
    }

    fun toBlocks(pages: List<String>, pageBreaks: Boolean): List<DocBlock> {
        val blocks = mutableListOf<DocBlock>()
        pages.forEachIndexed { index, text ->
            if (index > 0) blocks += if (pageBreaks) DocBlock.PageBreak else DocBlock.Paragraph("")
            text.replace("\r\n", "\n").replace('\r', '\n').split('\n').forEach { line ->
                blocks += DocBlock.Paragraph(line.trimEnd(), compact = true)
            }
        }
        return blocks
    }
}
