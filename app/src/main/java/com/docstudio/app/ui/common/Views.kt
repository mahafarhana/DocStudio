package com.docstudio.app.ui.common

import android.content.res.ColorStateList
import android.graphics.Color
import android.view.LayoutInflater
import android.view.View
import android.widget.ImageView
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.annotation.ColorRes
import androidx.annotation.DrawableRes
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import com.docstudio.app.R
import com.docstudio.app.data.FileKind
import com.docstudio.app.engine.ScanFilter
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup

/**
 * Draws the activity edge-to-edge (mandatory from API 35) and pads [root] so content clears the
 * status bar, navigation bar, display cutout and keyboard. With [padBottom] false the bottom inset
 * is passed on instead, for screens whose bottom bar handles it itself. An [appBar] is stretched up
 * behind the status bar, whose icons are then white because the bar is dark in both themes.
 */
fun ComponentActivity.applySystemBarInsets(root: View, appBar: View? = null, padBottom: Boolean = true) {
    if (appBar == null) enableEdgeToEdge() else enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT))
    val barHeight = appBar?.layoutParams?.height ?: 0
    ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
        val bars = insets.getInsets(
            WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout() or
                WindowInsetsCompat.Type.ime()
        )
        view.updatePadding(left = bars.left, top = if (appBar == null) bars.top else 0, right = bars.right, bottom = if (padBottom) bars.bottom else 0)
        appBar?.updatePadding(top = bars.top)
        if (barHeight > 0) appBar?.updateLayoutParams { height = barHeight + bars.top }
        if (padBottom) WindowInsetsCompat.CONSUMED else insets
    }
}

/** Fills [this] with one filter chip per [ScanFilter], checks [selected] and reports changes. */
fun ChipGroup.bindScanFilters(selected: ScanFilter, onChange: (ScanFilter) -> Unit) {
    removeAllViews()
    val inflater = LayoutInflater.from(context)
    ScanFilter.entries.forEach { filter ->
        val chip = inflater.inflate(R.layout.item_filter_chip, this, false) as Chip
        chip.id = View.generateViewId()
        chip.tag = filter
        chip.setText(filter.label)
        addView(chip)
        if (filter == selected) check(chip.id)
    }
    setOnCheckedStateChangeListener { group, ids ->
        val filter = ids.firstOrNull()?.let { group.findViewById<Chip>(it)?.tag as? ScanFilter } ?: return@setOnCheckedStateChangeListener
        onChange(filter)
    }
}

fun ImageView.setToolIcon(@DrawableRes icon: Int, @ColorRes background: Int, @ColorRes foreground: Int) {
    setImageResource(icon)
    backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(context, background))
    imageTintList = ColorStateList.valueOf(ContextCompat.getColor(context, foreground))
}

fun FileKind.iconRes(): Int = when (this) {
    FileKind.PDF -> R.drawable.ic_pdf
    FileKind.DOC -> R.drawable.ic_doc
    FileKind.IMAGE -> R.drawable.ic_image
    FileKind.OTHER -> R.drawable.ic_folder
}

fun FileKind.backgroundRes(): Int = when (this) {
    FileKind.PDF -> R.color.tool_pdf_bg
    FileKind.DOC -> R.color.tool_doc_bg
    FileKind.IMAGE -> R.color.tool_img_bg
    FileKind.OTHER -> R.color.tool_conv_bg
}

fun FileKind.foregroundRes(): Int = when (this) {
    FileKind.PDF -> R.color.tool_pdf_fg
    FileKind.DOC -> R.color.tool_doc_fg
    FileKind.IMAGE -> R.color.tool_img_fg
    FileKind.OTHER -> R.color.tool_conv_fg
}

fun FileKind.labelRes(): Int = when (this) {
    FileKind.PDF -> R.string.kind_pdf
    FileKind.DOC -> R.string.kind_doc
    FileKind.IMAGE -> R.string.kind_image
    FileKind.OTHER -> R.string.kind_file
}
