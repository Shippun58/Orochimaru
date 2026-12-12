package ani.sanin.settings

import android.content.Context
import android.graphics.Color
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import ani.sanin.R
import ani.sanin.themes.ThemeManager
import ani.sanin.util.FocusEffectUtil
import com.google.android.flexbox.AlignItems
import com.google.android.flexbox.FlexWrap
import com.google.android.flexbox.FlexboxLayout
import com.google.android.flexbox.JustifyContent

object AccentSwatches {
    private data class Swatch(val value: Int, val name: String, val color: Int)

    private val presets = listOf(
        Swatch(8, "Monochrome", Color.WHITE),
        Swatch(1, "Ocean", ThemeManager.accentColorToInt(1)),
        Swatch(2, "Blood", ThemeManager.accentColorToInt(2)),
        Swatch(3, "Lime", ThemeManager.accentColorToInt(3)),
        Swatch(4, "Sun", ThemeManager.accentColorToInt(4)),
        Swatch(5, "Kurama", ThemeManager.accentColorToInt(5)),
        Swatch(6, "Saikou", ThemeManager.accentColorToInt(6)),
        Swatch(7, "Indigo", ThemeManager.accentColorToInt(7)),
    )

    fun add(
        context: Context,
        container: LinearLayout,
        selected: Int,
        useCustom: Boolean,
        customColor: Int,
        onSelect: (Int) -> Unit,
        onCustom: (Int) -> Unit,
    ): List<View> {
        val primary = themeColor(context, com.google.android.material.R.attr.colorPrimary)
        val onSurface = themeColor(context, com.google.android.material.R.attr.colorOnSurface)
        val circles = mutableListOf<View>()
        val row = FlexboxLayout(context).apply {
            layoutParams = android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
            flexWrap = FlexWrap.NOWRAP
            justifyContent = JustifyContent.FLEX_START
            alignItems = AlignItems.CENTER
            setPadding(4.dp(context), 4.dp(context), 4.dp(context), 4.dp(context))
        }

        presets.forEach { swatch ->
            val isSelected = !useCustom && swatch.value == selected
            val checkColor = contrastColor(swatch.color)

            val circle = ImageButton(context).apply {
                background = android.graphics.drawable.GradientDrawable().apply {
                    shape = android.graphics.drawable.GradientDrawable.OVAL
                    setColor(swatch.color)
                    setStroke(
                        if (isSelected) 4.dp(context) else 2.dp(context),
                        if (isSelected) primary else Color.argb(70, 255, 255, 255),
                    )
                }
                if (isSelected) {
                    setImageResource(R.drawable.ic_check)
                    setColorFilter(checkColor)
                    scaleType = ImageView.ScaleType.CENTER
                    setPadding(10.dp(context), 10.dp(context), 10.dp(context), 10.dp(context))
                }
                contentDescription = swatch.name
                isFocusable = true
                layoutParams = LinearLayout.LayoutParams(44.dp(context), 44.dp(context)).apply {
                    gravity = android.view.Gravity.CENTER
                }
                setOnClickListener {
                    if (swatch.value != selected || useCustom) onSelect(swatch.value)
                }
                FocusEffectUtil.applyFocusListener(this)
            }
            circles.add(circle)

            val cell = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = android.view.Gravity.CENTER_HORIZONTAL
                layoutParams = FlexboxLayout.LayoutParams(64.dp(context), ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    flexShrink = 0f
                    setMargins(2.dp(context), 4.dp(context), 2.dp(context), 4.dp(context))
                }
                addView(circle)
                addView(TextView(context).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply { gravity = android.view.Gravity.CENTER }
                    text = swatch.name
                    textSize = 11f
                    gravity = android.view.Gravity.CENTER
                    textAlignment = View.TEXT_ALIGNMENT_CENTER
                    isSingleLine = true
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    setTextColor(
                        if (isSelected) {
                            primary
                        } else {
                            Color.argb(150, Color.red(onSurface), Color.green(onSurface), Color.blue(onSurface))
                        },
                    )
                })
            }
            row.addView(cell)
        }

        wireFocus(circles)
        container.removeAllViews()
        container.addView(HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            addView(row)
        })
        return circles
    }

    fun wireFocus(circles: List<View>) {
        circles.forEach { circle ->
            if (circle.id == View.NO_ID) circle.id = View.generateViewId()
        }
        circles.forEachIndexed { index, circle ->
            circle.nextFocusLeftId = if (index > 0) circles[index - 1].id else View.NO_ID
            circle.nextFocusRightId = if (index < circles.lastIndex) circles[index + 1].id else View.NO_ID
            circle.nextFocusUpId = View.NO_ID
            circle.nextFocusDownId = View.NO_ID
        }
    }

    private fun contrastColor(color: Int): Int {
        val luminance = Color.red(color) * 0.299 + Color.green(color) * 0.587 + Color.blue(color) * 0.114
        return if (luminance > 150) Color.BLACK else Color.WHITE
    }

    private fun themeColor(context: Context, attr: Int): Int {
        val value = TypedValue()
        context.theme.resolveAttribute(attr, value, true)
        return value.data
    }

    private fun Int.dp(context: Context): Int = (this * context.resources.displayMetrics.density).toInt()
}
