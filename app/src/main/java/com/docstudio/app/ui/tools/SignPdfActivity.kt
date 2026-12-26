package com.docstudio.app.ui.tools

import android.app.Application
import android.graphics.Bitmap
import android.graphics.RectF
import android.net.Uri
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AlertDialog
import androidx.core.view.isVisible
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.lifecycleScope
import com.docstudio.app.R
import com.docstudio.app.data.Mime
import com.docstudio.app.databinding.ActivitySignPdfBinding
import com.docstudio.app.databinding.DialogSignatureBinding
import com.docstudio.app.engine.PdfEditor
import com.docstudio.app.engine.PdfPages
import com.docstudio.app.storage.FileUtils
import com.docstudio.app.storage.OutputFile
import com.docstudio.app.ui.base.BaseToolActivity
import com.docstudio.app.ui.base.ErrorMessages
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.min

class SignPdfViewModel(application: Application) : AndroidViewModel(application) {
    var file: File? = null
        private set
    var name = ""
        private set
    var pageIndex = 0
    var signature: Bitmap? = null
    val area = RectF()
    var preview: Bitmap? = null
        private set
    private var pages: PdfPages? = null
    val pageCount: Int get() = pages?.pageCount ?: 0

    fun load(uri: Uri) {
        val context = getApplication<Application>()
        val copy = FileUtils.copyToWork(context, uri, "pdf")
        val opened = try {
            PdfPages(copy)
        } catch (e: Exception) {
            copy.delete()
            throw e
        }
        release()
        file = copy
        pages = opened
        name = FileUtils.displayName(context, uri)
        pageIndex = 0
    }

    fun renderPage() {
        preview = pages?.render(pageIndex, 3f, 1600)
    }

    /** Starts the signature at the lower right, a third of the page wide. */
    fun useSignature(bitmap: Bitmap) {
        signature = bitmap
        val page = preview ?: return
        val ratio = bitmap.height.toFloat() / bitmap.width * page.width / page.height
        val width = min(0.33f, 0.3f / ratio)
        area.set(0.92f - width, 0.88f - width * ratio, 0.92f, 0.88f)
    }

    private fun release() {
        pages?.let { runCatching { it.close() } }
        file?.delete()
    }

    override fun onCleared() = release()
}

/** Puts a hand-drawn signature on a PDF. It is a picture, not a certificate. */
class SignPdfActivity : BaseToolActivity() {

    private lateinit var binding: ActivitySignPdfBinding
    private val state: SignPdfViewModel by viewModels()
    private var rendering: Job? = null
    private var padDialog: AlertDialog? = null

    private val pickFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(::load) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySignPdfBinding.inflate(layoutInflater)
        setContentView(binding.root)
        bindToolbar(binding.root, binding.toolbar)
        binding.btnChoose.setOnClickListener { pickFile.launch(arrayOf(Mime.PDF)) }
        binding.btnDraw.setOnClickListener { drawSignature() }
        binding.btnPrevious.setOnClickListener { goTo(state.pageIndex - 1) }
        binding.btnNext.setOnClickListener { goTo(state.pageIndex + 1) }
        binding.btnSave.setOnClickListener { save() }
        binding.placement.onAreaChanged = { state.area.set(it) }
        show()
    }

    private fun load(uri: Uri) {
        val busy = showBusy(getString(R.string.progress_opening))
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    state.load(uri)
                    state.renderPage()
                }
                show()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showError(ErrorMessages.of(this@SignPdfActivity, e))
            } finally {
                busy.dismiss()
            }
        }
    }

    private fun goTo(index: Int) {
        if (index !in 0 until state.pageCount || rendering?.isActive == true) return
        state.pageIndex = index
        rendering = lifecycleScope.launch {
            withContext(Dispatchers.IO) { runCatching { state.renderPage() } }
            show()
        }
    }

    private fun show() {
        val ready = state.preview != null
        binding.emptyState.isVisible = !ready
        binding.placement.isVisible = ready
        binding.panel.isVisible = ready
        binding.placement.show(state.preview, state.signature, state.area)
        binding.tvPage.text = getString(R.string.page_of, state.pageIndex + 1, state.pageCount)
        binding.btnPrevious.isEnabled = state.pageIndex > 0
        binding.btnNext.isEnabled = state.pageIndex < state.pageCount - 1
        binding.switchAllPages.isVisible = state.pageCount > 1
        binding.toolbar.subtitle = state.name.ifEmpty { null }
    }

    private fun drawSignature() {
        val pad = DialogSignatureBinding.inflate(layoutInflater)
        padDialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.sign_draw_title)
            .setView(pad.root)
            .setPositiveButton(R.string.sign_use) { _, _ ->
                pad.signaturePad.toBitmap()?.let { state.useSignature(it) }
                show()
            }
            .setNeutralButton(R.string.sign_clear, null)
            .setNegativeButton(R.string.action_cancel, null)
            .show()
            .apply { getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener { pad.signaturePad.clear() } }
    }

    private fun save() {
        val file = state.file ?: return
        val signature = state.signature ?: return showError(getString(R.string.sign_first))
        val area = RectF(state.area)
        val pages = if (binding.switchAllPages.isChecked) (0 until state.pageCount).toList() else listOf(state.pageIndex)
        val base = FileUtils.sanitize(FileUtils.baseName(state.name)) + "_signed"
        val context = applicationContext
        work.run(getString(R.string.progress_creating_pdf), base) {
            val out = FileUtils.workFile(context, "pdf")
            try {
                PdfEditor.placePicture(file, signature, pages, area, out)
            } catch (e: Throwable) {
                out.delete()
                throw e
            }
            listOf(OutputFile(out, "$base.pdf", Mime.PDF))
        }
    }

    override fun onDestroy() {
        padDialog?.dismiss()
        super.onDestroy()
    }
}
