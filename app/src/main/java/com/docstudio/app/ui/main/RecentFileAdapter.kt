package com.docstudio.app.ui.main

import android.net.Uri
import android.text.format.DateUtils
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import coil.dispose
import coil.load
import coil.transform.RoundedCornersTransformation
import com.docstudio.app.R
import com.docstudio.app.data.FileKind
import com.docstudio.app.data.RecentFile
import com.docstudio.app.databinding.ItemRecentFileBinding
import com.docstudio.app.storage.FileUtils
import com.docstudio.app.ui.common.backgroundRes
import com.docstudio.app.ui.common.foregroundRes
import com.docstudio.app.ui.common.iconRes
import com.docstudio.app.ui.common.labelRes
import com.docstudio.app.ui.common.setToolIcon

class RecentFileAdapter(
    private val onClick: (RecentFile) -> Unit,
    private val onMore: ((RecentFile, View) -> Unit)?
) : ListAdapter<RecentFile, RecentFileAdapter.ViewHolder>(Diff) {

    inner class ViewHolder(val binding: ItemRecentFileBinding) : RecyclerView.ViewHolder(binding.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        ViewHolder(ItemRecentFileBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val file = getItem(position)
        val context = holder.itemView.context
        with(holder.binding) {
            tvName.text = file.name
            val date = DateUtils.getRelativeTimeSpanString(
                file.savedAt, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS
            )
            tvMeta.text = context.getString(
                R.string.file_meta, context.getString(file.kind.labelRes()), FileUtils.formatSize(file.size), date
            )
            tvLocation.text = file.location
            bindIcon(ivType, file)
            root.setOnClickListener { onClick(file) }
            if (onMore != null) {
                btnMore.visibility = View.VISIBLE
                btnMore.setOnClickListener { onMore.invoke(file, it) }
            } else {
                btnMore.visibility = View.GONE
            }
        }
    }

    private fun bindIcon(view: ImageView, file: RecentFile) {
        val padding = view.resources.getDimensionPixelSize(R.dimen.file_icon_padding)
        if (file.kind == FileKind.IMAGE) {
            view.setPadding(0, 0, 0, 0)
            view.imageTintList = null
            view.scaleType = ImageView.ScaleType.CENTER_CROP
            view.load(Uri.parse(file.uri)) {
                crossfade(true)
                transformations(RoundedCornersTransformation(view.resources.getDimension(R.dimen.file_icon_radius)))
                error(R.drawable.ic_image)
            }
        } else {
            view.dispose()
            view.setPadding(padding, padding, padding, padding)
            view.scaleType = ImageView.ScaleType.FIT_CENTER
            view.setToolIcon(file.kind.iconRes(), file.kind.backgroundRes(), file.kind.foregroundRes())
        }
    }

    private object Diff : DiffUtil.ItemCallback<RecentFile>() {
        override fun areItemsTheSame(oldItem: RecentFile, newItem: RecentFile) = oldItem.uri == newItem.uri
        override fun areContentsTheSame(oldItem: RecentFile, newItem: RecentFile) = oldItem == newItem
    }
}
