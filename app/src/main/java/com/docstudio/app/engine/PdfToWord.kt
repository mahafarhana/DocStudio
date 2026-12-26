package com.docstudio.app.engine

import android.graphics.Bitmap
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import java.io.File
import java.io.OutputStream

/** Point 4: converts a PDF to a Word file that keeps its text, icons, pictures and positions. */
object PdfToWord {

    /** Returns false if no text was found, in which case the result only holds pictures. */
    suspend fun convert(
        file: File,
        out: OutputStream,
        keepPages: Boolean,
        ocr: (suspend (Bitmap) -> List<OcrLine>)?,
        onProgress: (Int, Int) -> Unit
    ): Boolean {
        val pdfium = runCatching { PdfPages(file) }.getOrNull()
        try {
            return PDDocument.load(file, MemoryUsageSetting.setupTempFileOnly()).use { document ->
                val reader = PdfLayoutReader(document, pdfium, ocr)
                var foundText = false
                LayoutDocxWriter(out, keepPages).use { writer ->
                    for (index in 0 until document.numberOfPages) {
                        onProgress(index + 1, document.numberOfPages)
                        val page = reader.read(index)
                        foundText = foundText || page.rows.isNotEmpty()
                        writer.addPage(page)
                    }
                }
                foundText
            }
        } finally {
            pdfium?.close()
        }
    }
}
