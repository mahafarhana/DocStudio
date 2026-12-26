package com.docstudio.app

import android.content.Context
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.docstudio.app.engine.PdfPages
import com.docstudio.app.engine.PdfTextExtractor
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Manual diagnostic: runs PDF → Word extraction on every PDF placed in the app's cache/diag folder
 * and logs per-page text lengths under the "DSDiag" tag. Does nothing when the folder is empty.
 */
@RunWith(AndroidJUnit4::class)
class PdfDiagnosticTest {

    @Test
    fun extractDiagFolder() = runBlocking {
        val context: Context = ApplicationProvider.getApplicationContext()
        val pdfs = File(context.cacheDir, "diag").listFiles { f -> f.extension.equals("pdf", true) }.orEmpty()
        for (pdf in pdfs) {
            val renderer = runCatching { PdfPages(pdf).use { it.pageCount } }
            Log.i(TAG, "${pdf.name}: PdfRenderer=${renderer.fold({ "$it pages" }, { "FAILED $it" })}")
            for (ocr in listOf(false, true)) {
                val result = runCatching { PdfTextExtractor.extractPages(pdf, ocr) { _, _ -> } }
                Log.i(
                    TAG,
                    "${pdf.name}: ocr=$ocr -> " + result.fold(
                        { pages -> pages.mapIndexed { i, t -> "p${i + 1}=${t.trim().length} chars" }.joinToString() },
                        { "FAILED $it" }
                    )
                )
            }
        }
    }

    private companion object {
        const val TAG = "DSDiag"
    }
}
