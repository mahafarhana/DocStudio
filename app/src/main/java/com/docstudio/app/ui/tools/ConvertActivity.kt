package com.docstudio.app.ui.tools

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.view.isVisible
import androidx.lifecycle.ViewModel
import androidx.lifecycle.lifecycleScope
import com.docstudio.app.R
import com.docstudio.app.data.AppPrefs
import com.docstudio.app.data.Mime
import com.docstudio.app.databinding.ActivityConvertBinding
import com.docstudio.app.engine.DocBlock
import com.docstudio.app.engine.DocMarkup
import com.docstudio.app.engine.DocxReader
import com.docstudio.app.engine.OcrEngine
import com.docstudio.app.engine.OcrLine
import com.docstudio.app.engine.PageSize
import com.docstudio.app.engine.PdfBuilder
import com.docstudio.app.engine.PdfToWord
import com.docstudio.app.storage.FileUtils
import com.docstudio.app.storage.OutputFile
import com.docstudio.app.ui.base.BaseToolActivity
import com.docstudio.app.ui.common.setToolIcon
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

enum class ConvertMode { PDF_TO_DOC, DOC_TO_PDF }

data class SelectedFile(val uri: Uri, val name: String, val size: Long, val isText: Boolean)

class ConvertViewModel : ViewModel() {
    var selected: SelectedFile? = null
}

/** Points 4 & 5: PDF → Word (.docx, with OCR for scanned pages) and Word/Text → PDF. */
class ConvertActivity : BaseToolActivity() {

    private lateinit var binding: ActivityConvertBinding
    private val state: ConvertViewModel by viewModels()
    private lateinit var mode: ConvertMode

    private val pickFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(::onFilePicked)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityConvertBinding.inflate(layoutInflater)
        setContentView(binding.root)
        bindToolbar(binding.root, binding.toolbar)
        mode = runCatching { ConvertMode.valueOf(intent.getStringExtra(EXTRA_MODE).orEmpty()) }
            .getOrDefault(ConvertMode.PDF_TO_DOC)

        val pdfToDoc = mode == ConvertMode.PDF_TO_DOC
        binding.toolbar.setTitle(if (pdfToDoc) R.string.tool_pdf_to_doc else R.string.tool_doc_to_pdf)
        binding.tvHeroTitle.setText(if (pdfToDoc) R.string.convert_pdf_to_doc_title else R.string.convert_doc_to_pdf_title)
        binding.tvHeroDesc.setText(if (pdfToDoc) R.string.convert_pdf_to_doc_desc else R.string.convert_doc_to_pdf_desc)
        binding.tvNote.setText(if (pdfToDoc) R.string.convert_pdf_to_doc_note else R.string.convert_doc_to_pdf_note)
        if (pdfToDoc) {
            binding.ivFrom.setToolIcon(R.drawable.ic_pdf, R.color.tool_pdf_bg, R.color.tool_pdf_fg)
            binding.ivTo.setToolIcon(R.drawable.ic_doc, R.color.tool_doc_bg, R.color.tool_doc_fg)
        } else {
            binding.ivFrom.setToolIcon(R.drawable.ic_doc, R.color.tool_doc_bg, R.color.tool_doc_fg)
            binding.ivTo.setToolIcon(R.drawable.ic_pdf, R.color.tool_pdf_bg, R.color.tool_pdf_fg)
        }
        binding.optionsPdfToDoc.isVisible = pdfToDoc
        binding.optionsDocToPdf.isVisible = !pdfToDoc

        if (savedInstanceState == null) {
            binding.switchOcr.isChecked = AppPrefs.ocrFallback
            binding.switchPageBreaks.isChecked = true
            binding.chipGroupPageSize.check(if (AppPrefs.pageSize == PageSize.LETTER) R.id.chipLetter else R.id.chipA4)
        }

