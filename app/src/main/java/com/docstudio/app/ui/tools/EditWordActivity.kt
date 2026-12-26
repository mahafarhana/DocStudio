package com.docstudio.app.ui.tools

import android.annotation.SuppressLint
import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.activity.addCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.view.isVisible
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.docstudio.app.R
import com.docstudio.app.data.Mime
import com.docstudio.app.databinding.ActivityEditWordBinding
import com.docstudio.app.databinding.ItemTextFieldBinding
import com.docstudio.app.engine.DocxEditor
import com.docstudio.app.storage.FileUtils
import com.docstudio.app.storage.OutputFile
import com.docstudio.app.ui.base.BaseToolActivity
import com.docstudio.app.ui.base.ErrorMessages
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class EditWordViewModel(application: Application) : AndroidViewModel(application) {
    var name = ""
        private set
    var editor: DocxEditor? = null
        private set
    var texts = mutableListOf<String>()
        private set
    /** What was last saved, to know whether leaving would lose something. */
    private var saved: List<String> = emptyList()
    private var file: File? = null

    val hasChanges: Boolean get() = texts != saved

    fun load(uri: Uri) {
        val context = getApplication<Application>()
        val copy = FileUtils.copyToWork(context, uri, "docx")
        val opened = try {
            DocxEditor.open(context, copy)
        } catch (e: Exception) {
            copy.delete()
            throw e
        }
        file?.delete()
        file = copy
        editor = opened
        name = FileUtils.displayName(context, uri)
        texts = opened.texts.toMutableList()
        saved = opened.texts
    }

    fun markSaved(texts: List<String>) {
        saved = texts
    }

    override fun onCleared() {
        file?.delete()
    }
}

/** Changes the words of a Word file and keeps its pictures, fonts and layout. */
class EditWordActivity : BaseToolActivity() {

    private lateinit var binding: ActivityEditWordBinding
    private val state: EditWordViewModel by viewModels()
    private val adapter = TextAdapter()

    private val pickFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(::load) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityEditWordBinding.inflate(layoutInflater)
        setContentView(binding.root)
        bindToolbar(binding.root, binding.toolbar)
        binding.rvTexts.layoutManager = LinearLayoutManager(this)
        binding.rvTexts.adapter = adapter
        binding.btnChoose.setOnClickListener { pickFile.launch(arrayOf(Mime.DOCX)) }
        binding.btnSave.setOnClickListener { save() }
        onBackPressedDispatcher.addCallback(this) { if (state.hasChanges) confirmLeave() else finish() }

        show()
        if (state.editor == null) intent.data?.let(::load)
    }

    private fun load(uri: Uri) {
        val busy = showBusy(getString(R.string.progress_opening))
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) { state.load(uri) }
                show()
                if (state.texts.isEmpty()) showError(getString(R.string.edit_word_no_text))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showError(ErrorMessages.of(this@EditWordActivity, e))
            } finally {
                busy.dismiss()
            }
        }
    }

    @SuppressLint("NotifyDataSetChanged")
    private fun show() {
        val ready = state.texts.isNotEmpty()
        binding.emptyState.isVisible = !ready
        binding.rvTexts.isVisible = ready
        binding.btnSave.isEnabled = ready
        binding.toolbar.subtitle = state.name.ifEmpty { null }
        adapter.notifyDataSetChanged()
    }

    private fun save() {
        val editor = state.editor ?: return
        val texts = state.texts.toList()
        val base = FileUtils.sanitize(FileUtils.baseName(state.name))
        val context = applicationContext
        work.run(getString(R.string.progress_saving), base) {
            val out = FileUtils.workFile(context, "docx")
            try {
                out.outputStream().use { editor.save(texts, it) }
            } catch (e: Throwable) {
                out.delete()
                throw e
            }
            listOf(OutputFile(out, "$base.docx", Mime.DOCX))
        }
    }

    override fun onFilesSaved() = state.markSaved(state.texts.toList())

    private fun confirmLeave() {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.edit_word_leave_title)
            .setMessage(R.string.edit_word_leave_message)
            .setPositiveButton(R.string.action_leave) { _, _ -> finish() }
            .setNegativeButton(R.string.action_cancel, null)
            .show()
    }

    private inner class TextAdapter : RecyclerView.Adapter<TextHolder>() {
        override fun getItemCount() = state.texts.size
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            TextHolder(ItemTextFieldBinding.inflate(LayoutInflater.from(parent.context), parent, false))

        override fun onBindViewHolder(holder: TextHolder, position: Int) = holder.bind(position)
    }

    private inner class TextHolder(private val item: ItemTextFieldBinding) : RecyclerView.ViewHolder(item.root), TextWatcher {
        init {
            item.etText.addTextChangedListener(this)
        }

        private var index = RecyclerView.NO_POSITION

        fun bind(position: Int) {
            index = RecyclerView.NO_POSITION // setText must not count as typing
            item.etText.setText(state.texts[position])
            index = position
        }

        override fun afterTextChanged(text: Editable) {
            if (index in state.texts.indices) state.texts[index] = text.toString()
        }

        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
    }

    companion object {
        fun intent(context: Context, uri: Uri? = null): Intent = Intent(context, EditWordActivity::class.java)
            .setData(uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
}
