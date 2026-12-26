package com.docstudio.app.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.text.StaticLayout
import android.text.TextPaint
import java.io.File
import kotlin.math.min
import kotlin.math.roundToInt

enum class PageSize(val widthPt: Int, val heightPt: Int) {
    A4(595, 842),
    LETTER(612, 792)
}

object PdfBuilder {

    /** Point 1: builds a PDF from images. pageSize == null means each page fits its image. */
    fun imagesToPdf(
        context: Context,
        uris: List<Uri>,
        pageSize: PageSize?,
        marginPt: Float,
        maxPixels: Int,
        out: File,
        filter: ScanFilter = ScanFilter.ORIGINAL,
        onProgress: (Int, Int) -> Unit
    ) {
        val document = PdfDocument()
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val reference = pageSize ?: PageSize.A4
        val pageAspect = (reference.heightPt - marginPt * 2) / (reference.widthPt - marginPt * 2)
        var pageNumber = 0

        fun addPage(source: Bitmap, alignTop: Boolean) {
            val bitmap = filter.apply(source)
            val pageWidth: Int
            val pageHeight: Int
            if (pageSize == null) {
                pageWidth = PageSize.A4.widthPt
                val contentWidth = pageWidth - marginPt * 2
                pageHeight = (contentWidth * bitmap.height / bitmap.width + marginPt * 2).roundToInt()
                    .coerceIn(1, MAX_PAGE_PT)
            } else if (!alignTop && bitmap.width > bitmap.height) {
                // Bands of a long screenshot stay portrait, even a short last one.
                pageWidth = pageSize.heightPt
                pageHeight = pageSize.widthPt
            } else {
                pageWidth = pageSize.widthPt
                pageHeight = pageSize.heightPt
            }
            pageNumber++
            val page = document.startPage(PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNumber).create())
            val canvas = page.canvas
            canvas.drawColor(Color.WHITE)
            val availableWidth = pageWidth - marginPt * 2
            val availableHeight = pageHeight - marginPt * 2
            val scale = min(availableWidth / bitmap.width, availableHeight / bitmap.height)
            val drawWidth = bitmap.width * scale
            val drawHeight = bitmap.height * scale
            val left = (pageWidth - drawWidth) / 2f
            val top = if (alignTop) marginPt else (pageHeight - drawHeight) / 2f
            canvas.drawBitmap(bitmap, null, RectF(left, top, left + drawWidth, top + drawHeight), paint)
            document.finishPage(page)
            if (bitmap !== source) bitmap.recycle()
        }

