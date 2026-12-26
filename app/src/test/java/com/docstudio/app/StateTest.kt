package com.docstudio.app

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.docstudio.app.data.AppPrefs
import com.docstudio.app.data.ImageFormat
import com.docstudio.app.data.Mime
import com.docstudio.app.data.RecentFile
import com.docstudio.app.data.RecentFilesStore
import com.docstudio.app.data.SaveLocation
import com.docstudio.app.engine.PageSize
import com.docstudio.app.engine.ScanFilter
import com.docstudio.app.permission.PermissionHelper
import com.docstudio.app.storage.FileActions
import com.docstudio.app.storage.FileSaver
import com.docstudio.app.storage.FileUtils
import com.docstudio.app.storage.OutputFile
import com.docstudio.app.ui.base.CreateDocumentContract
import com.docstudio.app.ui.base.ErrorMessages
import com.docstudio.app.ui.base.WorkState
import com.docstudio.app.ui.base.WorkViewModel
import com.docstudio.app.ui.common.Tool
import com.docstudio.app.ui.tools.PdfMakerViewModel
import com.docstudio.app.ui.tools.ScannerViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch

/** Settings, recent files, storage helpers, intents and view-models. */
@RunWith(AndroidJUnit4::class)
class StateTest {
    private val app: Application = ApplicationProvider.getApplicationContext()

    private fun waitUntil(what: String, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + 15_000
        while (true) {
            shadowOf(Looper.getMainLooper()).idle()
            if (condition()) return
            if (System.currentTimeMillis() > end) throw AssertionError("Timed out: $what")
            Thread.sleep(2)
        }
    }

    // ---- AppPrefs ----
    @Test fun prefs_defaults() {
        assertEquals(SaveLocation.DEVICE, AppPrefs.saveLocation)
        assertEquals(ImageFormat.JPG, AppPrefs.imageFormat)
        assertEquals(PageSize.A4, AppPrefs.pageSize)
        assertEquals(ScanFilter.MAGIC, AppPrefs.scanFilter)
        assertEquals(90, AppPrefs.jpegQuality)
        assertTrue(AppPrefs.ocrFallback && !AppPrefs.dynamicColor)
        assertFalse(AppPrefs.shareAfterSave || AppPrefs.onboardingDone)
    }
    @Test fun prefs_persistAcrossInit() {
        AppPrefs.pageSize = PageSize.LETTER; AppPrefs.imageFormat = ImageFormat.PNG; AppPrefs.draftBody = "draft"
        AppPrefs.init(app)
        assertEquals(PageSize.LETTER, AppPrefs.pageSize)
        assertEquals(ImageFormat.PNG, AppPrefs.imageFormat)
        assertEquals("draft", AppPrefs.draftBody)
    }
    @Test fun prefs_qualityClampedLow() { AppPrefs.jpegQuality = 1; assertEquals(50, AppPrefs.jpegQuality) }
    @Test fun prefs_qualityClampedHigh() { AppPrefs.jpegQuality = 500; assertEquals(100, AppPrefs.jpegQuality) }
    @Test fun prefs_unknownEnumFallsBack() {
        app.getSharedPreferences("docstudio_prefs", Context.MODE_PRIVATE).edit().putString("page_size", "A0").commit()
        assertEquals(PageSize.A4, AppPrefs.pageSize)
    }

    // ---- RecentFilesStore ----
    private fun recent(id: Int, at: Long = 0) = RecentFile("content://t/$id", "$id.pdf", Mime.PDF, 1, at, "Documents")
    private val recents get() = RecentFilesStore.files.value

    @Test fun recents_startEmpty() = assertTrue(recents.isEmpty())
    @Test fun recents_newestFirst() {
        RecentFilesStore.add(listOf(recent(1))); RecentFilesStore.add(listOf(recent(2)))
        assertEquals(listOf(recent(2), recent(1)), recents)
    }
    @Test fun recents_reAddReplacesAndMovesToTop() {
        RecentFilesStore.add(listOf(recent(1))); RecentFilesStore.add(listOf(recent(2))); RecentFilesStore.add(listOf(recent(1, 9)))
        assertEquals(listOf(recent(1, 9), recent(2)), recents)
    }
    @Test fun recents_cappedAt300() {
        RecentFilesStore.add((1..350).map { recent(it) })
        assertEquals(300, recents.size)
        assertEquals(recent(1), recents.first())
    }
    @Test fun recents_removeAndClear() {
        RecentFilesStore.add(listOf(recent(1), recent(2)))
        RecentFilesStore.remove("content://t/1"); assertEquals(listOf(recent(2)), recents)
        RecentFilesStore.remove("content://missing"); assertEquals(1, recents.size)
        RecentFilesStore.clear(); assertTrue(recents.isEmpty())
    }
    @Test fun recents_surviveReload() {
        val file = recent(1, 5).copy(name = "\"quoted\" বাংলা.pdf")
        RecentFilesStore.add(listOf(file)); RecentFilesStore.init(app)
        assertEquals(listOf(file), recents)
    }
    @Test fun recents_corruptJsonGivesEmptyList() {
        app.getSharedPreferences("docstudio_recents", Context.MODE_PRIVATE).edit().putString("recent_files", "{oops").commit()
        RecentFilesStore.init(app); assertTrue(recents.isEmpty())
    }

