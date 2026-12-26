package com.docstudio.app.ui.tools

import android.app.Application
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.FileProvider
import androidx.core.view.isVisible
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewModelScope
import androidx.recyclerview.widget.GridLayoutManager
import com.docstudio.app.R
import com.docstudio.app.data.AppPrefs
import com.docstudio.app.data.Mime
import com.docstudio.app.databinding.ActivityScannerBinding
import com.docstudio.app.databinding.DialogTextResultBinding
import com.docstudio.app.engine.BitmapLoader
import com.docstudio.app.engine.DocBlock
import com.docstudio.app.engine.DocScanner
import com.docstudio.app.engine.DocxWriter
import com.docstudio.app.engine.OcrEngine
import com.docstudio.app.engine.PdfBuilder
import com.docstudio.app.engine.ScanFilter
import com.docstudio.app.storage.FileUtils
import com.docstudio.app.storage.OutputFile
import com.docstudio.app.ui.base.BaseToolActivity
import com.docstudio.app.ui.base.ErrorMessages
import com.docstudio.app.ui.common.bindScanFilters
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Collections

enum class ScanMode { IMAGE, PDF }

/** Holds the scanned pages and applies the chosen [ScanFilter] to them in the background. */
class ScannerViewModel(application: Application) : AndroidViewModel(application) {

    /** Pages shown, saved and read: the scanner's output with [filter] applied. */
    val pages = MutableStateFlow<List<Uri>>(emptyList())
    val processing = MutableStateFlow(false)
    val failure = MutableStateFlow<Throwable?>(null)

    var filter: ScanFilter = AppPrefs.scanFilter
        private set
    var pdfUri: Uri? = null
        private set
    var started = false

    /** True once Google's scanner proved unavailable; pages then come from the camera app or picker. */
    var fallback = false

    /** Where the camera app is writing the current photo (kept here to survive rotation). */
    var pendingPhoto: Uri? = null

    private var originals: List<Uri> = emptyList()

    /** Fallback mode adds pages one capture/pick at a time instead of replacing the whole scan. */
    fun addPages(uris: List<Uri>) {
        if (uris.isNotEmpty()) setScan(originals + uris, null)
    }
    private var filtered: List<File> = emptyList()
    private var job: Job? = null

    fun setScan(uris: List<Uri>, pdf: Uri?) {
        originals = uris
        pdfUri = pdf
        refresh()
    }

    fun setFilter(value: ScanFilter) {
        if (value == filter) return
        filter = value
        AppPrefs.scanFilter = value
        refresh()
    }

    private fun refresh() {
        job?.cancel()
        val sources = originals
        val mode = filter
        if (mode == ScanFilter.ORIGINAL || sources.isEmpty()) {
            replaceFiltered(emptyList())
            pages.value = sources
            processing.value = false
            return
        }
        processing.value = true
        val context: Context = getApplication()
        job = viewModelScope.launch {
            val created = Collections.synchronizedList(mutableListOf<File>())
            try {
                // Two pages at a time: roughly halves the wait while keeping memory bounded.
                val gate = Semaphore(PARALLEL_PAGES)
                val files = withContext(Dispatchers.Default) {
                    sources.map { uri ->
                        async {
                            gate.withPermit {
                                ensureActive()
                                filterPage(context, uri, mode).also { created += it }
                            }
                        }
                    }.awaitAll()
                }
                replaceFiltered(files)
                pages.value = files.map(Uri::fromFile)
                processing.value = false
            } catch (e: CancellationException) {
                created.forEach { it.delete() }
                throw e
            } catch (e: Throwable) {
                created.forEach { it.delete() }
                // A cancelled job must not touch the state: a newer one already owns it.
                ensureActive()
                pages.value = sources
                failure.value = e
                processing.value = false
            }
        }
    }

    private fun filterPage(context: Context, uri: Uri, mode: ScanFilter): File {
        val bitmap = BitmapLoader.load(context, uri, MAX_DIM)
        try {
            val shown = mode.apply(bitmap)
            try {
                val out = FileUtils.workFile(context, "jpg")
                out.outputStream().use { shown.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, it) }
                return out
            } finally {
                if (shown !== bitmap) shown.recycle()
            }
        } finally {
            bitmap.recycle()
        }
    }

    private fun replaceFiltered(files: List<File>) {
        filtered.forEach { it.delete() }
        filtered = files
    }

    override fun onCleared() {
        replaceFiltered(emptyList())
    }

    private companion object {
        const val MAX_DIM = 3000
        const val JPEG_QUALITY = 92
        const val PARALLEL_PAGES = 2
    }
}

