package com.docstudio.app.ui.tools

import android.app.Application
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.util.LruCache
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.ImageView
import androidx.activity.viewModels
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.isVisible
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.docstudio.app.R
import com.docstudio.app.data.Mime
import com.docstudio.app.databinding.ActivityPdfViewerBinding
import com.docstudio.app.databinding.DialogPasswordBinding
import com.docstudio.app.engine.PdfEditor
import com.docstudio.app.engine.PdfPages
import com.docstudio.app.engine.PdfPasswordException
import com.docstudio.app.storage.FileActions
import com.docstudio.app.storage.FileUtils
import com.docstudio.app.ui.common.applySystemBarInsets
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

class PdfViewerViewModel(application: Application) : AndroidViewModel(application) {
    var name = ""
        private set
    private var file: File? = null
    private var pages: PdfPages? = null
    val pageCount: Int get() = pages?.pageCount ?: 0

    private val bitmaps = object : LruCache<Int, Bitmap>((Runtime.getRuntime().maxMemory() / 5 / 1024).toInt()) {
        override fun sizeOf(key: Int, value: Bitmap) = value.byteCount / 1024
    }

    fun open(uri: Uri, password: String?) {
        val context = getApplication<Application>()
        name = FileUtils.displayName(context, uri)
        val source = file ?: FileUtils.copyToWork(context, uri, "pdf").also { file = it }
        if (password != null) {
            // Android's own renderer has no password support on most versions, so it reads an unlocked copy.
            val unlocked = FileUtils.workFile(context, "pdf")
            try {
                PdfEditor.removePassword(source, password, unlocked)
            } catch (e: Exception) {
                unlocked.delete()
                throw e
            }
            source.delete()
            file = unlocked
        }
        pages = PdfPages(file!!)
    }

    fun aspect(index: Int): Float = runCatching { pages!!.aspect(index) }.getOrDefault(1.414f)

    fun page(index: Int, width: Int): Bitmap = bitmaps.get(index)
        ?: pages!!.let { it.render(index, 20f, (width * maxOf(1f, it.aspect(index))).roundToInt()) }.also { bitmaps.put(index, it) }

    override fun onCleared() {
        pages?.let { runCatching { it.close() } }
        file?.delete()
    }
}

/** Shows a PDF, from My Files or opened from another app. */
class PdfViewerActivity : AppCompatActivity() {

    private lateinit var binding: ActivityPdfViewerBinding
    private val state: PdfViewerViewModel by viewModels()
    private var dialog: AlertDialog? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityPdfViewerBinding.inflate(layoutInflater)
        setContentView(binding.root)
        applySystemBarInsets(binding.root, binding.toolbar)
        val uri = intent.data ?: return finish()
        binding.toolbar.setNavigationOnClickListener { finish() }
        binding.toolbar.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                R.id.action_share_pdf -> FileActions.share(this, listOf(uri), listOf(Mime.PDF))
                R.id.action_open_other -> FileActions.open(this, uri, Mime.PDF)
            }
            true
        }
        val layout = LinearLayoutManager(this)
        binding.rvPages.layoutManager = layout
        binding.rvPages.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) = showPageNumber(layout)
        })
        if (state.pageCount > 0) show() else open(uri, null)
    }

    private fun open(uri: Uri, password: String?) {
        binding.loading.isVisible = true
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) { state.open(uri, password) }
                show()
            } catch (e: CancellationException) {
                throw e
            } catch (e: PdfPasswordException) {
                askPassword(uri, wrong = password != null)
            } catch (e: Exception) {
                dialog = MaterialAlertDialogBuilder(this@PdfViewerActivity)
                    .setTitle(R.string.error_title)
                    .setMessage(R.string.error_open_pdf)
                    .setPositiveButton(R.string.action_ok, null)
                    .setOnDismissListener { finish() }
                    .show()
            }
        }
    }

    private fun askPassword(uri: Uri, wrong: Boolean) {
        val input = DialogPasswordBinding.inflate(layoutInflater)
        if (wrong) input.tilPassword.error = getString(R.string.protect_wrong)
        dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.protect_empty)
            .setView(input.root)
            .setCancelable(false)
            .setPositiveButton(R.string.action_open) { _, _ -> open(uri, input.etPassword.text.toString()) }
            .setNegativeButton(R.string.action_cancel) { _, _ -> finish() }
            .show()
    }

    private fun show() {
        binding.loading.isVisible = false
        binding.toolbar.title = state.name
        binding.rvPages.adapter = PagesAdapter()
        showPageNumber(binding.rvPages.layoutManager as LinearLayoutManager)
    }

    private fun showPageNumber(layout: LinearLayoutManager) {
        val last = layout.findLastCompletelyVisibleItemPosition()
        val current = if (last == state.pageCount - 1 && last >= 0) last else layout.findFirstVisibleItemPosition().coerceAtLeast(0)
        binding.toolbar.subtitle = getString(R.string.page_of, current + 1, state.pageCount)
    }

    override fun onDestroy() {
        dialog?.setOnDismissListener(null)
        dialog?.dismiss()
        super.onDestroy()
    }

    private class PageHolder(val image: ImageView) : RecyclerView.ViewHolder(image) {
        var job: Job? = null
    }

    private inner class PagesAdapter : RecyclerView.Adapter<PageHolder>() {
        override fun getItemCount() = state.pageCount
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            PageHolder(LayoutInflater.from(parent.context).inflate(R.layout.item_viewer_page, parent, false) as ImageView)

        override fun onBindViewHolder(holder: PageHolder, position: Int) {
            val width = binding.rvPages.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
            holder.image.layoutParams = holder.image.layoutParams.apply { height = (width * state.aspect(position)).roundToInt() }
            holder.image.contentDescription = getString(R.string.page_of, position + 1, state.pageCount)
            holder.image.setImageDrawable(null)
            holder.job?.cancel()
            holder.job = lifecycleScope.launch {
                // Sharper than the screen, so zooming in stays readable.
                val bitmap = withContext(Dispatchers.IO) { runCatching { state.page(position, (width * 1.5f).roundToInt().coerceAtMost(1800)) }.getOrNull() }
                holder.image.setImageBitmap(bitmap)
            }
        }

        override fun onViewRecycled(holder: PageHolder) {
            holder.job?.cancel()
            holder.image.setImageDrawable(null)
        }
    }

    companion object {
        fun intent(context: Context, uri: Uri): Intent = Intent(context, PdfViewerActivity::class.java)
            .setData(uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
}
