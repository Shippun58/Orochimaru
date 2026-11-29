package ani.sanin.util

import android.widget.TextView

fun setEpisodeBadge(view: TextView, number: String) {
    view.text = number
    view.textSize = when (number.length) {
        in 0..2 -> 20f
        3 -> 18f
        else -> 15f
    }
}