        try {
            uris.forEachIndexed { index, uri ->
                onProgress(index + 1, uris.size)
                // Long screenshots are split into page-height bands at full width instead of being
                // shrunk until the text is unreadable.
                val info = BitmapLoader.probe(context, uri)
                val tall = info.rotation == 0 && info.height > info.width * pageAspect * TALL_IMAGE_FACTOR
                val banded = tall && BitmapLoader.loadBands(
                    context, uri, (info.width * pageAspect).roundToInt(), maxPixels
                ) { band ->
                    try {
                        addPage(band, alignTop = true)
                    } finally {
                        band.recycle()
                    }
                }
                if (!banded) {
                    val bitmap = BitmapLoader.load(context, uri, maxPixels)
                    try {
                        addPage(bitmap, alignTop = false)
                    } finally {
                        bitmap.recycle()
                    }
                }
            }
            out.outputStream().use { document.writeTo(it) }
        } finally {
            document.close()
        }
    }

    /** Largest page dimension the PDF format allows (200 in). */
    private const val MAX_PAGE_PT = 14400

    /** Images taller than this many page heights (at page width) are split across pages. */
    private const val TALL_IMAGE_FACTOR = 1.5f

    /** Points 2 & 5: renders structured text blocks to a paginated PDF. */
    fun blocksToPdf(blocks: List<DocBlock>, pageSize: PageSize, out: File) {
        val writer = PdfTextWriter(pageSize)
        try {
            blocks.forEach { block ->
                when (block) {
                    is DocBlock.Heading -> writer.write(
                        block.text,
                        when (block.level) { 0 -> writer.titlePaint; 1 -> writer.h1Paint; else -> writer.h2Paint },
                        indent = 0f, before = if (block.level == 0) 0f else 12f, after = 6f
                    )
                    is DocBlock.Paragraph -> writer.write(
                        block.text,
                        if (block.bold) writer.bodyBoldPaint else writer.bodyPaint,
                        indent = 0f,
                        before = 0f,
                        after = if (block.compact) 1f else 6f
                    )
                    is DocBlock.Bullet -> writer.write("•  ${block.text}", writer.bodyPaint, 12f, 0f, 3f)
                    DocBlock.PageBreak -> writer.pageBreak()
                }
            }
            writer.finish(out)
        } finally {
            writer.close()
        }
    }

    private class PdfTextWriter(private val pageSize: PageSize) {
        private val document = PdfDocument()
        private val margin = 56f
        private val contentWidth = pageSize.widthPt - margin * 2
        private val bottomLimit = pageSize.heightPt - margin
        private var page: PdfDocument.Page? = null
        private var pageNumber = 0
        private var y = margin
        private var closed = false

        private val textColor = Color.rgb(32, 33, 36)
        val titlePaint = paint(22f, true)
        val h1Paint = paint(17f, true)
        val h2Paint = paint(13.5f, true)
        val bodyPaint = paint(11f, false)
        val bodyBoldPaint = paint(11f, true)
        private val footerPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 9f
            color = Color.GRAY
            textAlign = Paint.Align.CENTER
        }

        private fun paint(size: Float, bold: Boolean) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = size
            color = textColor
            typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }

        private fun newPage() {
            finishPage()
            pageNumber++
            val created = document.startPage(
                PdfDocument.PageInfo.Builder(pageSize.widthPt, pageSize.heightPt, pageNumber).create()
            )
            created.canvas.drawColor(Color.WHITE)
            page = created
            y = margin
        }

        private fun finishPage() {
            page?.let {
                it.canvas.drawText(pageNumber.toString(), pageSize.widthPt / 2f, pageSize.heightPt - margin / 2f, footerPaint)
                document.finishPage(it)
            }
            page = null
        }

        fun pageBreak() {
            if (page != null && y > margin) newPage()
        }

        fun write(text: CharSequence, paint: TextPaint, indent: Float, before: Float, after: Float) {
            if (page == null) newPage()
            if (y > margin) y += before
            val width = (contentWidth - indent).toInt().coerceAtLeast(50)
            val content: CharSequence = if (text.isEmpty()) " " else text
            val layout = StaticLayout.Builder.obtain(content, 0, content.length, paint, width)
                .setLineSpacing(0f, 1.15f)
                .setIncludePad(false)
                .build()
            var line = 0
            while (line < layout.lineCount) {
                val top = layout.getLineTop(line)
                var last = line
                while (last < layout.lineCount && y + (layout.getLineBottom(last) - top) <= bottomLimit) last++
                if (last == line) {
                    if (y > margin) {
                        newPage()
                        continue
                    }
                    last = line + 1
                }
                val endBottom = layout.getLineBottom(last - 1)
                val canvas = page!!.canvas
                canvas.save()
                canvas.translate(margin + indent, y - top)
                canvas.clipRect(0f, top.toFloat(), width.toFloat(), endBottom.toFloat())
                layout.draw(canvas)
                canvas.restore()
                y += (endBottom - top)
                line = last
                if (line < layout.lineCount) newPage()
            }
            y += after
        }

        fun finish(out: File) {
            if (page == null && pageNumber == 0) newPage()
            finishPage()
            out.outputStream().use { document.writeTo(it) }
        }

        fun close() {
            if (!closed) {
                closed = true
                document.close()
            }
        }
    }
}