    // ---- storage ----
    @Test fun workFile_uniqueInCacheWithExtension() {
        val a = FileUtils.workFile(app, "pdf"); val b = FileUtils.workFile(app, "pdf")
        assertTrue(a != b && a.extension == "pdf" && a.parentFile == File(app.cacheDir, "work"))
    }
    @Test fun workDir_sizeAndClear() {
        FileUtils.clearWorkDir(app)
        FileUtils.workFile(app, "bin").writeBytes(ByteArray(100)); FileUtils.workFile(app, "bin").writeBytes(ByteArray(23))
        assertEquals(123, FileUtils.workDirSize(app))
        FileUtils.clearWorkDir(app); assertEquals(0, FileUtils.workDirSize(app))
    }
    @Test fun workDir_onlyStaleFilesDeleted() {
        val old = FileUtils.workFile(app, "a").apply { writeText("x"); setLastModified(System.currentTimeMillis() - 25 * 3_600_000L) }
        val fresh = FileUtils.workFile(app, "b").apply { writeText("x") }
        FileUtils.deleteStaleWorkFiles(app)
        assertTrue(!old.exists() && fresh.exists())
    }
    @Test fun copyToWork_copiesBytes() {
        val source = FileUtils.workFile(app, "src").apply { writeText("hello") }
        assertEquals("hello", FileUtils.copyToWork(app, Uri.fromFile(source), "txt").readText())
    }
    @Test fun displayName_fallsBackToPath() = assertEquals("a b.pdf", FileUtils.displayName(app, Uri.parse("file:///x/a%20b.pdf")))
    @Test fun size_unknownProvider() = assertEquals(-1L, FileUtils.size(app, Uri.parse("content://nobody/1")))
    @Test fun plainText_byExtensionIgnoringCase() {
        val uri = Uri.parse("content://nobody/1")
        assertTrue(FileUtils.isPlainText(app, uri, "A.TXT")); assertFalse(FileUtils.isPlainText(app, uri, "a.docx"))
    }
    @Test fun locationLabel_byType() {
        assertEquals("Pictures/DocStudio", FileSaver.deviceLocationLabel(Mime.PNG))
        assertEquals("Documents/DocStudio", FileSaver.deviceLocationLabel(Mime.PDF))
    }
    @Test fun saveToUri_writesContent() {
        val uri = Uri.parse("content://t/out"); val sink = ByteArrayOutputStream()
        shadowOf(app.contentResolver).registerOutputStream(uri, sink)
        val item = FileSaver.saveToUri(app, OutputFile(FileUtils.workFile(app, "txt").apply { writeText("data") }, "o.txt", Mime.TXT), uri)
        assertEquals("data", sink.toString()); assertEquals(4L, item.size)
    }

