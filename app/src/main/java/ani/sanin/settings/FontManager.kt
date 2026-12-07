package ani.sanin.settings

import android.app.Activity
import android.content.Context
import android.graphics.Typeface
import android.net.Uri
import android.provider.OpenableColumns
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import ani.sanin.App
import ani.sanin.R
import ani.sanin.settings.saving.PrefManager
import ani.sanin.settings.saving.PrefName
import ani.sanin.util.FocusEffectUtil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.lang.ref.WeakReference
import java.net.HttpURLConnection
import java.util.WeakHashMap
import java.net.URL

object FontManager {
    private data class AppliedFont(val key: String, val style: Int, val applied: Typeface)
    private val appliedFonts = WeakHashMap<View, AppliedFont>()
    private val windowObservers = WeakHashMap<View, WeakReference<ViewTreeObserver.OnGlobalLayoutListener>>()
    private var cachedKey: String? = null
    private var cachedTypeface: Typeface? = null

    data class FontEntry(
        val key: String,
        val label: String,
        val resId: Int? = null,
        val files: List<Pair<String, String>> = emptyList(),
        val custom: Boolean = false,
    )

    private val saninFonts = listOf(
        FontEntry("system", "System Default"),
        FontEntry("google_sans", "Google Sans", R.font.google_sans),
        FontEntry("poppins", "Sanin (Poppins)", R.font.poppins),
        FontEntry("poppins_semi_bold", "Poppins SemiBold", R.font.poppins_semi_bold),
        FontEntry("poppins_bold", "Poppins Bold", R.font.poppins_bold),
        FontEntry("poppins_thin", "Poppins Thin", R.font.poppins_thin),
        FontEntry("century_gothic", "Century Gothic", R.font.century_gothic_regular),
        FontEntry("levenim_mt", "Levenim MT Bold", R.font.levenim_mt_bold),
        FontEntry("blocky", "Blocky", R.font.blocky),
        FontEntry("product_sans_regular", "Product Sans Regular", R.font.productsans_regular),
        FontEntry("product_sans_italic", "Product Sans Italic", R.font.productsans_italic),
        FontEntry("product_sans_medium", "Product Sans Medium", R.font.productsans_medium),
        FontEntry("product_sans_mediumitalic", "Product Sans Medium Italic", R.font.productsans_mediumitalic),
        FontEntry("product_sans_bold", "Product Sans Bold", R.font.productsans_bold),
        FontEntry("product_sans_bolditalic", "Product Sans Bold Italic", R.font.productsans_bolditalic),
        FontEntry("product_sans_light", "Product Sans Light", R.font.productsans_light),
        FontEntry("product_sans_lightitalic", "Product Sans Light Italic", R.font.productsans_lightitalic),
        FontEntry("product_sans_thin", "Product Sans Thin", R.font.productsans_thin),
        FontEntry("product_sans_thinitalic", "Product Sans Thin Italic", R.font.productsans_thinitalic),
        FontEntry("product_sans_black", "Product Sans Black", R.font.productsans_black),
        FontEntry("product_sans_blackitalic", "Product Sans Black Italic", R.font.productsans_blackitalic),
    )

    private val anymexFonts = listOf(
        FontEntry(
            "Linotte",
            "Linotte",
            files = listOf(
                "Linotte-Regular.otf" to "https://raw.githubusercontent.com/RyanYuuki/AnymeX/main/assets/fonts/Linotte-Regular.otf",
                "Linotte-SemiBold.otf" to "https://raw.githubusercontent.com/RyanYuuki/AnymeX/main/assets/fonts/Linotte-SemiBold.otf",
                "Linotte-Bold.otf" to "https://raw.githubusercontent.com/RyanYuuki/AnymeX/main/assets/fonts/Linotte-Bold.otf",
            ),
        ),
        FontEntry(
            "Outfit",
            "Outfit",
            files = listOf("Outfit.ttf" to "https://raw.githubusercontent.com/google/fonts/main/ofl/outfit/Outfit%5Bwght%5D.ttf"),
        ),
        FontEntry(
            "SF Pro",
            "SF Pro",
            files = listOf(
                "SF-Pro-Display-Regular.otf" to "https://raw.githubusercontent.com/sahibjotsaggu/San-Francisco-Pro-Fonts/master/SF-Pro-Display-Regular.otf",
                "SF-Pro-Display-Medium.otf" to "https://raw.githubusercontent.com/sahibjotsaggu/San-Francisco-Pro-Fonts/master/SF-Pro-Display-Medium.otf",
                "SF-Pro-Display-Semibold.otf" to "https://raw.githubusercontent.com/sahibjotsaggu/San-Francisco-Pro-Fonts/master/SF-Pro-Display-Semibold.otf",
                "SF-Pro-Display-Bold.otf" to "https://raw.githubusercontent.com/sahibjotsaggu/San-Francisco-Pro-Fonts/master/SF-Pro-Display-Bold.otf",
            ),
        ),
        FontEntry(
            "Inter",
            "Inter",
            files = listOf("Inter.ttf" to "https://raw.githubusercontent.com/google/fonts/main/ofl/inter/Inter%5Bopsz%2Cwght%5D.ttf"),
        ),
        FontEntry(
            "Montserrat",
            "Montserrat",
            files = listOf("Montserrat.ttf" to "https://raw.githubusercontent.com/google/fonts/main/ofl/montserrat/Montserrat%5Bwght%5D.ttf"),
        ),
        FontEntry(
            "Lato",
            "Lato",
            files = listOf("Lato-Regular.ttf" to "https://raw.githubusercontent.com/google/fonts/main/ofl/lato/Lato-Regular.ttf"),
        ),
        FontEntry(
            "Lexend",
            "Lexend",
            files = listOf("Lexend.ttf" to "https://raw.githubusercontent.com/google/fonts/main/ofl/lexend/Lexend%5Bwght%5D.ttf"),
        ),
        FontEntry(
            "Ubuntu",
            "Ubuntu",
            files = listOf("Ubuntu-Regular.ttf" to "https://raw.githubusercontent.com/google/fonts/main/ufl/ubuntu/Ubuntu-Regular.ttf"),
        ),
        FontEntry(
            "JetBrains Mono",
            "JetBrains Mono",
            files = listOf("JetBrainsMono.ttf" to "https://raw.githubusercontent.com/google/fonts/main/ofl/jetbrainsmono/JetBrainsMono%5Bwght%5D.ttf"),
        ),
    )

