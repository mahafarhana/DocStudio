package com.docstudio.app

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import android.util.Log
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.isVisible
import androidx.core.view.children
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.docstudio.app.data.AppPrefs
import com.docstudio.app.engine.ScanFilter
import com.docstudio.app.storage.FileUtils
import com.docstudio.app.ui.base.SaveOptionsSheet
import com.docstudio.app.ui.main.MainActivity
import com.docstudio.app.ui.permission.PermissionActivity
import com.docstudio.app.ui.tools.ConvertActivity
import com.docstudio.app.ui.tools.ConvertMode
import com.docstudio.app.ui.tools.DocMakerActivity
import com.docstudio.app.ui.tools.ImageMakerActivity
import com.docstudio.app.ui.tools.PdfMakerActivity
import com.docstudio.app.ui.tools.PdfMakerViewModel
import com.docstudio.app.ui.tools.ScanMode
import com.docstudio.app.ui.tools.ScannerActivity
import com.docstudio.app.ui.tools.ScannerViewModel
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Opens every screen inside the app's own process (no taps are sent to the device), drives the main
 * flows through their real buttons and chips, checks the layout clears the system bars, and saves a
 * screenshot of each step to Android/data/com.docstudio.app/files/smoke.
 */
@RunWith(AndroidJUnit4::class)
class UiSmokeTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val shots = File(context.getExternalFilesDir(null), "smoke").apply { mkdirs() }

    private fun shot(name: String) {
        instrumentation.waitForIdleSync()
        Thread.sleep(400)
        // Never capture another app (e.g. a POS app that pops over us) — it may show private data.
        val front = instrumentation.uiAutomation.rootInActiveWindow?.packageName
        if (front != context.packageName) {
            Log.w("DSSmoke", "$name: skipped screenshot, foreground is $front")
            return
        }
        instrumentation.uiAutomation.takeScreenshot()?.let { bitmap ->
            File(shots, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    private fun waitFor(what: String, timeoutMs: Long = 20_000, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            // condition() reads views through scenario.onActivity, which already hops to the main thread.
            if (condition()) return
            Thread.sleep(200)
        }
        throw AssertionError("Timed out waiting for $what")
    }

    /** The bar's colour runs behind the status bar, but its title and buttons must sit below it. */
    private fun assertClearsStatusBar(activity: Activity, name: String) {
        val toolbar = activity.findViewById<ViewGroup>(R.id.toolbar) ?: return
        val insets = ViewCompat.getRootWindowInsets(activity.window.decorView) ?: return
        val top = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()).top
        val contents = toolbar.children.filter { it.isVisible && it.height > 0 }.toList()
        assertTrue("$name toolbar is empty", contents.isNotEmpty())
        contents.forEach { view ->
            val y = IntArray(2).also { view.getLocationOnScreen(it) }[1]
            Log.i("DSSmoke", "$name: status bar=$top ${view.javaClass.simpleName} y=$y")
            assertTrue("$name ${view.javaClass.simpleName} (y=$y) under status bar ($top)", y >= top)
        }
    }

    private fun <A : Activity> open(intent: Intent, name: String, block: (ActivityScenario<A>) -> Unit = {}) {
        ActivityScenario.launch<A>(intent).use { scenario ->
            instrumentation.waitForIdleSync()
            scenario.onActivity { assertClearsStatusBar(it, name) }
            shot(name)
            block(scenario)
        }
    }

    private fun saveSheetShown(activity: AppCompatActivity) =
        activity.supportFragmentManager.findFragmentByTag(SaveOptionsSheet.TAG) != null

    private fun samplePage(name: String): Uri {
        val bitmap = Bitmap.createBitmap(1200, 1600, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.rgb(205, 200, 190))
        canvas.drawRect(600f, 0f, 1200f, 1600f, Paint().apply { color = Color.rgb(120, 115, 105) })
        val ink = Paint().apply { color = Color.rgb(25, 25, 30); textSize = 64f }
        for (i in 0 until 12) canvas.drawText("Invoice line $i — total 42.00", 80f, 160f + i * 110f, ink)
        val file = File(FileUtils.workDir(context), "$name.jpg")
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 92, it) }
        bitmap.recycle()
        return Uri.fromFile(file)
    }

    private fun clickFilter(group: ChipGroup, filter: ScanFilter) {
        (0 until group.childCount).map { group.getChildAt(it) as Chip }.first { it.tag == filter }.performClick()
    }

    @Test
    fun mainTabs() {
        open<MainActivity>(Intent(context, MainActivity::class.java), "01_home") { scenario ->
            scenario.onActivity { it.selectTab(R.id.nav_files) }
            shot("02_files")
            scenario.onActivity { it.selectTab(R.id.nav_settings) }
            shot("03_settings")
        }
    }

    @Test
    fun permissionScreen() {
        val onboarding = AppPrefs.onboardingDone
        open<PermissionActivity>(Intent(context, PermissionActivity::class.java), "04_permission")
        AppPrefs.onboardingDone = onboarding
    }

    @Test
    fun pdfMaker_scanModeToSaveSheet() {
        val pages = listOf(samplePage("smoke_a"), samplePage("smoke_b"))
        open<PdfMakerActivity>(Intent(context, PdfMakerActivity::class.java), "05_pdf_maker_empty") { scenario ->
            scenario.onActivity { activity ->
                ViewModelProvider(activity)[PdfMakerViewModel::class.java].add(pages)
            }
            waitFor("pages listed") { scenario.let { var n = 0; it.onActivity { a -> n = a.findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.rvPages).adapter!!.itemCount }; n == 2 } }
            scenario.onActivity { clickFilter(it.findViewById(R.id.chipGroupFilter), ScanFilter.MAGIC) }
            shot("06_pdf_maker_pages")
            scenario.onActivity { it.findViewById<View>(R.id.btnCreate).performClick() }
            var sheet = false
            waitFor("save sheet after Create PDF", 60_000) { scenario.onActivity { sheet = saveSheetShown(it) }; sheet }
            shot("07_pdf_maker_save_sheet")
        }
    }

    @Test
    fun scanner_scanModesAndSave() {
        val previous = AppPrefs.scanFilter
        val pages = listOf(samplePage("scan_a"), samplePage("scan_b"))
        for (mode in listOf(ScanMode.IMAGE, ScanMode.PDF)) {
            ActivityScenario.launch<ScannerActivity>(ScannerActivity.intent(context, mode)).use { scenario ->
                // The Google scanner opens automatically; its appearance proves Play services is wired up.
                Thread.sleep(3000)
                shot("08_scanner_${mode}_google_ui")
                // Only press Back when the Google scanner is covering us; otherwise Back would close our screen.
                val covered = scenario.state != androidx.lifecycle.Lifecycle.State.RESUMED
                Log.i("DSSmoke", "scanner_$mode: Google scanner opened=$covered")
                if (covered) {
                    instrumentation.uiAutomation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
                    waitFor("return from Google scanner") { scenario.state == androidx.lifecycle.Lifecycle.State.RESUMED }
                }
                Thread.sleep(800)
                scenario.onActivity { activity ->
                    assertClearsStatusBar(activity, "scanner_$mode")
                    val vm = ViewModelProvider(activity)[ScannerViewModel::class.java]
                    assertTrue("Google scanner or fallback chooser must appear", covered || vm.fallback)
                    vm.setScan(pages, null)
                }
                for (filter in ScanFilter.entries) {
                    scenario.onActivity { clickFilter(it.findViewById(R.id.chipGroupFilter), filter) }
                    var done = false
                    waitFor("$filter applied", 60_000) {
                        scenario.onActivity { a ->
                            val vm = ViewModelProvider(a)[ScannerViewModel::class.java]
                            done = !vm.processing.value && vm.filter == filter && vm.pages.value.size == 2 &&
                                (filter == ScanFilter.ORIGINAL) == (vm.pages.value == pages)
                        }
                        done
                    }
                    shot("09_scanner_${mode}_$filter")
                }
                scenario.onActivity { it.findViewById<View>(R.id.btnSave).performClick() }
                var sheet = false
                waitFor("save sheet after scan save", 60_000) { scenario.onActivity { sheet = saveSheetShown(it) }; sheet }
                shot("10_scanner_${mode}_save_sheet")
            }
        }
        AppPrefs.scanFilter = previous
    }

    @Test
    fun docMaker_createToSaveSheet() {
        val title = AppPrefs.draftTitle
        val body = AppPrefs.draftBody
        open<DocMakerActivity>(Intent(context, DocMakerActivity::class.java), "11_doc_maker") { scenario ->
            scenario.onActivity {
                it.findViewById<android.widget.EditText>(R.id.etTitle).setText("Meeting notes")
                it.findViewById<android.widget.EditText>(R.id.etBody).setText("# Agenda\n- Budget\n**Action items**\n---\n## Appendix")
            }
            shot("12_doc_maker_filled")
            scenario.onActivity { it.findViewById<View>(R.id.fabCreate).performClick() }
            var sheet = false
            waitFor("save sheet after Create document") { scenario.onActivity { sheet = saveSheetShown(it) }; sheet }
            shot("13_doc_maker_save_sheet")
        }
        AppPrefs.draftTitle = title
        AppPrefs.draftBody = body
    }

    @Test
    fun imageMaker_textCardToSaveSheet() {
        open<ImageMakerActivity>(Intent(context, ImageMakerActivity::class.java), "14_image_maker_pdf") { scenario ->
            scenario.onActivity {
                it.findViewById<com.google.android.material.button.MaterialButtonToggleGroup>(R.id.toggleMode).check(R.id.btnModeText)
                it.findViewById<android.widget.EditText>(R.id.etCardText).setText("Be the change you wish to see")
            }
            Thread.sleep(800)
            shot("15_image_maker_text")
            scenario.onActivity { it.findViewById<View>(R.id.btnCreateImage).performClick() }
            var sheet = false
            waitFor("save sheet after Create image") { scenario.onActivity { sheet = saveSheetShown(it) }; sheet }
            shot("16_image_maker_save_sheet")
        }
    }

    @Test
    fun convertScreens() {
        open<ConvertActivity>(ConvertActivity.intent(context, ConvertMode.PDF_TO_DOC), "17_pdf_to_word")
        open<ConvertActivity>(ConvertActivity.intent(context, ConvertMode.DOC_TO_PDF), "18_word_to_pdf")
    }
}