    // ---- intents ----
    private fun shared(vararg mimes: String): Intent {
        val activity = org.robolectric.Robolectric.buildActivity(Activity::class.java).get()
        FileActions.share(activity, mimes.indices.map { Uri.parse("content://t/$it") }, mimes.toList())
        @Suppress("DEPRECATION")
        return shadowOf(activity).nextStartedActivity.getParcelableExtra(Intent.EXTRA_INTENT)!!
    }
    @Test fun share_single() = shared(Mime.PDF).let {
        assertEquals(Intent.ACTION_SEND, it.action); assertEquals(Mime.PDF, it.type)
        assertTrue(it.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
    }
    @Test fun share_manySameType() = shared(Mime.JPG, Mime.JPG).let {
        assertEquals(Intent.ACTION_SEND_MULTIPLE, it.action); assertEquals(Mime.JPG, it.type); assertEquals(2, it.clipData!!.itemCount)
    }
    @Test fun share_mixedTypesUseWildcard() = assertEquals("*/*", shared(Mime.JPG, Mime.PDF).type)
    private class OpenContext(base: Context, val allow: (Intent) -> Boolean) : android.content.ContextWrapper(base) {
        val tried = mutableListOf<Intent>()
        override fun startActivity(intent: Intent) {
            @Suppress("DEPRECATION")
            val target = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: intent
            tried += target
            if (!allow(target)) throw if (target.action == Intent.ACTION_EDIT) android.content.ActivityNotFoundException() else SecurityException()
        }
    }
    private fun opened(mime: String, allow: (Intent) -> Boolean = { true }): List<Intent> =
        OpenContext(app, allow).also { FileActions.open(it, Uri.parse("content://t/1"), mime) }.tried
    private fun canWrite(intent: Intent) = intent.flags and Intent.FLAG_GRANT_WRITE_URI_PERMISSION != 0

    @Test fun open_wordFileIsEditable() = opened(Mime.DOCX).single().let {
        assertEquals(Intent.ACTION_EDIT, it.action); assertEquals(Mime.DOCX, it.type)
        assertTrue(canWrite(it)); assertTrue(it.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
    }
    @Test fun open_pdfIsReadOnly() = opened(Mime.PDF).single().let {
        assertEquals(Intent.ACTION_VIEW, it.action); assertFalse(canWrite(it))
    }
    @Test fun open_wordFileFallsBackToViewing() {
        val viewer = opened(Mime.DOCX) { it.action == Intent.ACTION_VIEW }.last()
        assertEquals(Intent.ACTION_VIEW, viewer.action); assertTrue(canWrite(viewer))
        val readOnly = opened(Mime.DOCX) { !canWrite(it) }.last()
        assertEquals(Intent.ACTION_VIEW, readOnly.action); assertFalse(canWrite(readOnly))
    }
    @Test fun createDocument_intentAndResult() {
        val contract = CreateDocumentContract()
        val intent = contract.createIntent(app, CreateDocumentContract.Input("a.pdf", Mime.PDF))
        assertEquals(Intent.ACTION_CREATE_DOCUMENT, intent.action); assertEquals(Mime.PDF, intent.type)
        assertEquals("a.pdf", intent.getStringExtra(Intent.EXTRA_TITLE))
        val uri = Uri.parse("content://t/1")
        assertEquals(uri, contract.parseResult(Activity.RESULT_OK, Intent().setData(uri)))
        assertNull(contract.parseResult(Activity.RESULT_CANCELED, Intent().setData(uri)))
    }
    @Test fun tools_allPointToDeclaredActivities() = Tool.entries.forEach {
        assertTrue("$it", it.intent(app).resolveActivityInfo(app.packageManager, 0) != null)
    }
    @Test fun permission_notNeededOnModernAndroid() {
        assertFalse(PermissionHelper.needsLegacyWrite()); assertTrue(PermissionHelper.allEssentialGranted(app))
    }
    @Test @Config(sdk = [28]) fun permission_neededOnAndroid9() {
        assertTrue(PermissionHelper.needsLegacyWrite()); assertFalse(PermissionHelper.hasLegacyWrite(app))
        shadowOf(app).grantPermissions(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
        assertTrue(PermissionHelper.hasLegacyWrite(app))
    }

    // ---- error messages ----
    @Test fun error_usesExceptionMessage() = assertEquals("boom", ErrorMessages.of(app, IOException("boom")))
    @Test fun error_blankMessageIsGeneric() = assertEquals(app.getString(R.string.error_generic), ErrorMessages.of(app, IOException(" ")))
    @Test fun error_outOfMemory() = assertEquals(app.getString(R.string.error_out_of_memory), ErrorMessages.of(app, OutOfMemoryError("raw")))

    // ---- WorkViewModel ----
    private fun output(name: String) = OutputFile(FileUtils.workFile(app, "tmp").apply { writeText(name) }, name, Mime.PDF)
    private fun ready(vararg names: String) = WorkViewModel(app).also { vm ->
        vm.run("m", "s") { names.map(::output) }
        waitUntil("ready") { vm.state.value is WorkState.Ready && !vm.isBusy }
    }

    @Test fun work_readyWithOutputs() = ready("a.pdf").let { assertEquals("a.pdf", it.pending.single().displayName); assertEquals("s", it.suggestedName) }
    @Test fun work_noOutputsFails() {
        val vm = WorkViewModel(app).also { it.run("m", "s") { emptyList() } }
        waitUntil("failed") { vm.state.value == WorkState.Failed(app.getString(R.string.error_nothing_produced)) }
    }
    @Test fun work_exceptionBecomesFailed() {
        val vm = WorkViewModel(app).also { it.run("m", "s") { throw IOException("bad file") } }
        waitUntil("failed") { vm.state.value == WorkState.Failed("bad file") }
    }
    @Test fun work_secondRunIgnoredWhileBusy() {
        val gate = CountDownLatch(1); var second = false
        val vm = WorkViewModel(app)
        vm.run("m", "s") { gate.await(); listOf(output("a.pdf")) }
        vm.run("m", "s") { second = true; emptyList() }
        gate.countDown(); waitUntil("ready") { vm.state.value is WorkState.Ready }
        assertFalse(second)
    }
    @Test fun work_reportsProgress() {
        val gate = CountDownLatch(1); val vm = WorkViewModel(app)
        vm.run("m", "s") { it.update(2, 5, null); gate.await(); listOf(output("a.pdf")) }
        waitUntil("progress") { vm.state.value == WorkState.Working("m", 2, 5) }
        gate.countDown(); waitUntil("ready") { vm.state.value is WorkState.Ready }
    }
    @Test fun work_newRunDeletesOldOutputs() {
        val vm = ready("a.pdf"); val old = vm.pending.single().file
        vm.run("m", "s") { listOf(output("b.pdf")) }
        waitUntil("second") { vm.pending.singleOrNull()?.displayName == "b.pdf" }
        assertFalse(old.exists())
    }
    @Test fun work_applyNameSingle() = ready("a.pdf").let { it.applyName("x/y"); assertEquals("x_y.pdf", it.pending.single().displayName) }
    @Test fun work_applyNameNumbersMany() =
        ready("a.jpg", "b.jpg").let { it.applyName("p"); assertEquals(listOf("p_1.jpg", "p_2.jpg"), it.pending.map { o -> o.displayName }) }
    @Test fun work_saveToDocumentUpdatesRecents() {
        val vm = ready("a.pdf"); val file = vm.pending.single().file; val uri = Uri.parse("content://t/doc")
        shadowOf(app.contentResolver).registerOutputStream(uri, ByteArrayOutputStream())
        vm.shareAfter = true; vm.saveToDocument(uri)
        waitUntil("saved") { vm.state.value is WorkState.Saved }
        assertTrue((vm.state.value as WorkState.Saved).share)
        assertEquals(uri.toString(), recents.first().uri)
        assertTrue(vm.pending.isEmpty() && !file.exists())
    }
    @Test fun work_saveWithNothingPendingIsNoOp() = WorkViewModel(app).let { it.saveToDevice(); assertEquals(WorkState.Idle, it.state.value) }

    // ---- tool view-models ----
    private val u = (1..3).map { Uri.parse("content://img/$it") }
    @Test fun pdfMaker_addKeepsOrderAndDropsDuplicates() =
        PdfMakerViewModel().let { it.add(listOf(u[0], u[1])); it.add(listOf(u[1], u[2])); assertEquals(u, it.pages.value) }
    @Test fun pdfMaker_removeAndReorder() =
        PdfMakerViewModel().let { it.add(u); it.set(u.reversed()); it.remove(u[1]); assertEquals(listOf(u[2], u[0]), it.pages.value) }

    private fun photo() = Uri.fromFile(FileUtils.workFile(app, "jpg").apply {
        val b = Bitmap.createBitmap(1200, 1200, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.LTGRAY) }
        outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 90, it) }
    })
    @Test fun scanner_originalShowsSourcePages() = ScannerViewModel(app).let {
        it.setFilter(ScanFilter.ORIGINAL); it.setScan(u, null)
        assertEquals(u, it.pages.value); assertFalse(it.processing.value)
    }
    @Test fun scanner_filterProducesNewPagesAndIsRemembered() {
        val source = listOf(photo()); val vm = ScannerViewModel(app)
        vm.setScan(source, null); vm.setFilter(ScanFilter.GRAYSCALE)
        waitUntil("filtered") { vm.pages.value.size == 1 }
        assertTrue(vm.pages.value != source); assertEquals(ScanFilter.GRAYSCALE, AppPrefs.scanFilter)
    }
    @Test fun scanner_unreadablePageReportsFailure() {
        val bad = listOf(Uri.fromFile(FileUtils.workFile(app, "jpg").apply { writeText("x") })); val vm = ScannerViewModel(app)
        vm.setScan(bad, null)
        waitUntil("failure") { vm.failure.value != null && !vm.processing.value }
        assertEquals(bad, vm.pages.value)
    }
    @Test fun scanner_switchingFilterQuicklyKeepsSaveDisabledUntilDone() {
        val vm = ScannerViewModel(app)
        vm.setScan(List(4) { photo() }, null)
        vm.setFilter(ScanFilter.GRAYSCALE)
        waitUntil("processing finished") { !vm.processing.value }
        assertEquals("processing=false before the new filter's pages were ready", 4, vm.pages.value.size)
    }
    @Test fun scanner_switchingToOriginalWhileFilteringShowsSource() {
        val source = List(3) { photo() }; val vm = ScannerViewModel(app)
        vm.setScan(source, null); vm.setFilter(ScanFilter.ORIGINAL)
        repeat(100) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(10) }
        assertEquals(source, vm.pages.value); assertFalse(vm.processing.value); assertNull(vm.failure.value)
    }
}
