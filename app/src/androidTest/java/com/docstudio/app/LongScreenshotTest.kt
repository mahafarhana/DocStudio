package com.docstudio.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.docstudio.app.engine.PageSize
import com.docstudio.app.engine.PdfBuilder
import com.docstudio.app.engine.PdfPages
import com.docstudio.app.storage.FileUtils
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LongScreenshotTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    /** The short strip left over at the end of a long screenshot must stay on a portrait page. */
    @Test
    fun lastStripKeepsPortraitOrientation() {
        val png = FileUtils.workFile(context, "png")
        val pdf = FileUtils.workFile(context, "pdf")
        try {
            val bitmap = Bitmap.createBitmap(1080, 8000, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.LTGRAY) }
            png.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
            PdfBuilder.imagesToPdf(context, listOf(Uri.fromFile(png)), PageSize.A4, 24f, 1600, pdf) { _, _ -> }
            val sizes = PdfPages(pdf).use { pages ->
                (0 until pages.pageCount).map { i -> pages.render(i, 1f).let { b -> (b.width to b.height).also { b.recycle() } } }
            }
            assertEquals(List(sizes.size) { 595 to 842 }, sizes)
        } finally {
            png.delete(); pdf.delete()
        }
    }
}
