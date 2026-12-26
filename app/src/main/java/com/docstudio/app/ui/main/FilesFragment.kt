package com.docstudio.app.ui.main

import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.PopupMenu
import android.widget.Toast
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import com.docstudio.app.R
import com.docstudio.app.data.FileKind
import com.docstudio.app.data.RecentFile
import com.docstudio.app.data.RecentFilesStore
import com.docstudio.app.databinding.FragmentFilesBinding
import com.docstudio.app.storage.FileActions
import com.docstudio.app.ui.common.openDocument
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class FilesFragment : Fragment(R.layout.fragment_files) {

    private var _binding: FragmentFilesBinding? = null
    private val binding get() = _binding!!

    private lateinit var adapter: RecentFileAdapter
    private var allFiles: List<RecentFile> = emptyList()
    private var filter: FileKind? = null
    private var query: String = ""

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        _binding = FragmentFilesBinding.bind(view)

        adapter = RecentFileAdapter(onClick = ::openFile, onMore = ::showMenu)
        binding.rvFiles.layoutManager = LinearLayoutManager(requireContext())
        binding.rvFiles.adapter = adapter

        binding.etSearch.doAfterTextChanged {
            query = it?.toString()?.trim().orEmpty()
            applyFilter()
        }
        binding.chipGroupFilter.setOnCheckedStateChangeListener { _, ids ->
            filter = when (ids.firstOrNull()) {
                R.id.chipPdf -> FileKind.PDF
                R.id.chipDoc -> FileKind.DOC
                R.id.chipImage -> FileKind.IMAGE
                else -> null
            }
            applyFilter()
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                RecentFilesStore.files.collect { files ->
                    allFiles = files
                    applyFilter()
                }
            }
        }
    }

    private fun applyFilter() {
        val visible = allFiles.filter { file ->
            (filter == null || file.kind == filter) && (query.isEmpty() || file.name.contains(query, ignoreCase = true))
        }
        adapter.submitList(visible)
        binding.emptyState.isVisible = visible.isEmpty()
        binding.rvFiles.isVisible = visible.isNotEmpty()
        binding.tvEmptyTitle.setText(if (allFiles.isEmpty()) R.string.files_empty_title else R.string.files_no_match_title)
        binding.tvEmptyMessage.setText(if (allFiles.isEmpty()) R.string.files_empty_message else R.string.files_no_match_message)
    }

    private fun openFile(file: RecentFile) = openRecentFile(file)

    private fun showMenu(file: RecentFile, anchor: View) {
        PopupMenu(requireContext(), anchor).apply {
            menuInflater.inflate(R.menu.menu_file_item, menu)
            setOnMenuItemClickListener { item ->
                when (item.itemId) {
                    R.id.action_open_file -> openFile(file)
                    R.id.action_share_file -> FileActions.share(requireContext(), listOf(Uri.parse(file.uri)), listOf(file.mime))
                    R.id.action_remove_file -> RecentFilesStore.remove(file.uri)
                    R.id.action_delete_file -> confirmDelete(file)
                }
                true
            }
        }.show()
    }

    private fun confirmDelete(file: RecentFile) {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.delete_title)
            .setMessage(getString(R.string.delete_message, file.name))
            .setPositiveButton(R.string.action_delete) { _, _ -> deleteFile(file) }
            .setNegativeButton(R.string.action_cancel, null)
            .show()
    }

    private fun deleteFile(file: RecentFile) {
        val context = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            val deleted = withContext(Dispatchers.IO) { FileActions.delete(context, Uri.parse(file.uri)) }
            if (deleted) {
                RecentFilesStore.remove(file.uri)
                Toast.makeText(context, R.string.file_deleted, Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(context, R.string.error_delete, Toast.LENGTH_LONG).show()
            }
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}

/** Opens a recent file, or offers to drop it from the list if it was moved or deleted. */
internal fun Fragment.openRecentFile(file: RecentFile) {
    val context = requireContext().applicationContext
    viewLifecycleOwner.lifecycleScope.launch {
        val uri = Uri.parse(file.uri)
        val exists = withContext(Dispatchers.IO) { FileActions.exists(context, uri) }
        if (view == null) return@launch
        if (exists) {
            requireContext().openDocument(uri, file.mime)
        } else {
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.file_missing_title)
                .setMessage(getString(R.string.file_missing_message, file.name))
                .setPositiveButton(R.string.action_remove_from_list) { _, _ -> RecentFilesStore.remove(file.uri) }
                .setNegativeButton(R.string.action_cancel, null)
                .show()
        }
    }
}
