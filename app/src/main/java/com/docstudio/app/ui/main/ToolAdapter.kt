package com.docstudio.app.ui.main

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.docstudio.app.databinding.ItemToolBinding
import com.docstudio.app.ui.common.Tool
import com.docstudio.app.ui.common.setToolIcon

class ToolAdapter(
    private val tools: List<Tool>,
    private val onClick: (Tool) -> Unit
) : RecyclerView.Adapter<ToolAdapter.ViewHolder>() {

    inner class ViewHolder(val binding: ItemToolBinding) : RecyclerView.ViewHolder(binding.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        ViewHolder(ItemToolBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    override fun getItemCount() = tools.size

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val tool = tools[position]
        with(holder.binding) {
            ivIcon.setToolIcon(tool.icon, tool.background, tool.foreground)
            tvTitle.setText(tool.title)
            tvSubtitle.setText(tool.subtitle)
            root.setOnClickListener { onClick(tool) }
        }
    }
}
