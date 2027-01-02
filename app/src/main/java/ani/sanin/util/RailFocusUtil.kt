package ani.sanin.util

import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import ani.sanin.R

object RailFocusUtil {
    private val moreTag = "rail_more_button".hashCode()
    private val edgeListenerTag = "rail_edge_listener".hashCode()

    private fun focusTarget(itemView: View): View =
        itemView.findViewById<View>(R.id.sectionMoreButton) ?: itemView

    private fun consumeEdges(view: View, left: Boolean, right: Boolean) {
        if (!left && !right) {
            if (view.getTag(edgeListenerTag) == true) {
                view.setOnKeyListener(null)
                view.setTag(edgeListenerTag, null)
            }
            return
        }
        view.setTag(edgeListenerTag, true)
        view.setOnKeyListener { _, keyCode, event ->
            event.action == KeyEvent.ACTION_DOWN && (
                (left && keyCode == KeyEvent.KEYCODE_DPAD_LEFT) ||
                    (right && keyCode == KeyEvent.KEYCODE_DPAD_RIGHT)
                )
        }
    }

    private fun ensureIds(container: ViewGroup) {
        for (i in 0 until container.childCount) {
            val child = focusTarget(container.getChildAt(i))
            when {
                child.id == R.id.sectionMoreButton -> {
                    child.setTag(moreTag, true)
                    child.id = View.generateViewId()
                }
                child.id == View.NO_ID -> child.id = View.generateViewId()
            }
        }
    }

    fun wireRecyclerViewItem(
        rv: RecyclerView,
        itemView: View,
        upId: Int = View.NO_ID,
        downId: Int = View.NO_ID,
    ) {
        if (rv.indexOfChild(itemView) < 0) return
        ensureIds(rv)
        val lastPosition = (rv.adapter?.itemCount ?: 1) - 1
        for (i in 0 until rv.childCount) {
            val child = rv.getChildAt(i)
            val target = focusTarget(child)
            val position = rv.findContainingViewHolder(child)?.bindingAdapterPosition ?: i
            val previous = if (i > 0) rv.getChildAt(i - 1)?.let { focusTarget(it) } else null
            val next = if (i < rv.childCount - 1) rv.getChildAt(i + 1)?.let { focusTarget(it) } else null
            val isMore = target.getTag(moreTag) == true
            val leftEdge = (previous == null || previous.getTag(moreTag) == true) && position <= 0
            val rightEdge = next == null && position >= lastPosition

            target.nextFocusLeftId =
                previous?.takeIf { it.getTag(moreTag) != true }?.id ?: target.id
            if (!isMore) {
                target.nextFocusRightId = next?.id ?: target.id
                if (upId != View.NO_ID) target.nextFocusUpId = upId
                if (downId != View.NO_ID) target.nextFocusDownId = downId
                consumeEdges(target, left = leftEdge, right = rightEdge)
            } else {
                target.nextFocusRightId = target.id
                consumeEdges(target, left = leftEdge, right = true)
            }
        }
    }

    fun wireVerticalItem(rv: RecyclerView, view: View, firstUpId: Int = View.NO_ID) {
        val idx = rv.indexOfChild(view)
        if (idx < 0) return
        ensureIds(rv)
        val previous = if (idx > 0) rv.getChildAt(idx - 1)?.let { focusTarget(it) } else null
        val next = rv.getChildAt(idx + 1)?.let { focusTarget(it) }
        view.nextFocusUpId = previous?.id ?: firstUpId
        view.nextFocusDownId = next?.id ?: view.id
        if (previous != null) previous.nextFocusDownId = view.id
    }

    fun wireRowItem(row: ViewGroup, view: View) {
        if (row.indexOfChild(view) < 0) return
        ensureIds(row)
        for (i in 0 until row.childCount) {
            val child = focusTarget(row.getChildAt(i))
            val previous = if (i > 0) row.getChildAt(i - 1)?.let { focusTarget(it) } else null
            val next = if (i < row.childCount - 1) row.getChildAt(i + 1)?.let { focusTarget(it) } else null
            child.nextFocusLeftId = previous?.id ?: child.id
            child.nextFocusRightId = next?.id ?: child.id
            consumeEdges(child, left = previous == null, right = next == null)
        }
    }
}
