package com.docstudio.app.ui.base

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.docstudio.app.R
import com.docstudio.app.data.RecentFile
import com.docstudio.app.data.RecentFilesStore
import com.docstudio.app.engine.PdfPasswordException
import com.docstudio.app.engine.PdfRestrictedException
import com.docstudio.app.storage.FileSaver
import com.docstudio.app.storage.FileUtils
import com.docstudio.app.storage.OutputFile
import com.docstudio.app.storage.SavedItem
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface WorkState {
    object Idle : WorkState
    data class Working(val message: String, val current: Int, val total: Int) : WorkState
    data class Ready(val outputs: List<OutputFile>) : WorkState
    data class Saved(val items: List<SavedItem>, val share: Boolean) : WorkState
    data class Failed(val message: String) : WorkState
}

fun interface Progress {
    fun update(current: Int, total: Int, message: String?)
}

/**
 * Runs every heavy job (PDF/DOCX generation, conversion, rendering, saving) off the main thread
 * in viewModelScope so work survives rotation. The UI only observes [state].
 */
class WorkViewModel(application: Application) : AndroidViewModel(application) {

    private val _state = MutableStateFlow<WorkState>(WorkState.Idle)
    val state: StateFlow<WorkState> = _state.asStateFlow()

    var pending: List<OutputFile> = emptyList()
        private set
    var suggestedName: String = ""
        private set
    var shareAfter: Boolean = false

    private var job: Job? = null
    private val context: Context get() = getApplication()

    val isBusy: Boolean get() = job?.isActive == true

    fun run(message: String, suggestedName: String, block: suspend (Progress) -> List<OutputFile>) {
        if (isBusy) return
        job = viewModelScope.launch {
            _state.value = WorkState.Working(message, 0, 0)
            try {
                val outputs = withContext(Dispatchers.IO) {
                    block(Progress { current, total, text ->
                        _state.value = WorkState.Working(text ?: message, current, total)
                    })
                }
                if (outputs.isEmpty()) {
                    _state.value = WorkState.Failed(context.getString(R.string.error_nothing_produced))
                } else {
                    this@WorkViewModel.suggestedName = suggestedName
                    discardPending()
                    pending = outputs
                    _state.value = WorkState.Ready(outputs)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.value = WorkState.Failed(ErrorMessages.of(context, e))
            }
        }
    }

    fun applyName(baseName: String) {
        val clean = FileUtils.sanitize(baseName)
        pending = if (pending.size == 1) {
            val only = pending.first()
            listOf(only.copy(displayName = "$clean.${FileUtils.extension(only.displayName)}"))
        } else {
            pending.mapIndexed { index, output ->
                output.copy(displayName = "${clean}_${index + 1}.${FileUtils.extension(output.displayName)}")
            }
        }
    }

    fun saveToDevice() = save { ctx -> pending.map { FileSaver.saveToDevice(ctx, it) } }

    fun saveToDocument(uri: Uri) = save { ctx -> listOf(FileSaver.saveToUri(ctx, pending.first(), uri)) }

    fun saveToTree(treeUri: Uri) = save { ctx -> pending.map { FileSaver.saveToTree(ctx, it, treeUri) } }

    private fun save(block: (Context) -> List<SavedItem>) {
        if (isBusy || pending.isEmpty()) return
        job = viewModelScope.launch {
            _state.value = WorkState.Working(context.getString(R.string.progress_saving), 0, 0)
            try {
                val items = withContext(Dispatchers.IO) { block(context) }
                discardPending()
                val now = System.currentTimeMillis()
                RecentFilesStore.add(items.map {
                    RecentFile(it.uri.toString(), it.name, it.mime, it.size, now, it.location)
                })
                _state.value = WorkState.Saved(items, shareAfter)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.value = WorkState.Failed(ErrorMessages.of(context, e))
            }
        }
    }

    fun consume() {
        _state.value = WorkState.Idle
    }

    /** Deletes the working copies once they've been saved (or abandoned). */
    private fun discardPending() {
        pending.forEach { it.file.delete() }
        pending = emptyList()
    }

    override fun onCleared() {
        if (!isBusy) discardPending()
    }
}

object ErrorMessages {
    fun of(context: Context, error: Throwable): String = when (error) {
        is OutOfMemoryError -> context.getString(R.string.error_out_of_memory)
        is PdfPasswordException, is InvalidPasswordException -> context.getString(R.string.error_pdf_locked)
        is PdfRestrictedException -> context.getString(R.string.error_pdf_restricted)
        is SecurityException -> error.localizedMessage ?: context.getString(R.string.error_permission)
        else -> error.localizedMessage?.takeIf { it.isNotBlank() } ?: context.getString(R.string.error_generic)
    }
}
