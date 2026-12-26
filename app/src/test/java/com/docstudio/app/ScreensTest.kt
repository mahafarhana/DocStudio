package com.docstudio.app

import android.content.Context
import android.view.View
import android.widget.EditText
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.docstudio.app.data.AppPrefs
import com.docstudio.app.data.Mime
import com.docstudio.app.data.RecentFile
import com.docstudio.app.data.RecentFilesStore
import com.docstudio.app.ui.main.MainActivity
import com.docstudio.app.ui.tools.ConvertActivity
import com.docstudio.app.ui.tools.ConvertMode
import com.docstudio.app.ui.tools.DocMakerActivity
import com.docstudio.app.ui.tools.PdfMakerActivity
import com.google.android.material.chip.ChipGroup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf

/** Drives real screens through their own buttons. */
@RunWith(AndroidJUnit4::class)
class ScreensTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun editor(start: String, cursor: Int = 0, button: Int, expected: String): Unit =
        ActivityScenario.launch(DocMakerActivity::class.java).use { s ->
            s.onActivity {
                val body = it.findViewById<EditText>(R.id.etBody)
                body.setText(start); body.setSelection(cursor)
                it.findViewById<View>(button).performClick()
                assertEquals(expected, body.text.toString())
            }
        }

    @Test fun docMaker_addsHeading() = editor("abc", 1, R.id.btnH1, "# abc")
    @Test fun docMaker_removesHeading() = editor("# abc", 3, R.id.btnH1, "abc")
    @Test fun docMaker_swapsHeadingLevel() = editor("# abc", 3, R.id.btnH2, "## abc")
    @Test fun docMaker_bulletOnCurrentLineOnly() = editor("a\nb\nc", 2, R.id.btnBullet, "a\n- b\nc")
    @Test fun docMaker_addsBold() = editor("a\nb", 3, R.id.btnBold, "a\n**b**")
    @Test fun docMaker_removesBold() = editor("**b**", 3, R.id.btnBold, "b")
    @Test fun docMaker_pageBreakStartsOwnLine() = editor("ab", 2, R.id.btnPageBreak, "ab\n---\n")

    @Test fun docMaker_draftSavedAndRestored() {
        ActivityScenario.launch(DocMakerActivity::class.java).use { s -> s.onActivity {
            it.findViewById<EditText>(R.id.etTitle).setText("T"); it.findViewById<EditText>(R.id.etBody).setText("B")
        } }
        assertEquals("T" to "B", AppPrefs.draftTitle to AppPrefs.draftBody)
        ActivityScenario.launch(DocMakerActivity::class.java).use { s -> s.onActivity {
            assertEquals("B", it.findViewById<EditText>(R.id.etBody).text.toString())
        } }
    }
    @Test fun docMaker_emptyDocumentShowsError(): Unit = ActivityScenario.launch(DocMakerActivity::class.java).use { s -> s.onActivity {
        it.findViewById<View>(R.id.fabCreate).performClick()
        assertEquals(it.getString(R.string.error_empty_document),
            it.findViewById<com.google.android.material.textfield.TextInputLayout>(R.id.tilBody).error)
    } }

    @Test fun convert_optionsMatchMode() = ConvertMode.entries.forEach { mode ->
        ActivityScenario.launch<ConvertActivity>(ConvertActivity.intent(context, mode)).use { s -> s.onActivity {
            val pdf = mode == ConvertMode.PDF_TO_DOC
            assertEquals(pdf, it.findViewById<View>(R.id.optionsPdfToDoc).visibility == View.VISIBLE)
            assertEquals(!pdf, it.findViewById<View>(R.id.optionsDocToPdf).visibility == View.VISIBLE)
            assertFalse("nothing to convert yet", it.findViewById<View>(R.id.btnConvert).isEnabled)
        } }
    }
    @Test fun pdfMaker_createDisabledWithoutImages(): Unit = ActivityScenario.launch(PdfMakerActivity::class.java).use { s -> s.onActivity {
        assertFalse(it.findViewById<View>(R.id.btnCreate).isEnabled)
        assertEquals(View.VISIBLE, it.findViewById<View>(R.id.emptyState).visibility)
    } }

    private fun files(block: (MainActivity) -> Unit) {
        RecentFilesStore.add(listOf(
            RecentFile("content://t/1", "Invoice.pdf", Mime.PDF, 1, 1, "D"),
            RecentFile("content://t/2", "Notes.docx", Mime.DOCX, 1, 1, "D"),
            RecentFile("file:///missing/invoice.jpg", "invoice.jpg", Mime.JPG, 1, 1, "P")))
        ActivityScenario.launch(MainActivity::class.java).use { s ->
            s.onActivity { it.selectTab(R.id.nav_files) }
            s.onActivity(block)
        }
    }
    private fun MainActivity.shown(): Int {
        shadowOf(android.os.Looper.getMainLooper()).idle()
        // DiffUtil runs on a background executor; wait briefly for it to post back.
        repeat(20) { Thread.sleep(10); shadowOf(android.os.Looper.getMainLooper()).idle() }
        return findViewById<RecyclerView>(R.id.rvFiles).adapter!!.itemCount
    }

    @Test fun files_listsAll() = files { assertEquals(3, it.shown()) }
    @Test fun files_searchIgnoresCase() = files { it.findViewById<EditText>(R.id.etSearch).setText("INVOICE"); assertEquals(2, it.shown()) }
    @Test fun files_filterByType() = files { it.findViewById<ChipGroup>(R.id.chipGroupFilter).check(R.id.chipDoc); assertEquals(1, it.shown()) }
    @Test fun files_searchAndFilterCombine() = files {
        it.findViewById<EditText>(R.id.etSearch).setText("invoice")
        it.findViewById<ChipGroup>(R.id.chipGroupFilter).check(R.id.chipImage)
        assertEquals(1, it.shown())
    }
    @Test fun files_noMatchMessage() = files {
        it.findViewById<EditText>(R.id.etSearch).setText("zzz")
        assertEquals(0, it.shown())
        assertEquals(it.getString(R.string.files_no_match_title), it.findViewById<TextView>(R.id.tvEmptyTitle).text.toString())
        assertTrue(it.findViewById<View>(R.id.emptyState).visibility == View.VISIBLE)
    }
    @Test fun everyToolOpens() = com.docstudio.app.ui.common.Tool.entries.filter { "SCANNER" !in it.name }.forEach { tool ->
        ActivityScenario.launch<android.app.Activity>(tool.intent(context)).use { s ->
            s.onActivity { assertFalse("$tool", it.isFinishing); assertTrue("$tool", it.findViewById<View>(R.id.toolbar).isShown) }
        }
    }
    @Test fun protect_checksThePasswords() = pdfTool(com.docstudio.app.ui.tools.PdfToolMode.PROTECT) {
        val run = it.findViewById<View>(R.id.btnRun)
        val password = it.findViewById<com.google.android.material.textfield.TextInputLayout>(R.id.tilPassword)
        val confirm = it.findViewById<com.google.android.material.textfield.TextInputLayout>(R.id.tilConfirm)
        run.callOnClick(); assertEquals(it.getString(R.string.protect_empty), password.error)
        it.findViewById<EditText>(R.id.etPassword).setText("abc"); assertEquals(null, password.error)
        it.findViewById<EditText>(R.id.etConfirm).setText("abd")
        run.callOnClick(); assertEquals(it.getString(R.string.protect_mismatch), confirm.error)
    }
    @Test fun watermark_needsTextOrNumbers() = pdfTool(com.docstudio.app.ui.tools.PdfToolMode.WATERMARK) {
        it.findViewById<View>(R.id.btnRun).callOnClick()
        assertEquals(it.getString(R.string.watermark_nothing),
            it.findViewById<com.google.android.material.textfield.TextInputLayout>(R.id.tilWatermark).error)
    }
    private fun pdfTool(mode: com.docstudio.app.ui.tools.PdfToolMode, block: (android.app.Activity) -> Unit): Unit =
        ActivityScenario.launch<android.app.Activity>(com.docstudio.app.ui.tools.PdfToolActivity.intent(context, mode)).use { s ->
            s.onActivity { assertFalse("nothing chosen yet", it.findViewById<View>(R.id.btnRun).isEnabled); block(it) }
        }
}