    fun allFonts(context: Context): List<FontEntry> =
        saninFonts + anymexFonts + customFonts(context)

    fun customFonts(context: Context): List<FontEntry> =
        customDir(context).listFiles()
            ?.filter { it.isFile && it.extension.lowercase() in setOf("ttf", "otf") }
            ?.sortedBy { it.name.lowercase() }
            ?.map { FontEntry(it.nameWithoutExtension, it.nameWithoutExtension, custom = true) }
            ?: emptyList()

    fun isDownloaded(context: Context, entry: FontEntry): Boolean {
        if (entry.resId != null || entry.custom) return true
        return entry.files.all { downloadDir(context, entry.key).resolve(it.first).exists() }
    }

    fun currentAppKey(): String =
        PrefManager.getVal<String>(PrefName.AppFont).ifBlank { "poppins" }

    fun currentSubtitleKey(): String =
        PrefManager.getVal<String>(PrefName.SubtitleFont).ifBlank { "poppins_semi_bold" }

    fun subtitleLabels(context: Context): Array<String> =
        allFonts(context).map { it.label }.toTypedArray()

    fun typefaceFor(context: Context, key: String): Typeface? {
        if (cachedKey == key) return cachedTypeface
        val entry = allFonts(context).firstOrNull { it.key == key }
        val result = entry?.let { typefaceFor(context, it) }
        cachedKey = key
        cachedTypeface = result
        return result
    }

    fun typefaceFor(context: Context, entry: FontEntry): Typeface? = runCatching {
        when {
            entry.key == "system" -> Typeface.DEFAULT
            entry.resId != null -> ResourcesCompat.getFont(context, entry.resId)
            entry.custom -> {
                val file = customDir(context).listFiles()
                    ?.firstOrNull { it.nameWithoutExtension == entry.key }
                file?.let { Typeface.createFromFile(it) }
            }

            else -> {
                val first = entry.files.firstOrNull() ?: return@runCatching null
                val file = downloadDir(context, entry.key).resolve(first.first)
                if (file.exists()) Typeface.createFromFile(file) else null
            }
        }
    }.getOrNull()

    fun invalidate() {
        cachedKey = null
        cachedTypeface = null
        appliedFonts.clear()
        App.currentActivity()?.let { applyToActivity(it) }
    }

    fun applyToActivity(activity: Activity) {
        observeWindow(activity.window)
        val key = currentAppKey()
        val typeface = typefaceFor(activity, key) ?: return
        activity.window.decorView.post {
            applyToView(activity.window.decorView, typeface, key)
        }
    }

    fun observeWindow(window: android.view.Window?) {
        val decor = window?.decorView ?: return
        if (windowObservers.containsKey(decor)) return
        val listener = ViewTreeObserver.OnGlobalLayoutListener {
            val key = currentAppKey()
            val typeface = typefaceFor(decor.context, key) ?: return@OnGlobalLayoutListener
            applyToView(decor, typeface, key)
        }
        decor.viewTreeObserver.addOnGlobalLayoutListener(listener)
        windowObservers[decor] = WeakReference(listener)
    }

    fun stopObserving(window: android.view.Window?) {
        val decor = window?.decorView ?: return
        val listener = windowObservers.remove(decor)?.get() ?: return
        decor.viewTreeObserver.removeOnGlobalLayoutListener(listener)
    }

