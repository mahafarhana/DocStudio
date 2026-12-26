package com.docstudio.app.ui.tools

import android.net.Uri
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.ViewModel
import androidx.lifecycle.lifecycleScope
import com.docstudio.app.R
import com.docstudio.app.data.AppPrefs
import com.docstudio.app.data.ImageFormat
import com.docstudio.app.databinding.ActivityImageMakerBinding
import com.docstudio.app.engine.CardPalette
import com.docstudio.app.engine.CardSize
import com.docstudio.app.engine.PdfPages
import com.docstudio.app.engine.TextImageRenderer
import com.docstudio.app.storage.FileUtils
import com.docstudio.app.storage.OutputFile
import com.docstudio.app.ui.base.BaseToolActivity
import com.docstudio.app.ui.base.ErrorMessages
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

data class PdfSelection(val uri: Uri, val file: File, val name: String, val pageCount: Int)

class ImageMakerViewModel : ViewModel() {
    var selection: PdfSelection? = null
        private set

    /** Swaps in a new PDF and deletes the previous working copy. */
    fun replaceSelection(next: PdfSelection) {
        selection?.takeIf { it.file != next.file }?.file?.delete()
        selection = next
    }

    override fun onCleared() {
        selection?.file?.delete()
    }
}

/** Point 3: Image Maker — PDF pages → JPG/PNG images, and Text → designed image cards. */
class ImageMakerActivity : BaseToolActivity() {

    private lateinit var binding: ActivityImageMakerBinding
    private val state: ImageMakerViewModel by viewModels()
    private var previewJob: Job? = null

    private val pickPdf = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(::loadPdf)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityImageMakerBinding.inflate(layoutInflater)
        setContentView(binding.root)
        bindToolbar(binding.root, binding.toolbar)

        if (savedInstanceState == null) {
            binding.toggleMode.check(R.id.btnModePdf)
            binding.chipGroupImgFormat.check(if (AppPrefs.imageFormat == ImageFormat.PNG) R.id.chipPng else R.id.chipJpg)
        }
        updateMode()
        binding.toggleMode.addOnButtonCheckedListener { _, _, checked -> if (checked) updateMode() }

        binding.cardPdfPick.setOnClickListener { pickPdf.launch(arrayOf("application/pdf")) }
        binding.btnConvertImages.setOnClickListener { convertPdfToImages() }
        state.selection?.let(::showSelection)

