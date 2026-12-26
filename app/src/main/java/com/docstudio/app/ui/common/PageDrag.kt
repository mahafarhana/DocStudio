package com.docstudio.app.ui.common

import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.RecyclerView
import kotlin.math.abs

/** Lets the pages in a grid be moved with a long press; [onDrop] is called when one is let go. */
fun RecyclerView.enablePageDrag(onMove: (from: Int, to: Int) -> Unit, onDrop: () -> Unit) {
    val directions = ItemTouchHelper.UP or ItemTouchHelper.DOWN or ItemTouchHelper.LEFT or ItemTouchHelper.RIGHT
    ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(directions, 0) {
        override fun onMove(list: RecyclerView, from: RecyclerView.ViewHolder, to: RecyclerView.ViewHolder): Boolean {
            onMove(from.bindingAdapterPosition, to.bindingAdapterPosition)
            return true
        }

        /** The place the page is mostly over. By default it has to be pulled past it, which misses exact drops. */
        override fun chooseDropTarget(
            selected: RecyclerView.ViewHolder, targets: MutableList<RecyclerView.ViewHolder>, curX: Int, curY: Int
        ): RecyclerView.ViewHolder? = targets.firstOrNull {
            abs(it.itemView.left - curX) < it.itemView.width / 2 && abs(it.itemView.top - curY) < it.itemView.height / 2
        }

        override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) = Unit

        override fun clearView(list: RecyclerView, holder: RecyclerView.ViewHolder) {
            super.clearView(list, holder)
            onDrop()
        }
    }).attachToRecyclerView(this)
}