    fun applyToView(view: View, typeface: Typeface) {
        applyToView(view, typeface, currentAppKey())
    }

    private fun applyToView(view: View, typeface: Typeface, key: String) {
        if (view.tag == "no_font_override") return
        if (view is TextView && view.text?.toString().orEmpty().all { it.code in 0xE000..0xF8FF }.not()) {
            val style = runCatching { view.typeface?.style ?: Typeface.NORMAL }.getOrDefault(Typeface.NORMAL)
            val stamp = AppliedFont(key, style, typeface)
            if (appliedFonts[view] != stamp) {
                appliedFonts[view] = stamp
                view.typeface = runCatching { Typeface.create(typeface, style) }.getOrDefault(typeface)
            }
        }
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) {
                applyToView(view.getChildAt(index), typeface, key)
            }
        }
    }

    fun wireFocus(views: List<View>) {
        views.forEach { view ->
            if (view.id == View.NO_ID) view.id = View.generateViewId()
            FocusEffectUtil.applyFocusListener(view)
        }
        views.forEachIndexed { index, view ->
            view.nextFocusUpId = if (index > 0) views[index - 1].id else view.id
            view.nextFocusDownId = if (index < views.lastIndex) views[index + 1].id else view.id
            view.nextFocusLeftId = view.id
            view.nextFocusRightId = view.id
        }
    }

    suspend fun ensureDownloaded(context: Context, entry: FontEntry): Boolean {
        if (entry.resId != null || entry.custom || isDownloaded(context, entry)) return true
        return withContext(Dispatchers.IO) {
            runCatching {
                val dir = downloadDir(context, entry.key)
                dir.mkdirs()
                entry.files.forEach { (fileName, url) ->
                    val target = dir.resolve(fileName)
                    if (!target.exists()) {
                        val connection = URL(url).openConnection() as HttpURLConnection
                        connection.connectTimeout = 20_000
                        connection.readTimeout = 30_000
                        connection.inputStream.use { input ->
                            target.outputStream().use { output -> input.copyTo(output) }
                        }
                    }
                }
                true
            }.getOrDefault(false)
        }
    }

    suspend fun importFont(context: Context, uri: Uri): String? = withContext(Dispatchers.IO) {
        val display = displayName(context, uri) ?: return@withContext null
        val extension = display.substringAfterLast('.', "").lowercase()
        if (extension !in setOf("ttf", "otf")) return@withContext null
        val baseName = display.substringBeforeLast('.').sanitize().ifBlank {
            "font_${System.currentTimeMillis()}"
        }
        withContext(Dispatchers.Main) { invalidate() }
        runCatching {
            val dir = customDir(context)
            dir.mkdirs()
            var target = dir.resolve("$baseName.$extension")
            var suffix = 2
            while (target.exists()) {
                target = dir.resolve("${baseName}_${suffix++}.$extension")
            }
            val input = context.contentResolver.openInputStream(uri)
                ?: error("Cannot read font file")
            input.use { stream ->
                target.outputStream().use { output -> stream.copyTo(output) }
            }
            target.nameWithoutExtension
        }.getOrNull()
    }

    fun deleteFont(context: Context, entry: FontEntry): Boolean {
        val deleted = runCatching {
            if (entry.custom) {
                customDir(context).listFiles()
                    ?.filter { it.nameWithoutExtension == entry.key }
                    ?.all { it.delete() } ?: false
            } else {
                downloadDir(context, entry.key).deleteRecursively()
            }
        }.getOrDefault(false)
        if (deleted) invalidate()
        if (deleted && currentAppKey() == entry.key) {
            PrefManager.setVal(PrefName.AppFont, "poppins")
        }
        if (deleted && currentSubtitleKey() == entry.key) {
            PrefManager.setVal(PrefName.SubtitleFont, "poppins_semi_bold")
        }
        return deleted
    }

    fun migrateLegacySubtitleFont() {
        if (PrefManager.getVal<String>(PrefName.SubtitleFont, "").isNotBlank()) return
        val legacy = PrefManager.getVal<Int>(PrefName.Font)
        val key = when (legacy) {
            0 -> "poppins_semi_bold"
            1 -> "poppins_bold"
            2 -> "poppins"
            3 -> "poppins_thin"
            4 -> "century_gothic"
            5 -> "levenim_mt"
            6 -> "blocky"
            else -> "poppins_semi_bold"
        }
        PrefManager.setVal(PrefName.SubtitleFont, key)
    }

    private fun displayName(context: Context, uri: Uri): String? {
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (index >= 0 && cursor.moveToFirst()) return cursor.getString(index)
        }
        return uri.lastPathSegment
    }

    private fun String.sanitize(): String = replace(Regex("[^A-Za-z0-9._-]"), "_").trim('_')

    private fun customDir(context: Context): File = File(context.filesDir, "fonts/custom")

    private fun downloadDir(context: Context, key: String): File = File(context.filesDir, "fonts/app/$key")
}