        binding.etCardText.doAfterTextChanged { schedulePreview() }
        binding.chipGroupCardSize.setOnCheckedStateChangeListener { _, _ -> schedulePreview() }
        binding.chipGroupPalette.setOnCheckedStateChangeListener { _, _ -> schedulePreview() }
        binding.chipGroupAlign.setOnCheckedStateChangeListener { _, _ -> schedulePreview() }
        binding.sliderTextSize.addOnChangeListener { _, _, _ -> schedulePreview() }
        binding.btnCreateImage.setOnClickListener { createTextImage() }
        schedulePreview()
    }

    private fun updateMode() {
        val pdfMode = binding.toggleMode.checkedButtonId != R.id.btnModeText
        binding.sectionPdf.isVisible = pdfMode
        binding.sectionText.isVisible = !pdfMode
    }

    private fun loadPdf(uri: Uri) {
        val context = applicationContext
        val dialog = showBusy(getString(R.string.progress_opening))
        lifecycleScope.launch {
            try {
                val selection = withContext(Dispatchers.IO) {
                    val name = FileUtils.displayName(context, uri)
                    val file = FileUtils.copyToWork(context, uri, "pdf")
                    val count = PdfPages(file).use { it.pageCount }
                    PdfSelection(uri, file, name, count)
                }
                state.replaceSelection(selection)
                showSelection(selection)
                dialog.dismiss()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                dialog.dismiss()
                showError(getString(R.string.error_open_pdf) + "\n\n" + ErrorMessages.of(context, e))
            }
        }
    }

    private fun showSelection(selection: PdfSelection) {
        binding.tvPdfName.text = selection.name
        binding.tvPdfInfo.text = resources.getQuantityString(R.plurals.pages_count, selection.pageCount, selection.pageCount)
        binding.btnConvertImages.isEnabled = selection.pageCount > 0
        lifecycleScope.launch {
            val preview = withContext(Dispatchers.IO) {
                runCatching { PdfPages(selection.file).use { it.render(0, 1.2f, 1400) } }.getOrNull()
            }
            binding.ivPdfPreview.isVisible = preview != null
            preview?.let(binding.ivPdfPreview::setImageBitmap)
        }
    }

    private fun convertPdfToImages() {
        val selection = state.selection ?: return
        val format = if (binding.chipGroupImgFormat.checkedChipId == R.id.chipPng) ImageFormat.PNG else ImageFormat.JPG
        val scale = when (binding.chipGroupResolution.checkedChipId) {
            R.id.chipRes1 -> 1.5f
            R.id.chipRes3 -> 3f
            else -> 2f
        }
        val quality = if (format == ImageFormat.PNG) 100 else AppPrefs.jpegQuality
        val base = FileUtils.sanitize(FileUtils.baseName(selection.name)) + "_page"
        val context = applicationContext
        work.run(getString(R.string.progress_rendering_pages), base) { progress ->
            PdfPages(selection.file).use { pages ->
                val total = pages.pageCount
                (0 until total).map { index ->
                    progress.update(index + 1, total, null)
                    val bitmap = pages.render(index, scale)
                    try {
                        val out = FileUtils.workFile(context, format.ext)
                        out.outputStream().use { bitmap.compress(format.compress, quality, it) }
                        OutputFile(out, "${base}_${index + 1}.${format.ext}", format.mime)
                    } finally {
                        bitmap.recycle()
                    }
                }
            }
        }
    }

    private fun currentCardSize() = when (binding.chipGroupCardSize.checkedChipId) {
        R.id.chipStory -> CardSize.STORY
        R.id.chipWide -> CardSize.WIDE
        else -> CardSize.SQUARE
    }

    private fun currentPalette() = when (binding.chipGroupPalette.checkedChipId) {
        R.id.chipOcean -> CardPalette.OCEAN
        R.id.chipForest -> CardPalette.FOREST
        R.id.chipMidnight -> CardPalette.MIDNIGHT
        R.id.chipPaper -> CardPalette.PAPER
        else -> CardPalette.SUNSET
    }

    private fun cardText(): String =
        binding.etCardText.text?.toString().orEmpty().ifBlank { getString(R.string.image_text_placeholder) }

    private fun schedulePreview() {
        previewJob?.cancel()
        previewJob = lifecycleScope.launch {
            delay(PREVIEW_DEBOUNCE_MS)
            val text = cardText()
            val size = currentCardSize()
            val palette = currentPalette()
            val textSize = binding.sliderTextSize.value
            val centered = binding.chipGroupAlign.checkedChipId != R.id.chipLeft
            val bitmap = withContext(Dispatchers.Default) {
                TextImageRenderer.render(text, size, palette, textSize, centered, scale = 0.4f)
            }
            binding.ivTextPreview.setImageBitmap(bitmap)
        }
    }

    private fun createTextImage() {
        val text = cardText()
        val size = currentCardSize()
        val palette = currentPalette()
        val textSize = binding.sliderTextSize.value
        val centered = binding.chipGroupAlign.checkedChipId != R.id.chipLeft
        val format = AppPrefs.imageFormat
        val quality = if (format == ImageFormat.PNG) 100 else AppPrefs.jpegQuality
        val firstLine = binding.etCardText.text?.toString().orEmpty().lines().firstOrNull { it.isNotBlank() }
        val base = firstLine?.let { FileUtils.sanitize(it.take(24)) } ?: FileUtils.timestampName("Image")
        val context = applicationContext
        work.run(getString(R.string.progress_creating_image), base) {
            val bitmap = TextImageRenderer.render(text, size, palette, textSize, centered)
            try {
                val out = FileUtils.workFile(context, format.ext)
                out.outputStream().use { bitmap.compress(format.compress, quality, it) }
                listOf(OutputFile(out, "$base.${format.ext}", format.mime))
            } finally {
                bitmap.recycle()
            }
        }
    }

    private companion object {
        const val PREVIEW_DEBOUNCE_MS = 150L
    }
}
