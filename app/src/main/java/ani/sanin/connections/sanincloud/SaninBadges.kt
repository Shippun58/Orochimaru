package ani.sanin.connections.sanincloud

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import ani.sanin.R
import ani.sanin.getThemeColor
import ani.sanin.util.customAlertDialog
import org.json.JSONObject

fun rankForLevel(level: Int): String = when {
    level >= 20 -> "Legend"
    level >= 12 -> "Veteran"
    level >= 6 -> "Otaku"
    level >= 3 -> "Enthusiast"
    else -> "Rookie"
}

fun badgeChip(context: Context, badge: JSONObject, sizeDp: Int = 36, pinned: Boolean = false): View {
    val density = context.resources.displayMetrics.density
    val size = (sizeDp * density).toInt()
    val iconSize = (sizeDp * 0.52f * density).toInt()
    val primary = context.getThemeColor(android.R.attr.colorPrimary)
    val onPrimary = context.getThemeColor(android.R.attr.colorOnPrimary)
    val iconName = badge.optString("icon")
    val resId = context.resources.getIdentifier(iconName, "drawable", context.packageName)

    val container = FrameLayout(context).apply {
        layoutParams = ViewGroup.LayoutParams(size, size)
        isFocusable = true
        contentDescription = badge.optString("name")
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(primary)
            if (pinned) setStroke((2 * density).toInt(), Color.WHITE)
        }
    }
    val icon = ImageView(context).apply {
        layoutParams = FrameLayout.LayoutParams(iconSize, iconSize, Gravity.CENTER)
        setImageResource(if (resId != 0) resId else R.drawable.ic_round_star_24)
        setColorFilter(onPrimary)
    }
    container.addView(icon)
    return container
}

fun showBadgeDetails(context: Context, badge: JSONObject, earned: Boolean) {
    val status = if (earned) "Earned" else "Locked"
    context.customAlertDialog().apply {
        setTitle(badge.optString("name"))
        setMessage("${badge.optString("description")}\n\n$status")
        setPosButton("OK", null)
    }.show()
}