/** Points 6 & 7: Image Scanner (JPG pages + OCR) and Full PDF Scanner (multi-page PDF), with scan modes. */
class ScannerActivity : BaseToolActivity() {

    private lateinit var binding: ActivityScannerBinding
    private val scans: ScannerViewModel by viewModels()
    private lateinit var mode: ScanMode
    private lateinit var adapter: PageAdapter

    private val scanLauncher = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        val scanResult = DocScanner.parse(result) ?: return@registerForActivityResult
        scans.setScan(scanResult.pages?.map { it.imageUri }.orEmpty(), scanResult.pdf?.uri)
    }

    private val takePhoto = registerForActivityResult(ActivityResultContracts.TakePicture()) { taken ->
        val photo = scans.pendingPhoto
        scans.pendingPhoto = null
        if (taken && photo != null) scans.addPages(listOf(photo))
    }

    private val pickImages = registerForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(MAX_PICK)) {
        scans.addPages(it)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityScannerBinding.inflate(layoutInflater)
        setContentView(binding.root)
        bindToolbar(binding.root, binding.toolbar)
        mode = runCatching { ScanMode.valueOf(intent.getStringExtra(EXTRA_MODE).orEmpty()) }.getOrDefault(ScanMode.PDF)
        binding.toolbar.setTitle(if (mode == ScanMode.PDF) R.string.tool_pdf_scanner else R.string.tool_image_scanner)
        binding.tvEmptyMessage.setText(
            if (mode == ScanMode.PDF) R.string.scan_empty_message_pdf else R.string.scan_empty_message_image
        )
        binding.btnSave.setText(if (mode == ScanMode.PDF) R.string.scan_save_pdf else R.string.scan_save_images)
        applyFallbackLabels()

        adapter = PageAdapter(removable = false) { }
        binding.rvScans.layoutManager = GridLayoutManager(this, 2)
        binding.rvScans.adapter = adapter

        binding.chipGroupFilter.bindScanFilters(scans.filter, scans::setFilter)
        binding.btnStartScan.setOnClickListener { startScan() }
        binding.btnRescan.setOnClickListener { startScan() }
        binding.btnOcr.setOnClickListener { runOcr() }
        binding.btnSave.setOnClickListener { saveScan() }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    combine(scans.pages, scans.processing, ::Pair).collect { (pages, processing) ->
                        adapter.submit(pages)
                        binding.emptyState.isVisible = pages.isEmpty()
                        binding.rvScans.isVisible = pages.isNotEmpty()
                        binding.bottomBar.isVisible = pages.isNotEmpty()
                        binding.tvScanInfo.text = if (processing) getString(R.string.progress_applying_filter)
                        else resources.getQuantityString(R.plurals.pages_scanned, pages.size, pages.size)
                        binding.btnSave.isEnabled = !processing
                        binding.btnOcr.isEnabled = !processing
                    }
                }
                scans.failure.collect { error ->
                    if (error != null) {
                        scans.failure.value = null
                        showError(ErrorMessages.of(this@ScannerActivity, error))
                    }
                }
            }
        }

        if (!scans.started) {
            scans.started = true
            startScan()
        }
    }

    private fun startScan() {
        if (scans.fallback) {
            showFallbackChooser(explain = false)
            return
        }
        DocScanner.start(this, scanLauncher, includePdf = mode == ScanMode.PDF) {
            // Typically old or limited Play services (e.g. POS terminals): keep the tool usable.
            scans.fallback = true
            applyFallbackLabels()
            showFallbackChooser(explain = true)
        }
    }

    private fun applyFallbackLabels() {
        if (!scans.fallback) return
        binding.tvEmptyMessage.setText(R.string.scan_empty_message_fallback)
        binding.btnRescan.setText(R.string.add_images)
    }

    private fun showFallbackChooser(explain: Boolean) {
        val builder = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.scan_fallback_title)
            .setPositiveButton(R.string.scan_take_photo) { _, _ -> launchCamera() }
            .setNeutralButton(R.string.scan_choose_images) { _, _ ->
                pickImages.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            }
            .setNegativeButton(R.string.action_cancel, null)
        if (explain) builder.setMessage(R.string.scan_fallback_message)
        builder.show()
    }

    private fun launchCamera() {
        val file = FileUtils.workFile(this, "jpg")
        val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
        scans.pendingPhoto = uri
        try {
            takePhoto.launch(uri)
        } catch (e: ActivityNotFoundException) {
            scans.pendingPhoto = null
            showError(getString(R.string.error_no_camera_app))
        }
    }

    private fun saveScan() {
        val pages = scans.pages.value
        if (pages.isEmpty() || scans.processing.value) return
        val context = applicationContext
        val base = FileUtils.timestampName("Scan")
        if (mode == ScanMode.PDF) {
            // The scanner's own PDF only matches the Original mode; any other mode is rebuilt from the
            // filtered pages, as is a scan that came back without a PDF.
            val scannerPdf = scans.pdfUri.takeIf { scans.filter == ScanFilter.ORIGINAL }
            work.run(getString(R.string.progress_preparing), base) { progress ->
                val out = if (scannerPdf != null) {
                    FileUtils.copyToWork(context, scannerPdf, "pdf")
                } else {
                    FileUtils.workFile(context, "pdf").also { file ->
                        PdfBuilder.imagesToPdf(context, pages, null, 0f, PDF_MAX_DIM, file) { current, total ->
                            progress.update(current, total, null)
                        }
                    }
                }
                listOf(OutputFile(out, "$base.pdf", Mime.PDF))
            }
        } else {
            work.run(getString(R.string.progress_preparing), base) { progress ->
                pages.mapIndexed { index, uri ->
                    progress.update(index + 1, pages.size, null)
                    val out = FileUtils.copyToWork(context, uri, "jpg")
                    OutputFile(out, "${base}_${index + 1}.jpg", Mime.JPG)
                }
            }
        }
    }

    private fun runOcr() {
        val pages = scans.pages.value
        if (pages.isEmpty() || scans.processing.value) return
        val context = applicationContext
        val dialog = showBusy(getString(R.string.progress_reading_text))
        lifecycleScope.launch {
            try {
                val text = withContext(Dispatchers.IO) {
                    pages.mapIndexed { index, uri ->
                        val pageText = OcrEngine.fromUri(context, uri).trim()
                        if (pages.size > 1) context.getString(R.string.ocr_page_header, index + 1) + "\n" + pageText
                        else pageText
                    }.joinToString("\n\n")
                }
                dialog.dismiss()
                if (text.isBlank()) {
                    Toast.makeText(context, R.string.ocr_no_text, Toast.LENGTH_LONG).show()
                } else {
                    showOcrResult(text)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                dialog.dismiss()
                showError(ErrorMessages.of(context, e))
            }
        }
    }

    private fun showOcrResult(text: String) {
        val view = DialogTextResultBinding.inflate(layoutInflater)
        view.tvText.text = text
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.ocr_result_title)
            .setView(view.root)
            .setPositiveButton(R.string.action_copy) { _, _ ->
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText(getString(R.string.ocr_result_title), text))
                Toast.makeText(this, R.string.copied, Toast.LENGTH_SHORT).show()
            }
            .setNeutralButton(R.string.ocr_save_docx) { _, _ -> saveTextAsDocx(text) }
            .setNegativeButton(R.string.action_close, null)
            .show()
    }

    private fun saveTextAsDocx(text: String) {
        val context = applicationContext
        val base = FileUtils.timestampName("ScanText")
        work.run(getString(R.string.progress_creating_document), base) {
            val blocks = text.lines().map { DocBlock.Paragraph(it, compact = true) }
            val out = FileUtils.workFile(context, "docx")
            out.outputStream().use { DocxWriter.write(blocks, it) }
            listOf(OutputFile(out, "$base.docx", Mime.DOCX))
        }
    }

    companion object {
        private const val EXTRA_MODE = "mode"
        private const val PDF_MAX_DIM = 3000
        private const val MAX_PICK = 50

        fun intent(context: Context, mode: ScanMode): Intent =
            Intent(context, ScannerActivity::class.java).putExtra(EXTRA_MODE, mode.name)
    }
}
