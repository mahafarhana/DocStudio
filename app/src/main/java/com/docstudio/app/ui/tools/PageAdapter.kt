package com.docstudio.app.ui.tools

import android.annotation.SuppressLint
import android.net.Uri
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import coil.load
import com.docstudio.app.R
import com.docstudio.app.databinding.ItemPageBinding
import java.util.Collections

class PageAdapter(
    private val removable: Boolean,
    private val onRemove: (Uri) -> Unit
) : RecyclerView.Adapter<PageAdapter.ViewHolder>() {

    private val items = mutableListOf<Uri>()

    inner class ViewHolder(val binding: ItemPageBinding) : RecyclerView.ViewHolder(binding.root)

    fun currentItems(): List<Uri> = items.toList()

    @SuppressLint("NotifyDataSetChanged")
    fun submit(list: List<Uri>) {
        if (list == items) return
        items.clear()
        items.addAll(list)
        notifyDataSetChanged()
    }

    fun move(from: Int, to: Int) {
        if (from == RecyclerView.NO_POSITION || to == RecyclerView.NO_POSITION) return
        Collections.swap(items, from, to)
        notifyItemMoved(from, to)
    }

    fun refreshNumbers() {
        notifyItemRangeChanged(0, items.size, PAYLOAD_NUMBER)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        ViewHolder(ItemPageBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    override fun getItemCount() = items.size

    override fun onBindViewHolder(holder: ViewHolder, position: Int, payloads: MutableList<Any>) {
        if (payloads.contains(PAYLOAD_NUMBER)) {
            holder.binding.tvNumber.text = (position + 1).toString()
        } else {
            onBindViewHolder(holder, position)
        }
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val uri = items[position]
        with(holder.binding) {
            tvNumber.text = (position + 1).toString()
            ivThumb.load(uri) {
                crossfade(true)
                size(480)
                error(R.drawable.ic_image)
            }
            btnRemove.visibility = if (removable) View.VISIBLE else View.GONE
            btnRemove.setOnClickListener {
                val index = holder.bindingAdapterPosition
                if (index != RecyclerView.NO_POSITION) onRemove(items[index])
            }
        }
    }

    private companion object {
        const val PAYLOAD_NUMBER = "number"
    }
}
