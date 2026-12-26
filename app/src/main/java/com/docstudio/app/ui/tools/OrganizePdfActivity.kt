package com.docstudio.app.ui.tools

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Matrix
import android.net.Uri
import android.os.Bundle
import android.util.LruCache
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.view.isVisible
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.docstudio.app.R
import com.docstudio.app.data.Mime
import com.docstudio.app.databinding.ActivityOrganizePdfBinding
import com.docstudio.app.databinding.ItemPdfPageBinding
import com.docstudio.app.engine.PageRef
import com.docstudio.app.engine.PdfEditor
import com.docstudio.app.engine.PdfPages
import com.docstudio.app.storage.FileUtils
import com.docstudio.app.storage.OutputFile
import com.docstudio.app.ui.base.BaseToolActivity
import com.docstudio.app.ui.base.ErrorMessages
import com.docstudio.app.ui.common.enablePageDrag
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class OrganizePdfViewModel(application: Application) : AndroidViewModel(application) {
    private val _pages = MutableStateFlow<List<PageRef>>(emptyList())
    val pages: StateFlow<List<PageRef>> = _pages.asStateFlow()

    val files = mutableListOf<File>()
    private val renderers = mutableListOf<PdfPages>()
    private val thumbnails = LruCache<Pair<Int, Int>, Bitmap>(60)
    private var nextId = 0L
    var name = ""
        private set

    @Synchronized
    fun add(uri: Uri) {
        val context = getApplication<Application>()
        val copy = FileUtils.copyToWork(context, uri, "pdf")
        val renderer = try {
            PdfPages(copy)
        } catch (e: Exception) {
            copy.delete()
            throw e
        }
        if (files.isEmpty()) name = FileUtils.baseName(FileUtils.displayName(context, uri))
        files += copy
        renderers += renderer
        val source = files.lastIndex
        _pages.value += (0 until renderer.pageCount).map { PageRef(nextId++, source, it) }
    }

    fun set(pages: List<PageRef>) {
        _pages.value = pages
    }

    fun remove(page: PageRef) {
        _pages.value = _pages.value.filterNot { it.id == page.id }
    }

    fun rotate(page: PageRef) {
        _pages.value = _pages.value.map { if (it.id == page.id) it.copy(rotation = (it.rotation + 90) % 360) else it }
    }

    fun thumbnail(page: PageRef): Bitmap {
        val key = page.source to page.index
        val upright = thumbnails.get(key) ?: renderers[page.source].render(page.index, 1f, THUMB_SIZE).also { thumbnails.put(key, it) }
        if (page.rotation == 0) return upright
        val matrix = Matrix().apply { postRotate(page.rotation.toFloat()) }
        return Bitmap.createBitmap(upright, 0, 0, upright.width, upright.height, matrix, true)
    }

    override fun onCleared() {
        renderers.forEach { runCatching { it.close() } }
        files.forEach { it.delete() }
    }

    private companion object {
        const val THUMB_SIZE = 420
    }
}

/** Joins PDFs, and moves, turns, deletes or separates their pages. */
class OrganizePdfActivity : BaseToolActivity() {

    private lateinit var binding: ActivityOrganizePdfBinding
    private val state: OrganizePdfViewModel by viewModels()
    private val adapter = PagesAdapter()

