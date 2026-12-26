package com.docstudio.app.ui.tools

import android.net.Uri
import android.os.Bundle
import android.widget.PopupMenu
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.RecyclerView
import com.docstudio.app.R
import com.docstudio.app.data.AppPrefs
import com.docstudio.app.data.Mime
import com.docstudio.app.databinding.ActivityPdfMakerBinding
import com.docstudio.app.engine.DocScanner
import com.docstudio.app.engine.PageSize
import com.docstudio.app.engine.PdfBuilder
import com.docstudio.app.engine.ScanFilter
import com.docstudio.app.ui.common.bindScanFilters
import com.docstudio.app.storage.FileUtils
import com.docstudio.app.storage.OutputFile
import com.docstudio.app.ui.base.BaseToolActivity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class PdfMakerViewModel : ViewModel() {
    private val _pages = MutableStateFlow<List<Uri>>(emptyList())
    val pages: StateFlow<List<Uri>> = _pages.asStateFlow()

    /** Photos usually want no processing, so PDF Maker starts at Original rather than the scanner default. */
    var filter = ScanFilter.ORIGINAL

    fun add(uris: List<Uri>) {
        if (uris.isNotEmpty()) _pages.value = (_pages.value + uris).distinct()
    }

    fun set(uris: List<Uri>) {
        _pages.value = uris
    }

    fun remove(uri: Uri) {
        _pages.value = _pages.value - uri
    }
}

/** Point 1: PDF Maker — images (gallery / files / camera scan) → reorderable pages → PDF. */
class PdfMakerActivity : BaseToolActivity() {

    private lateinit var binding: ActivityPdfMakerBinding
    private val pages: PdfMakerViewModel by viewModels()
    private lateinit var adapter: PageAdapter

    private val pickPhotos = registerForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(MAX_PICK)) {
        pages.add(it)
    }
    private val pickFiles = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) {
        pages.add(it)
    }
    private val scan = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        DocScanner.parse(result)?.pages?.map { it.imageUri }?.let(pages::add)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityPdfMakerBinding.inflate(layoutInflater)
        setContentView(binding.root)
        bindToolbar(binding.root, binding.toolbar)

        adapter = PageAdapter(removable = true, onRemove = pages::remove)
        binding.rvPages.layoutManager = GridLayoutManager(this, 3)
        binding.rvPages.adapter = adapter
        ItemTouchHelper(dragCallback()).attachToRecyclerView(binding.rvPages)

        if (savedInstanceState == null) {
            binding.chipGroupPageSize.check(if (AppPrefs.pageSize == PageSize.LETTER) R.id.chipLetter else R.id.chipA4)
        }

        binding.chipGroupFilter.bindScanFilters(pages.filter) { pages.filter = it }
        binding.btnAdd.setOnClickListener { showAddMenu() }
        binding.btnEmptyAdd.setOnClickListener { showAddMenu() }
        binding.btnCreate.setOnClickListener { createPdf() }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                pages.pages.collect { list ->
                    adapter.submit(list)
                    binding.emptyState.isVisible = list.isEmpty()
                    binding.rvPages.isVisible = list.isNotEmpty()
                    binding.btnCreate.isEnabled = list.isNotEmpty()
                    binding.toolbar.subtitle = if (list.isEmpty()) null
                    else resources.getQuantityString(R.plurals.pages_count, list.size, list.size)
                }
            }
        }
    }

    private fun showAddMenu() {
        PopupMenu(this, binding.btnAdd).apply {
            menuInflater.inflate(R.menu.menu_add_images, menu)
            setOnMenuItemClickListener { item ->
                when (item.itemId) {
                    R.id.add_gallery -> pickPhotos.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                    )
                    R.id.add_files -> pickFiles.launch(arrayOf("image/*"))
                    R.id.add_scan -> DocScanner.start(this@PdfMakerActivity, scan, includePdf = false) { error ->
                        showError(getString(R.string.error_scanner_unavailable, error.localizedMessage.orEmpty()))
                    }
                }
                true
            }
        }.show()
    }

    private fun dragCallback() = object : ItemTouchHelper.SimpleCallback(
        ItemTouchHelper.UP or ItemTouchHelper.DOWN or ItemTouchHelper.LEFT or ItemTouchHelper.RIGHT, 0
    ) {
        override fun onMove(
            recyclerView: RecyclerView,
            viewHolder: RecyclerView.ViewHolder,
            target: RecyclerView.ViewHolder
        ): Boolean {
            adapter.move(viewHolder.bindingAdapterPosition, target.bindingAdapterPosition)
            return true
        }

        override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) = Unit

        override fun clearView(recyclerView: RecyclerView, viewHolder: RecyclerView.ViewHolder) {
            super.clearView(recyclerView, viewHolder)
            pages.set(adapter.currentItems())
            recyclerView.post { adapter.refreshNumbers() }
        }
    }

    private fun createPdf() {
        val uris = pages.pages.value
        if (uris.isEmpty()) return
        val pageSize = when (binding.chipGroupPageSize.checkedChipId) {
            R.id.chipLetter -> PageSize.LETTER
            R.id.chipFit -> null
            else -> PageSize.A4
        }
        val margin = if (binding.switchMargins.isChecked) 24f else 0f
        val maxPixels = when (binding.chipGroupQuality.checkedChipId) {
            R.id.chipHigh -> 2400
            R.id.chipSmall -> 1100
            else -> 1600
        }
        val context = applicationContext
        val base = FileUtils.timestampName("PDF")
        val filter = pages.filter
        work.run(getString(R.string.progress_creating_pdf), base) { progress ->
            val out = FileUtils.workFile(context, "pdf")
            PdfBuilder.imagesToPdf(context, uris, pageSize, margin, maxPixels, out, filter) { current, total ->
                progress.update(current, total, null)
            }
            listOf(OutputFile(out, "$base.pdf", Mime.PDF))
        }
    }

    private companion object {
        const val MAX_PICK = 50
    }
}