        binding.cardFile.setOnClickListener { launchPicker() }
        binding.btnConvert.setOnClickListener { convert() }
        renderSelection()
    }

    private fun launchPicker() {
        val types = if (mode == ConvertMode.PDF_TO_DOC) arrayOf(Mime.PDF) else arrayOf(Mime.DOCX, Mime.DOC, Mime.TXT)
        pickFile.launch(types)
    }

    private fun onFilePicked(uri: Uri) {
        val context = applicationContext
        lifecycleScope.launch {
            val selected = withContext(Dispatchers.IO) {
                val name = FileUtils.displayName(context, uri)
                SelectedFile(uri, name, FileUtils.size(context, uri), FileUtils.isPlainText(context, uri, name))
            }
            val mime = contentResolver.getType(uri)
            val legacyDoc = mode == ConvertMode.DOC_TO_PDF &&
                (mime == Mime.DOC || selected.name.endsWith(".doc", ignoreCase = true))
            if (legacyDoc) {
                showError(getString(R.string.error_legacy_doc))
                return@launch
            }
            state.selected = selected
            renderSelection()
        }
    }

    private fun renderSelection() {
        val selected = state.selected
        if (selected == null) {
            binding.tvFileName.setText(R.string.convert_no_file)
            binding.tvFileInfo.setText(R.string.convert_tap_to_choose)
            binding.btnConvert.isEnabled = false
        } else {
            binding.tvFileName.text = selected.name
            binding.tvFileInfo.text = getString(R.string.convert_file_info, FileUtils.formatSize(selected.size))
            binding.btnConvert.isEnabled = true
        }
        val icon = if (mode == ConvertMode.PDF_TO_DOC) R.drawable.ic_pdf else R.drawable.ic_doc
        val bg = if (mode == ConvertMode.PDF_TO_DOC) R.color.tool_pdf_bg else R.color.tool_doc_bg
        val fg = if (mode == ConvertMode.PDF_TO_DOC) R.color.tool_pdf_fg else R.color.tool_doc_fg
        binding.ivFileIcon.setToolIcon(icon, bg, fg)
    }

    private fun convert() {
        val selected = state.selected ?: return
        val base = FileUtils.sanitize(FileUtils.baseName(selected.name))
        if (mode == ConvertMode.PDF_TO_DOC) convertPdfToDoc(selected, base) else convertDocToPdf(selected, base)
    }

    private fun convertPdfToDoc(selected: SelectedFile, base: String) {
        val useOcr = binding.switchOcr.isChecked
        val pageBreaks = binding.switchPageBreaks.isChecked
        val context = applicationContext
        work.run(getString(R.string.progress_converting), base) { progress ->
            val source = FileUtils.copyToWork(context, selected.uri, "pdf")
            try {
                val out = FileUtils.workFile(context, "docx")
                val ocr: (suspend (Bitmap) -> List<OcrLine>)? = if (useOcr) OcrEngine::linesFromBitmap else null
                val foundText = try {
                    out.outputStream().use {
                        PdfToWord.convert(source, it, pageBreaks, ocr) { current, total ->
                            progress.update(current, total, context.getString(R.string.progress_reading_pages))
                        }
                    }
                } catch (e: Throwable) {
                    out.delete()
                    throw e
                }
                if (!foundText) {
                    out.delete()
                    throw IOException(
                        context.getString(if (useOcr) R.string.error_no_text_found else R.string.error_no_text_try_ocr)
                    )
                }
                listOf(OutputFile(out, "$base.docx", Mime.DOCX))
            } finally {
                source.delete()
            }
        }
    }

    private fun convertDocToPdf(selected: SelectedFile, base: String) {
        val pageSize = if (binding.chipGroupPageSize.checkedChipId == R.id.chipLetter) PageSize.LETTER else PageSize.A4
        val isText = selected.isText
        val context = applicationContext
        work.run(getString(R.string.progress_converting), base) {
            val source = FileUtils.copyToWork(context, selected.uri, if (isText) "txt" else "docx")
            try {
                val blocks: List<DocBlock> = if (isText) {
                    source.readLines().map { DocBlock.Paragraph(it) }
                } else {
                    source.inputStream().use { DocxReader.read(context, it) }
                }
                if (!DocMarkup.hasContent(blocks)) throw IOException(context.getString(R.string.error_empty_document))
                val out = FileUtils.workFile(context, "pdf")
                PdfBuilder.blocksToPdf(blocks, pageSize, out)
                listOf(OutputFile(out, "$base.pdf", Mime.PDF))
            } finally {
                source.delete()
            }
        }
    }

    companion object {
        private const val EXTRA_MODE = "mode"

        fun intent(context: Context, mode: ConvertMode): Intent =
            Intent(context, ConvertActivity::class.java).putExtra(EXTRA_MODE, mode.name)
    }
}
