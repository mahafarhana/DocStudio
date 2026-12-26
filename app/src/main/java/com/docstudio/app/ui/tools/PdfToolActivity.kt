package com.docstudio.app.ui.tools

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.ViewModel
import androidx.lifecycle.lifecycleScope
import com.docstudio.app.R
import com.docstudio.app.data.Mime
import com.docstudio.app.databinding.ActivityPdfToolBinding
import com.docstudio.app.engine.CompressLevel
import com.docstudio.app.engine.PdfEditor
import com.docstudio.app.engine.PdfPasswordException
import com.docstudio.app.storage.FileUtils
import com.docstudio.app.storage.OutputFile
import com.docstudio.app.ui.base.BaseToolActivity
import com.docstudio.app.ui.base.ErrorMessages
import com.docstudio.app.ui.base.Progress
import com.docstudio.app.ui.common.Tool
import com.docstudio.app.ui.common.setToolIcon
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

enum class PdfToolMode { COMPRESS, PROTECT, WATERMARK }

class PdfToolViewModel : ViewModel() {
    var uri: Uri? = null
    var name = ""
    var size = 0L
    var locked = false
}

/** Compresses, protects or stamps one PDF. */
class PdfToolActivity : BaseToolActivity() {

    private lateinit var binding: ActivityPdfToolBinding
    private lateinit var mode: PdfToolMode
    private val state: PdfToolViewModel by viewModels()

    private val pickFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(::onPicked) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityPdfToolBinding.inflate(layoutInflater)
        setContentView(binding.root)
        bindToolbar(binding.root, binding.toolbar)
        mode = runCatching { PdfToolMode.valueOf(intent.getStringExtra(EXTRA_MODE).orEmpty()) }.getOrDefault(PdfToolMode.COMPRESS)

