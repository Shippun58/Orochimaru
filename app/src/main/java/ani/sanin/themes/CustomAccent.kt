package ani.sanin.themes

import android.app.Activity
import android.app.UiModeManager
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.content.res.loader.ResourcesLoader
import android.graphics.Color
import android.os.Build
import androidx.core.content.ContextCompat
import ani.sanin.R
import com.google.android.material.R as MaterialR
import com.google.android.material.color.MaterialColorUtilitiesHelper
import com.google.android.material.color.ThemeUtils
import com.google.android.material.color.utilities.Hct
import com.google.android.material.color.utilities.SchemeContent
import java.util.WeakHashMap

object CustomAccent {
    private data class Attachment(
        val loader: ResourcesLoader,
        val seed: Int,
        val isDark: Boolean,
        val useOLED: Boolean,
    )

    private val attached = WeakHashMap<Resources, Attachment>()

    fun clear() {
        synchronized(this) {
            attached.forEach { (resources, attachment) -> resources.removeLoaders(attachment.loader) }
            attached.clear()
        }
    }

    fun apply(activity: Activity, seed: Int, isDark: Boolean, useOLED: Boolean): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return false

        val primary = seed or 0xFF000000.toInt()
        val resources = activity.resources
        val existing = synchronized(this) { attached[resources] }
        if (existing != null && existing.seed == primary &&
            existing.isDark == isDark && existing.useOLED == useOLED
        ) {
            applyOverlay(activity)
            return true
        }

        val scheme = SchemeContent(Hct.fromInt(primary), isDark, contrast(activity))
        val colors = MaterialColorUtilitiesHelper
            .createColorResourcesIdsToColorValues(scheme)
            .toMutableMap()
        val hct = Hct.fromInt(primary)
        colors[MaterialR.color.material_personalized_color_primary] = primary
        colors[MaterialR.color.material_personalized_color_on_primary] = onColor(primary)
        colors[MaterialR.color.material_personalized_color_primary_container] =
            Hct.from(hct.hue, hct.chroma, if (isDark) 30.0 else 90.0).toInt()
        colors[MaterialR.color.material_personalized_color_on_primary_container] =
            Hct.from(hct.hue, hct.chroma, if (isDark) 90.0 else 10.0).toInt()
        if (useOLED) {
            val black = ContextCompat.getColor(activity, R.color.darkest_Black)
            colors[MaterialR.color.material_personalized_color_background] = black
            colors[MaterialR.color.material_personalized_color_surface] = black
            colors[MaterialR.color.material_personalized_color_surface_variant] =
                ContextCompat.getColor(activity, R.color.nav_bg)
        }

        val loader = createLoader(activity, colors) ?: return false
        synchronized(this) {
            attached[resources]?.let { resources.removeLoaders(it.loader) }
            resources.addLoaders(loader)
            attached[resources] = Attachment(loader, primary, isDark, useOLED)
        }
        applyOverlay(activity)
        return true
    }

    fun isDark(activity: Activity): Boolean =
        (activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

    private fun applyOverlay(activity: Activity) {
        ThemeUtils.applyThemeOverlay(
            activity,
            MaterialR.style.ThemeOverlay_Material3_PersonalizedColors,
        )
    }

    private fun createLoader(context: Context, colors: Map<Int, Int>): ResourcesLoader? = try {
        val creator = Class.forName("com.google.android.material.color.ColorResourcesLoaderCreator")
        val create = creator.getDeclaredMethod("create", Context::class.java, Map::class.java)
        create.isAccessible = true
        create.invoke(null, context, colors) as? ResourcesLoader
    } catch (_: Exception) {
        null
    }

    private fun contrast(context: Context): Double =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            (context.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager)
                ?.contrast?.toDouble() ?: 0.0
        } else {
            0.0
        }

    private fun onColor(color: Int): Int {
        val luminance = Color.red(color) * 0.299 +
            Color.green(color) * 0.587 +
            Color.blue(color) * 0.114
        return if (luminance > 150) Color.BLACK else Color.WHITE
    }
}
