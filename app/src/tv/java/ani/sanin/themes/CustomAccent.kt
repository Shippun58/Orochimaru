package ani.sanin.themes

import android.app.Activity
import android.content.res.Configuration

object CustomAccent {
    fun apply(activity: Activity, seed: Int, isDark: Boolean, useOLED: Boolean): Boolean = false

    fun clear() = Unit

    fun isDark(activity: Activity): Boolean =
        (activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
}