        val tool = when (mode) {
            PdfToolMode.COMPRESS -> Tool.COMPRESS_PDF
            PdfToolMode.PROTECT -> Tool.PROTECT_PDF
            PdfToolMode.WATERMARK -> Tool.WATERMARK_PDF
        }
        binding.toolbar.setTitle(tool.title)
        binding.ivTool.setToolIcon(tool.icon, tool.background, tool.foreground)
        binding.btnRun.setIconResource(tool.icon)
        binding.ivFileIcon.setToolIcon(R.drawable.ic_pdf, R.color.tool_pdf_bg, R.color.tool_pdf_fg)
        binding.optionsCompress.isVisible = mode == PdfToolMode.COMPRESS
        binding.optionsProtect.isVisible = mode == PdfToolMode.PROTECT
        binding.optionsWatermark.isVisible = mode == PdfToolMode.WATERMARK
        binding.tvHeroDesc.setText(
            when (mode) {
                PdfToolMode.COMPRESS -> R.string.compress_desc
                PdfToolMode.PROTECT -> R.string.protect_desc
                PdfToolMode.WATERMARK -> R.string.watermark_desc
            }
        )
        binding.tvNote.setText(
            when (mode) {
                PdfToolMode.COMPRESS -> R.string.compress_note
                PdfToolMode.PROTECT -> R.string.protect_note
                PdfToolMode.WATERMARK -> R.string.watermark_note
            }
        )
        binding.cardFile.setOnClickListener { pickFile.launch(arrayOf(Mime.PDF)) }
        binding.btnRun.setOnClickListener { run() }
        binding.etPassword.doAfterTextChanged { binding.tilPassword.error = null }
        binding.etConfirm.doAfterTextChanged { binding.tilConfirm.error = null }
        binding.etWatermark.doAfterTextChanged { binding.tilWatermark.error = null }
        binding.switchNumbers.setOnCheckedChangeListener { _, _ -> binding.tilWatermark.error = null }
        show()
    }

    private fun onPicked(uri: Uri) {
        val context = applicationContext
        val busy = showBusy(getString(R.string.progress_opening))
        lifecycleScope.launch {
            try {
                val locked = withContext(Dispatchers.IO) {
                    val copy = FileUtils.copyToWork(context, uri, "pdf")
                    try {
                        PdfEditor.isLocked(copy)
                    } finally {
                        copy.delete()
                    }
                }
                if (locked && mode != PdfToolMode.PROTECT) throw PdfPasswordException()
                state.name = withContext(Dispatchers.IO) { FileUtils.displayName(context, uri) }
                state.size = withContext(Dispatchers.IO) { FileUtils.size(context, uri) }
                state.locked = locked
                state.uri = uri
                show()
            } catch (e: CancellationException) {
                throw e
            } catch (e: PdfPasswordException) {
                showError(ErrorMessages.of(context, e))
            } catch (e: Exception) {
                showError(getString(R.string.error_open_pdf))
            } finally {
                busy.dismiss()
            }
        }
    }

    private fun show() {
        val chosen = state.uri != null
        binding.btnRun.isEnabled = chosen
        binding.tvFileName.text = if (chosen) state.name else getString(R.string.convert_no_file)
        val size = FileUtils.formatSize(state.size)
        binding.tvFileInfo.text = when {
            !chosen -> getString(R.string.convert_tap_to_choose)
            state.locked -> getString(R.string.protect_is_locked, size)
            else -> size
        }
        binding.tilConfirm.isVisible = !state.locked
        binding.btnRun.setText(
            when (mode) {
                PdfToolMode.COMPRESS -> R.string.tool_compress_pdf
                PdfToolMode.WATERMARK -> R.string.create_pdf
                PdfToolMode.PROTECT -> if (state.locked) R.string.protect_remove else R.string.protect_add
            }
        )
    }

    private fun run() {
        when (mode) {
            PdfToolMode.COMPRESS -> {
                val level = when (binding.chipGroupLevel.checkedChipId) {
                    R.id.chipLight -> CompressLevel.LIGHT
                    R.id.chipSmallest -> CompressLevel.SMALLEST
                    else -> CompressLevel.BALANCED
                }
                val noGain = getString(R.string.compress_no_gain)
                start("_compressed") { source, out, progress ->
                    if (!PdfEditor.compress(source, level, out) { i, n -> progress.update(i, n, null) }) throw IOException(noGain)
                }
            }
            PdfToolMode.PROTECT -> {
                val password = binding.etPassword.text.toString()
                val wrong = getString(R.string.protect_wrong)
                when {
                    password.isEmpty() -> binding.tilPassword.error = getString(R.string.protect_empty)
                    state.locked -> start("_unlocked") { source, out, _ ->
                        try {
                            PdfEditor.removePassword(source, password, out)
                        } catch (e: PdfPasswordException) {
                            throw IOException(wrong)
                        }
                    }
                    password != binding.etConfirm.text.toString() -> binding.tilConfirm.error = getString(R.string.protect_mismatch)
                    else -> start("_protected") { source, out, _ -> PdfEditor.protect(source, password, out) }
                }
            }
            PdfToolMode.WATERMARK -> {
                val text = binding.etWatermark.text.toString()
                val numbers = binding.switchNumbers.isChecked
                if (text.isBlank() && !numbers) {
                    binding.tilWatermark.error = getString(R.string.watermark_nothing)
                    return
                }
                start(if (text.isBlank()) "_numbered" else "_watermark") { source, out, progress ->
                    PdfEditor.stamp(source, text, numbers, out) { i, n -> progress.update(i, n, null) }
                }
            }
        }
    }

    private fun start(suffix: String, block: (File, File, Progress) -> Unit) {
        val uri = state.uri ?: return
        val base = FileUtils.sanitize(FileUtils.baseName(state.name)) + suffix
        val context = applicationContext
        work.run(getString(R.string.progress_creating_pdf), base) { progress ->
            val source = FileUtils.copyToWork(context, uri, "pdf")
            val out = FileUtils.workFile(context, "pdf")
            try {
                block(source, out, progress)
                listOf(OutputFile(out, "$base.pdf", Mime.PDF))
            } catch (e: Throwable) {
                out.delete()
                throw e
            } finally {
                source.delete()
            }
        }
    }

    companion object {
        private const val EXTRA_MODE = "mode"

        fun intent(context: Context, mode: PdfToolMode): Intent =
            Intent(context, PdfToolActivity::class.java).putExtra(EXTRA_MODE, mode.name)
    }
}
