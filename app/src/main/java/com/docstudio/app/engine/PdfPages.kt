package com.docstudio.app.engine

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import java.io.Closeable
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt

/** Renders PDF pages to bitmaps with the platform PdfRenderer. */
class PdfPages(file: File) : Closeable {

    private val descriptor: ParcelFileDescriptor =
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)

    private val renderer: PdfRenderer = try {
        PdfRenderer(descriptor)
    } catch (e: SecurityException) {
        descriptor.close()
        throw PdfPasswordException()
    } catch (e: Exception) {
        descriptor.close()
        throw e
    }

    val pageCount: Int get() = renderer.pageCount

    /** Height of the page divided by its width. */
    @Synchronized
    fun aspect(index: Int): Float = renderer.openPage(index).use { it.height.toFloat() / it.width.coerceAtLeast(1) }

    /** scale 1.0 = 72 dpi, 2.0 = 144 dpi, 3.0 = 216 dpi. */
    @Synchronized
    fun render(index: Int, scale: Float, maxDim: Int = 4096): Bitmap {
        val page = renderer.openPage(index)
        try {
            val longest = max(page.width, page.height).toFloat()
            val effective = if (longest * scale > maxDim) maxDim / longest else scale
            val width = (page.width * effective).roundToInt().coerceAtLeast(1)
            val height = (page.height * effective).roundToInt().coerceAtLeast(1)
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(Color.WHITE)
            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            return bitmap
        } finally {
            page.close()
        }
    }

    @Synchronized
    override fun close() {
        try {
            renderer.close()
        } finally {
            descriptor.close()
        }
    }
}
