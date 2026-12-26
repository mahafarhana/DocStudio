package com.docstudio.app.ui.main

import android.os.Bundle
import android.view.View
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import com.docstudio.app.R
import com.docstudio.app.data.RecentFilesStore
import com.docstudio.app.databinding.FragmentHomeBinding
import com.docstudio.app.ui.common.Tool
import kotlinx.coroutines.launch
import java.util.Calendar

class HomeFragment : Fragment(R.layout.fragment_home) {

    private var _binding: FragmentHomeBinding? = null
    private val binding get() = _binding!!

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        _binding = FragmentHomeBinding.bind(view)

        binding.tvGreeting.setText(greeting())
        val startScan = View.OnClickListener { startActivity(Tool.PDF_SCANNER.intent(requireContext())) }
        binding.cardScan.setOnClickListener(startScan)
        binding.btnStartScan.setOnClickListener(startScan)

        binding.rvTools.layoutManager = GridLayoutManager(requireContext(), 2)
        binding.rvTools.adapter = ToolAdapter(Tool.entries) { tool -> startActivity(tool.intent(requireContext())) }

        val recentAdapter = RecentFileAdapter(
            onClick = { file -> openRecentFile(file) },
            onMore = null
        )
        binding.rvRecent.layoutManager = LinearLayoutManager(requireContext())
        binding.rvRecent.adapter = recentAdapter
        binding.btnSeeAll.setOnClickListener { (activity as? MainActivity)?.selectTab(R.id.nav_files) }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                RecentFilesStore.files.collect { files ->
                    recentAdapter.submitList(files.take(4))
                    binding.rvRecent.isVisible = files.isNotEmpty()
                    binding.tvRecentEmpty.isVisible = files.isEmpty()
                    binding.btnSeeAll.isVisible = files.isNotEmpty()
                }
            }
        }
    }

    private fun greeting(): Int = when (Calendar.getInstance().get(Calendar.HOUR_OF_DAY)) {
        in 5..11 -> R.string.greeting_morning
        in 12..16 -> R.string.greeting_afternoon
        else -> R.string.greeting_evening
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
