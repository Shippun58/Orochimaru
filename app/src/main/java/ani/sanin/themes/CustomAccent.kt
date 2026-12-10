package ani.sanin.themes

import android.app.Activity
import android.app.UiModeManager
import android.content.Context
import android.content.res.Resources
import android.content.res.loader.ResourcesLoader
import android.graphics.Color
import android.os.Build
import com.google.android.material.R as MaterialR
import com.google.android.material.color.MaterialColorUtilitiesHelper
import com.google.android.material.color.ThemeUtils
import com.google.android.material.color.utilities.Hct
import com.google.android.material.color.utilities.SchemeContent

object CustomAccent {
    private var attached: Pair<Resources, ResourcesLoader>? = null

    fun clear() {
        synchronized(this) {
            attached?.let { (resources, loader) -> resources.removeLoaders(loader) }
            attached = null
        }
    }

    fun apply(activity: Activity, seed: Int, isDark: Boolean): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return false

        val primary = seed or 0xFF000000.toInt()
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

        val loader = createLoader(activity, colors) ?: return false
        synchronized(this) {
            attached?.let { (resources, previous) -> resources.removeLoaders(previous) }
            activity.resources.addLoaders(loader)
            attached = activity.resources to loader
        }
        ThemeUtils.applyThemeOverlay(
            activity,
            MaterialR.style.ThemeOverlay_Material3_PersonalizedColors,
        )
        return true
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
