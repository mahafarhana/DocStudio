package com.docstudio.app

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.widget.EditText
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.ViewModelProvider
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.docstudio.app.engine.CompressLevel
import com.docstudio.app.engine.DocxEditor
import com.docstudio.app.engine.PageRef
import com.docstudio.app.engine.PdfEditor
import com.docstudio.app.engine.PdfPages
import com.docstudio.app.engine.PdfPasswordException
import com.docstudio.app.engine.PdfToWord
import com.docstudio.app.storage.FileUtils
import com.docstudio.app.ui.base.SaveOptionsSheet
import com.docstudio.app.ui.base.WorkViewModel
import com.docstudio.app.ui.common.SignaturePadView
import com.docstudio.app.ui.common.ZoomRecyclerView
import com.docstudio.app.ui.tools.EditWordActivity
import com.docstudio.app.ui.tools.OrganizePdfActivity
import com.docstudio.app.ui.tools.OrganizePdfViewModel
import com.docstudio.app.ui.tools.PdfToolActivity
import com.docstudio.app.ui.tools.PdfToolMode
import com.docstudio.app.ui.tools.PdfToolViewModel
import com.docstudio.app.ui.tools.PdfViewerActivity
import com.docstudio.app.ui.tools.SignPdfActivity
import com.docstudio.app.ui.tools.SignPdfViewModel
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import com.tom_roush.pdfbox.pdmodel.graphics.image.LosslessFactory
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.abs

/**
 * The tools for existing PDFs and Word files, with Android's real PDF renderer and real screens.
 * Nothing is saved outside the app's cache; screenshots go to Android/data/…/files/smoke.
 */
