package com.docstudio.app.ui.base

import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.docstudio.app.R
import com.docstudio.app.databinding.DialogProgressBinding
import com.docstudio.app.storage.FileActions
import com.docstudio.app.storage.FileUtils
import com.docstudio.app.storage.SavedItem
import com.docstudio.app.ui.common.applySystemBarInsets
import com.docstudio.app.ui.common.openDocument
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.launch

/** Shared behaviour for every tool screen: progress, save sheet, SAF pickers, result dialog. */
abstract class BaseToolActivity : AppCompatActivity() {

    protected val work: WorkViewModel by viewModels()

    private var progressDialog: AlertDialog? = null
    private var progressBinding: DialogProgressBinding? = null
    private val busyDialogs = mutableListOf<AlertDialog>()

    private val createDocument = registerForActivityResult(CreateDocumentContract()) { uri ->
        if (uri != null) work.saveToDocument(uri) else Toast.makeText(this, R.string.save_cancelled, Toast.LENGTH_SHORT).show()
    }

    private val openTree = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) work.saveToTree(uri) else Toast.makeText(this, R.string.save_cancelled, Toast.LENGTH_SHORT).show()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        supportFragmentManager.setFragmentResultListener(SaveOptionsSheet.REQUEST_KEY, this) { _, result ->
            onSaveOptionsChosen(result)
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                work.state.collect { render(it) }
            }
        }
    }

    /** Wires the toolbar's back arrow and fits the screen ([root]) inside the system bars. */
    protected fun bindToolbar(root: View, toolbar: MaterialToolbar) {
        applySystemBarInsets(root, toolbar)
        toolbar.setNavigationOnClickListener { onBackPressedDispatcher.onBackPressed() }
    }

    private fun render(state: WorkState) {
        when (state) {
            WorkState.Idle -> hideProgress()
            is WorkState.Working -> showProgress(state)
            is WorkState.Ready -> {
                hideProgress()
                work.consume()
                presentSaveOptions()
            }
            is WorkState.Saved -> {
                hideProgress()
                work.consume()
                onSaved(state.items, state.share)
            }
            is WorkState.Failed -> {
                hideProgress()
                work.consume()
                showError(state.message)
            }
        }
    }

    private fun presentSaveOptions() {
        val outputs = work.pending
        if (outputs.isEmpty() || supportFragmentManager.findFragmentByTag(SaveOptionsSheet.TAG) != null) return
        val first = outputs.first()
        val name = work.suggestedName.ifBlank { FileUtils.baseName(first.displayName) }
        SaveOptionsSheet.newInstance(name, outputs.size, first.mime, FileUtils.extension(first.displayName))
            .show(supportFragmentManager, SaveOptionsSheet.TAG)
    }

    private fun onSaveOptionsChosen(result: Bundle) {
        work.applyName(result.getString(SaveOptionsSheet.KEY_NAME).orEmpty())
        work.shareAfter = result.getBoolean(SaveOptionsSheet.KEY_SHARE)
        when {
            result.getString(SaveOptionsSheet.KEY_DEST) == SaveOptionsSheet.DEST_DEVICE -> work.saveToDevice()
            work.pending.size == 1 -> {
                val output = work.pending.first()
                createDocument.launch(CreateDocumentContract.Input(output.displayName, output.mime))
            }
            else -> openTree.launch(null)
        }
    }

    private fun onSaved(items: List<SavedItem>, share: Boolean) {
        if (items.isEmpty()) return
        onFilesSaved()
        if (share) {
            Toast.makeText(this, getString(R.string.saved_to, items.first().location), Toast.LENGTH_SHORT).show()
            FileActions.share(this, items.map { it.uri }, items.map { it.mime })
            return
        }
        val title = if (items.size == 1) getString(R.string.saved_title_single)
        else resources.getQuantityString(R.plurals.saved_title_multi, items.size, items.size)
        val names = items.take(5).joinToString("\n") { "• ${it.name}" } +
            if (items.size > 5) "\n" + resources.getQuantityString(R.plurals.and_more, items.size - 5, items.size - 5) else ""
        val message = names + "\n\n" + getString(R.string.saved_location, items.first().location)
        MaterialAlertDialogBuilder(this)
            .setIcon(R.drawable.ic_check)
            .setTitle(title)
            .setMessage(message)
            .setPositiveButton(R.string.action_open) { _, _ -> openDocument(items.first().uri, items.first().mime) }
            .setNeutralButton(R.string.action_share) { _, _ -> FileActions.share(this, items.map { it.uri }, items.map { it.mime }) }
            .setNegativeButton(R.string.action_done, null)
            .show()
    }

    /** Called once the results are safely stored. */
    protected open fun onFilesSaved() = Unit

    protected fun showError(message: String) {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.error_title)
            .setMessage(message)
            .setPositiveButton(R.string.action_ok, null)
            .show()
    }

    protected fun showBusy(message: String): AlertDialog {
        val binding = DialogProgressBinding.inflate(layoutInflater)
        binding.tvMessage.text = message
        binding.tvCount.visibility = View.GONE
        val dialog = MaterialAlertDialogBuilder(this).setView(binding.root).setCancelable(false).show()
        busyDialogs += dialog
        dialog.setOnDismissListener { busyDialogs -= dialog }
        return dialog
    }

    private fun showProgress(state: WorkState.Working) {
        val binding = progressBinding ?: DialogProgressBinding.inflate(layoutInflater).also { created ->
            progressBinding = created
            progressDialog = MaterialAlertDialogBuilder(this).setView(created.root).setCancelable(false).show()
        }
        binding.tvMessage.text = state.message
        if (state.total > 0) {
            binding.progress.isIndeterminate = false
            binding.progress.max = state.total
            binding.progress.setProgressCompat(state.current, true)
            binding.tvCount.visibility = View.VISIBLE
            binding.tvCount.text = getString(R.string.progress_count, state.current, state.total)
        } else {
            binding.progress.isIndeterminate = true
            binding.tvCount.visibility = View.GONE
        }
    }

    private fun hideProgress() {
        progressDialog?.dismiss()
        progressDialog = null
        progressBinding = null
    }

    override fun onDestroy() {
        hideProgress()
        busyDialogs.toList().forEach { it.dismiss() }
        super.onDestroy()
    }
}
