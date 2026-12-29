package ani.sanin.connections.sanincloud

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.widget.TextView
import ani.sanin.util.customAlertDialog
import org.json.JSONObject

private val glyphs = mapOf(
    "play_arrow" to "▶",
    "fast_forward" to "⏩",
    "bolt" to "⚡",
    "check_circle" to "✓",
    "military_tech" to "✦",
    "emoji_events" to "★",
    "favorite" to "♥",
    "devices" to "▣",
    "extension" to "◈",
    "auto_awesome" to "✧"
)

fun rankForLevel(level: Int): String = when {
    level >= 20 -> "Legend"
    level >= 12 -> "Veteran"
    level >= 6 -> "Otaku"
    level >= 3 -> "Enthusiast"
    else -> "Rookie"
}

fun badgeGlyph(icon: String): String = glyphs[icon] ?: "★"

fun badgeColor(color: String): Int = runCatching { Color.parseColor(color) }.getOrDefault(Color.parseColor("#7B61FF"))

fun badgeChip(context: Context, badge: JSONObject, sizeDp: Int = 30, pinned: Boolean = false): TextView {
    val size = (sizeDp * context.resources.displayMetrics.density).toInt()
    return TextView(context).apply {
        text = badgeGlyph(badge.optString("icon"))
        gravity = Gravity.CENTER
        setTextColor(Color.WHITE)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeDp * 0.48f)
        isFocusable = true
        contentDescription = badge.optString("name")
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(badgeColor(badge.optString("color")))
            if (pinned) setStroke((2 * context.resources.displayMetrics.density).toInt(), Color.WHITE)
        }
        layoutParams = android.view.ViewGroup.LayoutParams(size, size)
    }
}

fun showBadgeDetails(context: Context, badge: JSONObject, earned: Boolean) {
    val status = if (earned) "Earned" else "Locked"
    context.customAlertDialog().apply {
        setTitle("${badgeGlyph(badge.optString("icon"))}  ${badge.optString("name")}")
        setMessage("${badge.optString("description")}\n\n$status")
        setPosButton("OK", null)
    }.show()
}
