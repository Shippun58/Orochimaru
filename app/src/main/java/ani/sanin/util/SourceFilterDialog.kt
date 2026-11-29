package ani.sanin.util

import android.content.Context
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.Toast
import com.google.android.material.checkbox.MaterialCheckBox

fun showSourceFilterDialog(context: Context, anime: Boolean, onChanged: () -> Unit) {
    val density = context.resources.displayMetrics.density
    val container = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(
            (16 * density).toInt(),
            (4 * density).toInt(),
            (16 * density).toInt(),
            (4 * density).toInt(),
        )
    }

    val current = SourceFilter.enabled(anime)
    val allKey = SourceFilter.ALL
    val boxes = linkedMapOf<String, MaterialCheckBox>()
    var suppress = false

    fun categoryBoxes() = boxes.filterKeys { it != allKey }

    fun refreshAllBox() {
        val categoryBoxes = categoryBoxes()
        boxes[allKey]?.isChecked = categoryBoxes.values.all { it.isChecked }
    }

    SourceFilter.options(anime).forEach { (key, label) ->
        val box = MaterialCheckBox(context).apply {
            text = label
            textSize = 14f
            isChecked = if (key == allKey) {
                allKey in current || categoryBoxes().values.isNotEmpty() &&
                    SourceFilter.options(anime).drop(1).all { it.first in current }
            } else {
                allKey in current || key in current
            }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
            setOnCheckedChangeListener { _, isChecked ->
                if (suppress) return@setOnCheckedChangeListener
                if (key == allKey) {
                    if (isChecked) {
                        suppress = true
                        categoryBoxes().values.forEach { it.isChecked = true }
                        suppress = false
                    }
                } else {
                    if (!isChecked && categoryBoxes().values.none { it.isChecked }) {
                        suppress = true
                        this.isChecked = true
                        suppress = false
                        Toast.makeText(
                            context,
                            "At least one source must stay on",
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                    suppress = true
                    refreshAllBox()
                    suppress = false
                }
            }
        }
        boxes[key] = box
        container.addView(box)
    }
    suppress = true
    refreshAllBox()
    suppress = false

    context.customAlertDialog().apply {
        setTitle("Filter sources")
        setCustomView(container)
        setPosButton("Apply") {
            val chosen = if (boxes[allKey]?.isChecked == true) {
                setOf(allKey)
            } else {
                categoryBoxes().filter { it.value.isChecked }.keys.toSet()
            }
            SourceFilter.save(anime, chosen)
            onChanged()
        }
        setNegButton("Cancel")
        show()
    }
}