    private val pickFiles = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) add(uris)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityOrganizePdfBinding.inflate(layoutInflater)
        setContentView(binding.root)
        bindToolbar(binding.root, binding.toolbar)
        binding.rvPages.layoutManager = GridLayoutManager(this, 3)
        binding.rvPages.adapter = adapter
        binding.rvPages.enablePageDrag(onMove = adapter::move) {
            state.set(adapter.items)
            binding.rvPages.post { adapter.refreshNumbers() }
        }
        val choose = { pickFiles.launch(arrayOf(Mime.PDF)) }
        binding.btnChoose.setOnClickListener { choose() }
        binding.btnAdd.setOnClickListener { choose() }
        binding.btnSave.setOnClickListener { save() }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                state.pages.collect { pages ->
                    adapter.submit(pages)
                    binding.emptyState.isVisible = pages.isEmpty()
                    binding.rvPages.isVisible = pages.isNotEmpty()
                    binding.panel.isVisible = pages.isNotEmpty()
                    binding.toolbar.subtitle = if (pages.isEmpty()) null
                    else resources.getQuantityString(R.plurals.pages_count, pages.size, pages.size)
                }
            }
        }
    }

    private fun add(uris: List<Uri>) {
        val busy = showBusy(getString(R.string.progress_opening))
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) { uris.forEach(state::add) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showError(ErrorMessages.of(this@OrganizePdfActivity, e))
            } finally {
                busy.dismiss()
            }
        }
    }

    private fun save() {
        val pages = state.pages.value
        if (pages.isEmpty()) return
        val split = binding.switchSplit.isChecked && pages.size > 1
        val files = state.files.toList()
        val context = applicationContext
        val base = FileUtils.sanitize(state.name) + if (split) "_page" else "_organized"
        work.run(getString(R.string.progress_creating_pdf), base) { progress ->
            val outputs = mutableListOf<OutputFile>()
            try {
                if (split) {
                    pages.forEachIndexed { i, page ->
                        val out = FileUtils.workFile(context, "pdf")
                        outputs += OutputFile(out, "${base}_${i + 1}.pdf", Mime.PDF)
                        PdfEditor.assemble(files, listOf(page), out)
                        progress.update(i + 1, pages.size, null)
                    }
                } else {
                    val out = FileUtils.workFile(context, "pdf")
                    outputs += OutputFile(out, "$base.pdf", Mime.PDF)
                    PdfEditor.assemble(files, pages, out) { current, total -> progress.update(current, total, null) }
                }
            } catch (e: Throwable) {
                outputs.forEach { it.file.delete() }
                throw e
            }
            outputs
        }
    }

    private inner class PageHolder(val item: ItemPdfPageBinding) : RecyclerView.ViewHolder(item.root) {
        var job: Job? = null
    }

    private inner class PagesAdapter : RecyclerView.Adapter<PageHolder>() {
        var items: List<PageRef> = emptyList()
            private set

        fun submit(pages: List<PageRef>) {
            if (pages == items) return
            val old = items
            val changes = DiffUtil.calculateDiff(object : DiffUtil.Callback() {
                override fun getOldListSize() = old.size
                override fun getNewListSize() = pages.size
                override fun areItemsTheSame(a: Int, b: Int) = old[a].id == pages[b].id
                override fun areContentsTheSame(a: Int, b: Int) = old[a] == pages[b]
            })
            items = pages
            changes.dispatchUpdatesTo(this)
            refreshNumbers()
        }

        /** Moves a page under the finger; the order is stored when it is dropped. */
        fun move(from: Int, to: Int) {
            if (from !in items.indices || to !in items.indices) return
            items = items.toMutableList().apply { add(to, removeAt(from)) }
            notifyItemMoved(from, to)
        }

        fun refreshNumbers() = notifyItemRangeChanged(0, items.size, PAYLOAD_NUMBER)

        override fun getItemCount() = items.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            PageHolder(ItemPdfPageBinding.inflate(LayoutInflater.from(parent.context), parent, false))

        override fun onBindViewHolder(holder: PageHolder, position: Int, payloads: MutableList<Any>) {
            if (payloads.isNotEmpty() && payloads.all { it == PAYLOAD_NUMBER }) holder.item.tvNumber.text = (position + 1).toString()
            else onBindViewHolder(holder, position)
        }

        override fun onBindViewHolder(holder: PageHolder, position: Int) {
            val page = items[position]
            holder.item.tvNumber.text = (position + 1).toString()
            holder.item.btnRemove.setOnClickListener { state.remove(page) }
            holder.item.btnRotate.setOnClickListener { state.rotate(page) }
            holder.job?.cancel()
            holder.item.ivThumb.setImageDrawable(null)
            holder.job = lifecycleScope.launch {
                val bitmap = withContext(Dispatchers.IO) { runCatching { state.thumbnail(page) }.getOrNull() }
                if (bitmap != null) holder.item.ivThumb.setImageBitmap(bitmap) else holder.item.ivThumb.setImageResource(R.drawable.ic_pdf)
            }
        }

        override fun onViewRecycled(holder: PageHolder) {
            holder.job?.cancel()
        }
    }

    private companion object {
        const val PAYLOAD_NUMBER = "number"
    }
}
