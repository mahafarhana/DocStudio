package com.docstudio.app.ui.tools

import android.net.Uri
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import com.docstudio.app.R
import com.docstudio.app.data.AppPrefs
import com.docstudio.app.data.Mime
import com.docstudio.app.databinding.ActivityDocMakerBinding
import com.docstudio.app.engine.DocMarkup
import com.docstudio.app.engine.DocxReader
import com.docstudio.app.engine.DocxWriter
import com.docstudio.app.engine.PdfBuilder
import com.docstudio.app.storage.FileUtils
import com.docstudio.app.storage.OutputFile
import com.docstudio.app.ui.base.BaseToolActivity
import com.docstudio.app.ui.base.ErrorMessages
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

/** Point 2: Doc Maker — rich-lite editor exporting to .docx, .pdf or .txt, with draft autosave. */
class DocMakerActivity : BaseToolActivity() {

    private lateinit var binding: ActivityDocMakerBinding

    private val openDocument = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(::importDocument)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityDocMakerBinding.inflate(layoutInflater)
        setContentView(binding.root)
        bindToolbar(binding.root, binding.toolbar)

        binding.toolbar.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                R.id.action_open -> {
                    openDocument.launch(arrayOf(Mime.DOCX, Mime.TXT))
                    true
                }
                R.id.action_clear -> {
                    confirmClear()
                    true
                }
                else -> false
            }
        }

        if (savedInstanceState == null) {
            binding.etTitle.setText(AppPrefs.draftTitle)
            binding.etBody.setText(AppPrefs.draftBody)
        }

        binding.btnH1.setOnClickListener { toggleLinePrefix("# ") }
        binding.btnH2.setOnClickListener { toggleLinePrefix("## ") }
        binding.btnBullet.setOnClickListener { toggleLinePrefix("- ") }
        binding.btnBold.setOnClickListener { toggleBold() }
        binding.btnPageBreak.setOnClickListener { insertPageBreak() }

        binding.etBody.doAfterTextChanged {
            binding.tilBody.error = null
            updateStats()
        }
        updateStats()

        binding.fabCreate.setOnClickListener { createDocument() }
    }

    override fun onPause() {
        super.onPause()
        AppPrefs.draftTitle = binding.etTitle.text?.toString().orEmpty()
        AppPrefs.draftBody = binding.etBody.text?.toString().orEmpty()
    }

    private fun updateStats() {
        val text = binding.etBody.text?.toString().orEmpty()
        val words = text.split(Regex("\\s+")).count { it.isNotBlank() }
        binding.tvStats.text = getString(
            R.string.doc_stats,
            resources.getQuantityString(R.plurals.doc_stats_words, words, words),
            resources.getQuantityString(R.plurals.doc_stats_chars, text.length, text.length)
        )
    }

    private fun toggleLinePrefix(prefix: String) {
        val editable = binding.etBody.text ?: return
        val cursor = binding.etBody.selectionStart.coerceIn(0, editable.length)
        val lineStart = if (cursor == 0) 0 else editable.lastIndexOf('\n', cursor - 1) + 1
        val existing = KNOWN_PREFIXES.firstOrNull { editable.startsWith(it, lineStart) }
        if (existing != null) editable.delete(lineStart, lineStart + existing.length)
        if (existing != prefix) editable.insert(lineStart, prefix)
        binding.etBody.requestFocus()
    }

    private fun toggleBold() {
        val editable = binding.etBody.text ?: return
        val cursor = binding.etBody.selectionStart.coerceIn(0, editable.length)
        val lineStart = if (cursor == 0) 0 else editable.lastIndexOf('\n', cursor - 1) + 1
        val lineEnd = editable.indexOf('\n', lineStart).let { if (it < 0) editable.length else it }
        val line = editable.substring(lineStart, lineEnd)
        val replacement = if (line.length >= 4 && line.startsWith("**") && line.endsWith("**")) {
            line.substring(2, line.length - 2)
        } else {
            "**$line**"
        }
        editable.replace(lineStart, lineEnd, replacement)
        binding.etBody.setSelection((lineStart + replacement.length).coerceAtMost(editable.length))
    }

    private fun insertPageBreak() {
        val editable = binding.etBody.text ?: return
        val cursor = binding.etBody.selectionStart.coerceIn(0, editable.length)
        val needsLeadingNewline = cursor > 0 && editable[cursor - 1] != '\n'
        val insert = (if (needsLeadingNewline) "\n" else "") + "---\n"
        editable.insert(cursor, insert)
    }

    private fun confirmClear() {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.doc_clear_title)
            .setMessage(R.string.doc_clear_message)
            .setPositiveButton(R.string.action_clear) { _, _ ->
                binding.etTitle.setText("")
                binding.etBody.setText("")
                AppPrefs.draftTitle = ""
                AppPrefs.draftBody = ""
            }
            .setNegativeButton(R.string.action_cancel, null)
            .show()
    }

    private fun importDocument(uri: Uri) {
        val context = applicationContext
        val dialog = showBusy(getString(R.string.progress_opening))
        lifecycleScope.launch {
            try {
                val (title, body) = withContext(Dispatchers.IO) {
                    val name = FileUtils.displayName(context, uri)
                    val isText = FileUtils.isPlainText(context, uri, name)
                    val input = context.contentResolver.openInputStream(uri)
                        ?: throw IOException(context.getString(R.string.error_read_file))
                    input.use { stream ->
                        if (isText) {
                            FileUtils.baseName(name) to stream.bufferedReader().readText()
                        } else {
                            val blocks = DocxReader.read(context, stream)
                            val (docTitle, docBody) = DocMarkup.toEditor(blocks)
                            docTitle.ifBlank { FileUtils.baseName(name) } to docBody
                        }
                    }
                }
                binding.etTitle.setText(title)
                binding.etBody.setText(body)
                dialog.dismiss()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                dialog.dismiss()
                showError(ErrorMessages.of(context, e))
            }
        }
    }

    private fun createDocument() {
        val title = binding.etTitle.text?.toString()?.trim().orEmpty()
        val body = binding.etBody.text?.toString().orEmpty()
        val blocks = DocMarkup.parse(title, body)
        if (!DocMarkup.hasContent(blocks)) {
            binding.tilBody.error = getString(R.string.error_empty_document)
            return
        }
        val base = FileUtils.sanitize(title.ifBlank { FileUtils.timestampName("Document") })
        val format = binding.chipGroupFormat.checkedChipId
        val pageSize = AppPrefs.pageSize
        val context = applicationContext
        work.run(getString(R.string.progress_creating_document), base) {
            val output = when (format) {
                R.id.chipPdf -> {
                    val out = FileUtils.workFile(context, "pdf")
                    PdfBuilder.blocksToPdf(blocks, pageSize, out)
                    OutputFile(out, "$base.pdf", Mime.PDF)
                }
                R.id.chipTxt -> {
                    val out = FileUtils.workFile(context, "txt")
                    out.writeText(DocMarkup.toPlainText(blocks))
                    OutputFile(out, "$base.txt", Mime.TXT)
                }
                else -> {
                    val out = FileUtils.workFile(context, "docx")
                    out.outputStream().use { DocxWriter.write(blocks, it) }
                    OutputFile(out, "$base.docx", Mime.DOCX)
                }
            }
            listOf(output)
        }
    }

    private companion object {
        val KNOWN_PREFIXES = listOf("## ", "# ", "- ")
    }
}