@RunWith(AndroidJUnit4::class)
class PdfToolsDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val shots = File(context.getExternalFilesDir(null), "smoke").apply { mkdirs() }
    private val temp = mutableListOf<File>()

    private fun work(ext: String = "pdf") = FileUtils.workFile(context, ext).also { temp += it }

    @After fun cleanUp() = temp.forEach { it.delete() }

    private fun pdf(pages: Int, title: String, rotation: Int = 0, photo: Bitmap? = null): File = work().also { file ->
        PDDocument().use { doc ->
            val logo = Bitmap.createBitmap(120, 120, Bitmap.Config.ARGB_8888)
            Canvas(logo).drawCircle(60f, 60f, 58f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(230, 120, 0) })
            val image = LosslessFactory.createFromImage(doc, logo)
            val jpeg = photo?.let { JPEGFactory.createFromImage(doc, it, 0.97f) }
            for (n in 1..pages) {
                val page = PDPage(PDRectangle(595f, 842f)).also { it.rotation = rotation }
                doc.addPage(page)
                PDPageContentStream(doc, page).use {
                    it.drawImage(image, 50f, 740f, 50f, 50f)
                    fun line(size: Float, y: Float, text: String) {
                        it.beginText(); it.setFont(PDType1Font.HELVETICA, size); it.newLineAtOffset(50f, y); it.showText(text); it.endText()
                    }
                    line(26f, 690f, "$title $n")
                    line(12f, 640f, "Md. Rahman")
                    line(12f, 622f, "Assistant Professor")
                    if (jpeg != null) it.drawImage(jpeg, 50f, 60f, 495f, 495f)
                }
            }
            doc.save(file)
        }
    }

    private fun photo(size: Int): Bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).also { bitmap ->
        val random = java.util.Random(7)
        val pixels = IntArray(size * size) { i ->
            val noise = random.nextInt(24)
            if (i % size < size / 2) Color.rgb(200 + noise, 40 + noise, 30) else Color.rgb(20, 60 + noise, 190 + noise)
        }
        bitmap.setPixels(pixels, 0, size, 0, 0, size, size)
    }

    private fun shot(name: String) {
        instrumentation.waitForIdleSync()
        Thread.sleep(700)
        // Never capture another app; it may show private data.
        if (instrumentation.uiAutomation.rootInActiveWindow?.packageName != context.packageName) return
        instrumentation.uiAutomation.takeScreenshot()?.let { b -> File(shots, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
    }

    private fun <A : Activity> waitFor(what: String, scenario: ActivityScenario<A>, condition: (A) -> Boolean) {
        val end = SystemClock.uptimeMillis() + 30_000
        var ok = false
        while (!ok) {
            scenario.onActivity { ok = condition(it) }
            if (!ok && SystemClock.uptimeMillis() > end) throw AssertionError("Timed out waiting for $what")
            if (!ok) Thread.sleep(100)
        }
    }

    /** Presses [button], waits for the save sheet and hands over the file that would be saved. */
    private fun <A : AppCompatActivity> result(scenario: ActivityScenario<A>, button: Int, check: (List<File>) -> Unit) {
        scenario.onActivity { it.findViewById<View>(button).performClick() }
        waitFor("save sheet", scenario) { it.supportFragmentManager.findFragmentByTag(SaveOptionsSheet.TAG) != null }
        var files = emptyList<File>()
        scenario.onActivity { files = ViewModelProvider(it)[WorkViewModel::class.java].pending.map { p -> p.file } }
        check(files)
    }

    private fun text(file: File) = PDDocument.load(file).use { com.tom_roush.pdfbox.text.PDFTextStripper().getText(it) }
    private fun near(c: Int, r: Int, g: Int, b: Int, by: Int = 45) = abs(Color.red(c) - r) < by && abs(Color.green(c) - g) < by && abs(Color.blue(c) - b) < by

    // ---- engine with the real renderer ----

    @Test fun signatureLandsWhereItWasPut() = listOf(0, 90, 180, 270).forEach { rotation ->
        val pink = Bitmap.createBitmap(40, 20, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(250, 0, 250)) }
        val out = work()
        PdfEditor.placePicture(pdf(2, "Page", rotation), pink, listOf(1), RectF(0.5f, 0.7f, 0.9f, 0.8f), out)
        PdfPages(out).use { pages ->
            fun hits(page: Bitmap) = (0 until page.height).flatMap { y -> (0 until page.width).filter { near(page.getPixel(it, y), 250, 0, 250) }.map { it to y } }
            assertTrue("only the chosen page", hits(pages.render(0, 1f)).isEmpty())
            val page = pages.render(1, 1f)
            val found = hits(page)
            listOf(
                0.5f to found.minOf { it.first } / page.width.toFloat(), 0.7f to found.minOf { it.second } / page.height.toFloat(),
                0.9f to (found.maxOf { it.first } + 1) / page.width.toFloat(), 0.8f to (found.maxOf { it.second } + 1) / page.height.toFloat()
            ).forEach { (want, got) -> assertEquals("rotation $rotation", want, got, 0.012f) }
        }
    }

    @Test fun compressKeepsColoursAndTransparency() {
        val source = pdf(1, "Photo", photo = photo(1800))
        val out = work()
        assertTrue(PdfEditor.compress(source, CompressLevel.SMALLEST, out))
        assertTrue("${source.length()} -> ${out.length()}", out.length() < source.length() / 4)
        PdfPages(out).use {
            val page = it.render(0, 1f)
            assertTrue("red half", near(page.getPixel(150, 500), 212, 52, 30))
            assertTrue("blue half", near(page.getPixel(450, 500), 20, 72, 202))
            assertTrue("logo", near(page.getPixel(75, 842 - 765), 230, 120, 0))
            assertTrue("logo corner stays clear", near(page.getPixel(51, 842 - 789), 255, 255, 255))
        }
    }

    @Test fun protectedPdfNeedsItsPasswordEverywhere() {
        val locked = work()
        PdfEditor.protect(pdf(1, "Secret"), "1234", locked)
        assertThrows(PdfPasswordException::class.java) { PdfPages(locked).close() }
        val open = work()
        PdfEditor.removePassword(locked, "1234", open)
        PdfPages(open).use { assertEquals(1, it.pageCount) }
    }

    @Test fun joinsALargeFileQuickly() {
        val big = pdf(200, "Page")
        val start = SystemClock.elapsedRealtime()
        val out = work()
        PdfEditor.assemble(listOf(big, big), (0 until 400).map { PageRef(it.toLong(), it / 200, it % 200, 90) }, out)
        val ms = SystemClock.elapsedRealtime() - start
        PdfPages(out).use { assertEquals(400, it.pageCount); assertTrue(it.render(399, 1f).let { b -> b.width > b.height }) }
        assertTrue("took $ms ms", ms < 15_000)
    }

    // ---- screens ----

    @Test fun organizeScreen() = ActivityScenario.launch(OrganizePdfActivity::class.java).use { s ->
        shot("20_organize_empty")
        lateinit var vm: OrganizePdfViewModel
        s.onActivity { vm = ViewModelProvider(it)[OrganizePdfViewModel::class.java] }
        vm.add(Uri.fromFile(pdf(3, "First")))
        vm.add(Uri.fromFile(pdf(2, "Second")))
        waitFor("pages", s) { it.findViewById<RecyclerView>(R.id.rvPages).childCount == 5 }
        s.onActivity {
            val pages = it.findViewById<RecyclerView>(R.id.rvPages)
            pages.getChildAt(1).findViewById<View>(R.id.btnRemove).performClick() // First 2
            pages.getChildAt(0).findViewById<View>(R.id.btnRotate).performClick()
        }
        waitFor("page removed", s) { it.findViewById<RecyclerView>(R.id.rvPages).adapter!!.itemCount == 4 }
        shot("21_organize_pages")
        s.recreate()
        waitFor("pages after rotation", s) { it.findViewById<RecyclerView>(R.id.rvPages).childCount == 4 }
        result(s, R.id.btnSave) { (file) ->
            val upright = PDDocument.load(file).use { doc -> doc.pages.forEach { it.rotation = 0 }; com.tom_roush.pdfbox.text.PDFTextStripper().getText(doc) }
            assertEquals(listOf("First 1", "First 3", "Second 1", "Second 2"), Regex("(First|Second) \\d").findAll(upright).map { it.value }.toList())
            PdfPages(file).use { assertTrue("first page turned", it.aspect(0) < 1 && it.aspect(1) > 1) }
        }
    }

    @Test fun organizeSplitsIntoSinglePages() = ActivityScenario.launch(OrganizePdfActivity::class.java).use { s ->
        lateinit var vm: OrganizePdfViewModel
        s.onActivity { vm = ViewModelProvider(it)[OrganizePdfViewModel::class.java] }
        vm.add(Uri.fromFile(pdf(3, "Part")))
        waitFor("pages", s) { it.findViewById<RecyclerView>(R.id.rvPages).childCount == 3 }
        s.onActivity { it.findViewById<com.google.android.material.materialswitch.MaterialSwitch>(R.id.switchSplit).isChecked = true }
        result(s, R.id.btnSave) { files -> assertEquals(listOf(true, true, true), files.mapIndexed { i, f -> "Part ${i + 1}" in text(f) }) }
    }

    private fun touch(view: View, vararg points: Pair<Float, Float>) {
        val down = SystemClock.uptimeMillis()
        points.forEachIndexed { i, (x, y) ->
            val action = when (i) { 0 -> MotionEvent.ACTION_DOWN; points.lastIndex -> MotionEvent.ACTION_UP; else -> MotionEvent.ACTION_MOVE }
            MotionEvent.obtain(down, down + i * 16L, action, x, y, 0).also { view.dispatchTouchEvent(it); it.recycle() }
        }
    }

    /** Real touches, sent to this app only. */
    private fun send(down: Long, action: Int, x: Float, y: Float) {
        val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0).apply { source = android.view.InputDevice.SOURCE_TOUCHSCREEN }
        instrumentation.sendPointerSync(event)
        event.recycle()
    }

    private fun doubleTap(x: Float, y: Float) = repeat(2) {
        val down = SystemClock.uptimeMillis()
        send(down, MotionEvent.ACTION_DOWN, x, y); send(down, MotionEvent.ACTION_UP, x, y)
        Thread.sleep(90)
    }

    private fun drag(from: Pair<Float, Float>, to: Pair<Float, Float>, hold: Long = 0) {
        val down = SystemClock.uptimeMillis()
        send(down, MotionEvent.ACTION_DOWN, from.first, from.second)
        Thread.sleep(hold)
        for (i in 1..25) {
            send(down, MotionEvent.ACTION_MOVE, from.first + (to.first - from.first) * i / 25, from.second + (to.second - from.second) * i / 25)
            Thread.sleep(16)
        }
        Thread.sleep(300)
        send(down, MotionEvent.ACTION_UP, to.first, to.second)
        instrumentation.waitForIdleSync()
    }

    @Test fun draggingAPageMovesIt() = ActivityScenario.launch(OrganizePdfActivity::class.java).use { s ->
        lateinit var vm: OrganizePdfViewModel
        s.onActivity { vm = ViewModelProvider(it)[OrganizePdfViewModel::class.java] }
        vm.add(Uri.fromFile(pdf(6, "Page")))
        waitFor("pages", s) { it.findViewById<RecyclerView>(R.id.rvPages).childCount == 6 }
        Thread.sleep(600)
        fun centre(position: Int): Pair<Float, Float> {
            var at = 0f to 0f
            s.onActivity {
                val view = it.findViewById<RecyclerView>(R.id.rvPages).findViewHolderForAdapterPosition(position)!!.itemView
                val place = IntArray(2).also(view::getLocationInWindow)
                at = place[0] + view.width / 2f to place[1] + view.height / 2f
            }
            return at
        }
        drag(centre(0), centre(5), hold = 800)
        Thread.sleep(500)
        val order = vm.pages.value.map { it.index }
        assertEquals("nothing lost", listOf(0, 1, 2, 3, 4, 5), order.sorted())
        assertEquals("$order", 5, order.indexOf(0))
        shot("21b_organize_dragged")
    }

    @Test fun signScreen() = ActivityScenario.launch(SignPdfActivity::class.java).use { s ->
        lateinit var vm: SignPdfViewModel
        s.onActivity { vm = ViewModelProvider(it)[SignPdfViewModel::class.java] }
        vm.load(Uri.fromFile(pdf(3, "Contract")))
        vm.renderPage()
        s.recreate()
        s.onActivity { activity ->
            activity.findViewById<View>(R.id.btnNext).performClick()
        }
        waitFor("page 2", s) { it.findViewById<android.widget.TextView>(R.id.tvPage).text == it.getString(R.string.page_of, 2, 3) }
        s.onActivity { it.findViewById<View>(R.id.btnDraw).performClick() }
        shot("22_sign_pad")
        s.onActivity { activity ->
            val pad = SignaturePadView(activity).apply { layout(0, 0, 800, 400) }
            android.widget.FrameLayout(activity).addView(pad)
            assertTrue(pad.isBlank)
            touch(pad, 60f to 220f, 160f to 60f, 220f to 260f, 330f to 120f, 420f to 240f, 540f to 110f, 700f to 190f)
            vm.useSignature(pad.toBitmap()!!)
        }
        s.recreate()
        instrumentation.waitForIdleSync()
        val before = RectF(vm.area)
        s.onActivity {
            val view = it.findViewById<View>(R.id.placement)
            // Page 595 × 842 fitted into the view, as the view does it.
            val space = 12 * it.resources.displayMetrics.density
            val scale = minOf((view.width - 2 * space) / 595f, (view.height - 2 * space) / 842f)
            val left = (view.width - 595 * scale) / 2
            val top = (view.height - 842 * scale) / 2
            fun x(f: Float) = left + f * 595 * scale
            fun y(f: Float) = top + f * 842 * scale
            touch(view, x(before.centerX()) to y(before.centerY()), x(before.centerX() - 0.2f) to y(before.centerY() - 0.1f), x(before.centerX() - 0.3f) to y(before.centerY() - 0.2f), x(before.centerX() - 0.3f) to y(before.centerY() - 0.2f))
            assertEquals(before.left - 0.3f, vm.area.left, 0.01f); assertEquals(before.top - 0.2f, vm.area.top, 0.01f)
            val moved = RectF(vm.area)
            touch(view, x(moved.right) to y(moved.bottom), x(moved.right + 0.1f) to y(moved.bottom), x(moved.right + 0.1f) to y(moved.bottom))
            assertEquals(moved.width() + 0.1f, vm.area.width(), 0.01f)
            assertEquals("not stretched", moved.width() / moved.height(), vm.area.width() / vm.area.height(), 0.05f)
        }
        shot("23_sign_placed")
        result(s, R.id.btnSave) { (file) ->
            PdfPages(file).use { pages ->
                fun ink(page: Int) = pages.render(page, 1f).let { b ->
                    (0 until b.width).sumOf { x -> ((b.height * vm.area.top).toInt()..(b.height * vm.area.bottom).toInt()).count { y -> near(b.getPixel(x, y), 16, 24, 64, 60) } }
                }
                assertTrue("signed page", ink(1) > 100)
                assertTrue("other pages untouched", ink(0) == 0 && ink(2) == 0)
            }
        }
    }

    private fun tool(mode: PdfToolMode, source: File, locked: Boolean = false, block: (ActivityScenario<PdfToolActivity>) -> Unit) =
        ActivityScenario.launch<PdfToolActivity>(PdfToolActivity.intent(context, mode)).use { s ->
            s.onActivity { ViewModelProvider(it)[PdfToolViewModel::class.java].apply { uri = Uri.fromFile(source); name = "Sample.pdf"; size = source.length(); this.locked = locked } }
            s.recreate()
            block(s)
        }

    @Test fun compressScreen() = pdf(2, "Photo", photo = photo(1500)).let { source ->
        tool(PdfToolMode.COMPRESS, source) { s ->
            shot("24_compress")
            result(s, R.id.btnRun) { (file) -> assertTrue(file.length() < source.length() / 2) }
        }
    }

    @Test fun watermarkScreen() = tool(PdfToolMode.WATERMARK, pdf(2, "Report")) { s ->
        s.onActivity {
            it.findViewById<EditText>(R.id.etWatermark).setText("গোপনীয় DRAFT")
            it.findViewById<com.google.android.material.materialswitch.MaterialSwitch>(R.id.switchNumbers).isChecked = true
        }
        shot("25_watermark")
        result(s, R.id.btnRun) { (file) ->
            assertTrue("2 / 2" in text(file))
            PdfPages(file).use { p -> File(shots, "26_watermark_result.png").outputStream().use { p.render(0, 1.5f).compress(Bitmap.CompressFormat.PNG, 100, it) } }
        }
    }

    @Test fun protectThenUnlockScreens() {
        lateinit var locked: File
        tool(PdfToolMode.PROTECT, pdf(1, "Secret")) { s ->
            s.onActivity { it.findViewById<EditText>(R.id.etPassword).setText("abc 1"); it.findViewById<EditText>(R.id.etConfirm).setText("abc 1") }
            shot("27_protect")
            result(s, R.id.btnRun) { (file) -> assertTrue(PdfEditor.isLocked(file)); locked = file.copyTo(work(), overwrite = true) }
        }
        tool(PdfToolMode.PROTECT, locked, locked = true) { s ->
            s.onActivity {
                assertFalse(it.findViewById<View>(R.id.tilConfirm).isShown)
                it.findViewById<EditText>(R.id.etPassword).setText("abc 1")
            }
            result(s, R.id.btnRun) { (file) -> assertFalse(PdfEditor.isLocked(file)) }
        }
    }

    @Test fun viewerScreen() = ActivityScenario.launch<PdfViewerActivity>(PdfViewerActivity.intent(context, Uri.fromFile(pdf(4, "Viewer")))).use { s ->
        waitFor("page picture", s) { (it.findViewById<RecyclerView>(R.id.rvPages).getChildAt(0) as? android.widget.ImageView)?.drawable != null }
        shot("28_viewer")
        s.onActivity {
            val list = it.findViewById<View>(R.id.rvPages)
            assertEquals(1f, (list as ZoomRecyclerView).zoom)
        }
        fun zoom(): Float { var z = 0f; s.onActivity { z = it.findViewById<ZoomRecyclerView>(R.id.rvPages).zoom }; return z }
        doubleTap(350f, 700f)
        assertEquals("double tap zooms in", 2.5f, zoom())
        shot("29_viewer_zoomed")
        drag(600f to 1500f, 300f to 700f)
        shot("29b_viewer_zoomed_moved")
        Thread.sleep(400)
        doubleTap(350f, 700f)
        assertEquals("and out again", 1f, zoom())
        Thread.sleep(400)
        drag(600f to 1800f, 600f to 900f)
        var first = 0
        s.onActivity { first = it.findViewById<ZoomRecyclerView>(R.id.rvPages).computeVerticalScrollOffset() }
        assertTrue("scrolls normally", first > 0)
        s.onActivity { it.findViewById<RecyclerView>(R.id.rvPages).scrollToPosition(3) }
        waitFor("last page", s) { it.findViewById<com.google.android.material.appbar.MaterialToolbar>(R.id.toolbar).subtitle == it.getString(R.string.page_of, 4, 4) }
    }

    @Test fun viewerAsksForThePassword() {
        val locked = work()
        PdfEditor.protect(pdf(1, "Secret"), "1234", locked)
        ActivityScenario.launch<PdfViewerActivity>(PdfViewerActivity.intent(context, Uri.fromFile(locked))).use { s ->
            waitFor("password dialog", s) { !it.hasWindowFocus() }
            shot("30_viewer_password")
        }
    }

    @Test fun editWordScreen_changesOneWordAndKeepsTheLogo() {
        val docx = work("docx")
        docx.outputStream().use { out -> runBlocking { PdfToWord.convert(pdf(1, "Letter"), out, true, null) { _, _ -> } } }
        ActivityScenario.launch<EditWordActivity>(EditWordActivity.intent(context, Uri.fromFile(docx))).use { s ->
            waitFor("texts", s) { it.findViewById<RecyclerView>(R.id.rvTexts).childCount >= 3 }
            fun field(activity: Activity) = activity.findViewById<RecyclerView>(R.id.rvTexts).let { list ->
                (0 until list.childCount).map { list.getChildAt(it).findViewById<EditText>(R.id.etText) }.first { "Professor" in it.text }
            }
            s.onActivity { field(it).setText("Associate Professor") }
            shot("31_edit_word")
            s.recreate() // typing survives turning the phone
            waitFor("texts again", s) { it.findViewById<RecyclerView>(R.id.rvTexts).childCount >= 3 }
            s.onActivity { assertEquals("Associate Professor", field(it).text.toString()) }
            result(s, R.id.btnSave) { (file) ->
                val texts = DocxEditor.open(context, file).texts
                assertTrue("$texts", "Associate Professor" in texts && "Md. Rahman" in texts)
                val names = java.util.zip.ZipFile(file).use { zip -> zip.entries().toList().map { it.name } }
                assertTrue("logo kept", names.any { it.startsWith("word/media/") })
                file.copyTo(File(shots, "edited.docx"), overwrite = true)
            }
        }
    }

    @Test fun otherAppsCanOpenFilesHere() {
        val expected = mapOf(
            "application/pdf" to PdfViewerActivity::class.java.name,
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document" to EditWordActivity::class.java.name
        )
        expected.forEach { (mime, activity) ->
            val intent = Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse("content://example/1"), mime).setPackage(context.packageName)
            assertEquals(activity, context.packageManager.resolveActivity(intent, 0)?.activityInfo?.name)
        }
    }
}
