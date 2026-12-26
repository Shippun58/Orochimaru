package ani.sanin.util

import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import ani.sanin.R

object RailFocusUtil {
    private val moreTag = "rail_more_button".hashCode()

    private fun focusTarget(itemView: View): View =
        itemView.findViewById<View>(R.id.sectionMoreButton) ?: itemView

    private fun consumeRightEdge(view: View) {
        val previous = view.getOnKeyListener()
        view.setOnKeyListener { v, keyCode, event ->
            if (previous?.onKey(v, keyCode, event) == true) return@setOnKeyListener true
            event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_DPAD_RIGHT
        }
    }

    private fun consumeLeftEdge(view: View) {
        val previous = view.getOnKeyListener()
        view.setOnKeyListener { v, keyCode, event ->
            if (previous?.onKey(v, keyCode, event) == true) return@setOnKeyListener true
            event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_DPAD_LEFT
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
        val idx = rv.indexOfChild(itemView)
        if (idx < 0) return
        ensureIds(rv)
        val target = focusTarget(itemView)
        val isMore = target.getTag(moreTag) == true

        if (!isMore) {
            val previous = if (idx > 0) rv.getChildAt(idx - 1)?.let { focusTarget(it) } else null
            val next = rv.getChildAt(idx + 1)?.let { focusTarget(it) }
            target.nextFocusLeftId =
                previous?.takeIf { it.getTag(moreTag) != true }?.id ?: target.id
            target.nextFocusRightId = next?.id ?: target.id
            if (upId != View.NO_ID) target.nextFocusUpId = upId
            if (downId != View.NO_ID) target.nextFocusDownId = downId
            if (next == null) consumeRightEdge(target)
            if (previous == null || previous.getTag(moreTag) == true) consumeLeftEdge(target)
            if (previous != null && previous.getTag(moreTag) != true) {
                previous.nextFocusRightId = target.id
            }
        }

        for (i in 0 until rv.childCount) {
            val child = focusTarget(rv.getChildAt(i))
            if (child.getTag(moreTag) == true) {
                val previous = if (i > 0) rv.getChildAt(i - 1)?.let { focusTarget(it) } else null
                child.nextFocusLeftId =
                    previous?.takeIf { it.getTag(moreTag) != true }?.id ?: child.id
                child.nextFocusRightId = child.id
                consumeRightEdge(child)
                if (previous == null || previous.getTag(moreTag) == true) consumeLeftEdge(child)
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
        val idx = row.indexOfChild(view)
        if (idx < 0) return
        ensureIds(row)
        val previous = if (idx > 0) row.getChildAt(idx - 1)?.let { focusTarget(it) } else null
        val next = row.getChildAt(idx + 1)?.let { focusTarget(it) }
        view.nextFocusLeftId = previous?.id ?: view.id
        view.nextFocusRightId = next?.id ?: view.id
        if (next == null) consumeRightEdge(view)
        if (previous == null) consumeLeftEdge(view)
        previous?.nextFocusRightId = view.id
    }
}
