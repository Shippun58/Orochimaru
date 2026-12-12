package ani.sanin.themes

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.core.content.ContextCompat
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.view.ViewGroup
import androidx.core.graphics.ColorUtils
import ani.sanin.R
import ani.sanin.settings.saving.PrefManager
import ani.sanin.settings.saving.PrefName
import java.util.WeakHashMap

object OledBackgroundManager {

    private data class Applied(
        val originalWindow: Drawable?,
        val effect: Drawable,
        val mode: Int,
        val color: Int,
        val direction: Int,
        val intensity: Float,
        val originalRoot: Drawable?,
    )

    private val applied = WeakHashMap<Activity, Applied>()
    fun isEffectActive(context: Context): Boolean =
        PrefManager.getVal<Int>(PrefName.OledMode) >= 2

    fun isLight(context: Context): Boolean =
        (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) !=
            Configuration.UI_MODE_NIGHT_YES

    fun effectColor(primaryColor: Int, light: Boolean): Int =
        if (light) ColorUtils.blendARGB(primaryColor, Color.WHITE, 0.15f) else primaryColor

    fun solidDrawable(color: Int): Drawable = SolidSurfaceDrawable(color)

    /** The exact same renderer used for previews and the real window background. */
    fun previewDrawable(
        mode: Int,
        primaryColor: Int,
        intensity: Float,
        light: Boolean,
    ): Drawable = when (mode) {
        0, 1 -> SolidSurfaceDrawable(if (light) Color.WHITE else Color.BLACK)
        2 -> GlowSpotsDrawable(effectColor(primaryColor, light), intensity, light)
        3 -> GradientBgDrawable(
            effectColor(primaryColor, light),
            PrefManager.getVal(PrefName.GradientDirection),
            intensity,
            light,
        )
        4 -> VignetteBgDrawable(effectColor(primaryColor, light), intensity, light)
        5 -> SparkleDrawable(effectColor(primaryColor, light), intensity, light)
        else -> SolidSurfaceDrawable(if (light) Color.WHITE else Color.BLACK)
    }

    fun bannerBackdrop(context: Context): Int =
        if (isEffectActive(context)) {
            ContextCompat.getColor(
                context,
                if (isLight(context)) R.color.bg_white else R.color.darkest_Black,
            )
        } else {
            Color.TRANSPARENT
        }

    private val playerActivities = setOf(
        "ExoplayerView",
        "TmdbPlayerActivity",
        "KitsuTrailerPlayerActivity",
        "ReelShortsPlayerActivity",
    )

    fun apply(
        activity: Activity,
        oledMode: Int,
        primaryColor: Int,
        gradientDir: Int = 0,
        intensity: Float = 1f,
    ) {
        if (oledMode < 2 || activity.javaClass.simpleName in playerActivities) {
            remove(activity)
            return
        }

        activity.theme.applyStyle(R.style.ThemeOverlay_Sanin_OledEffect, true)

        val current = applied[activity]
        if (current != null &&
            current.mode == oledMode &&
            current.color == primaryColor &&
            current.direction == gradientDir &&
            current.intensity == intensity &&
            activity.window.decorView.background === current.effect
        ) return

        val light = (activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) !=
            Configuration.UI_MODE_NIGHT_YES
        // In light mode a colour blended toward BLACK reads as a grey dimming
        // layer. Blend toward white instead so the effect stays visible but
        // never darkens the UI.
        val effectColor = if (light) ColorUtils.blendARGB(primaryColor, Color.WHITE, 0.15f) else primaryColor
        val drawable = when (oledMode) {
            2 -> GlowSpotsDrawable(effectColor, intensity, light)
            3 -> GradientBgDrawable(effectColor, gradientDir, intensity, light)
            4 -> VignetteBgDrawable(effectColor, intensity, light)
            5 -> SparkleDrawable(effectColor, intensity, light)
            else -> return
        }
        val originalWindow = activity.window.decorView.background
        val originalRoot = current?.originalRoot ?: clearContentBackground(activity)
        activity.window.setBackgroundDrawable(drawable)
        applied[activity] = Applied(
            originalWindow,
            drawable,
            oledMode,
            primaryColor,
            gradientDir,
            intensity,
            originalRoot,
        )
    }

    fun remove(activity: Activity) {
        val stored = applied.remove(activity) ?: return
        activity.window.setBackgroundDrawable(stored.originalWindow)
        val content = activity.findViewById<ViewGroup>(android.R.id.content)
        val root = content?.getChildAt(0)
        if (root != null && stored.originalRoot != null) root.background = stored.originalRoot
    }

    private fun clearContentBackground(activity: Activity): Drawable? {
        val content = activity.findViewById<ViewGroup>(android.R.id.content) ?: return null
        val root = content.getChildAt(0) ?: return null
        val original = root.background
        if (original != null) root.background = null
        return original
    }

    private class SolidSurfaceDrawable(private val color: Int) : Drawable() {
        override fun draw(canvas: Canvas) {
            canvas.drawColor(color)
        }
        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(cf: ColorFilter?) {}
        override fun getOpacity() = PixelFormat.OPAQUE
    }

    private class SolidBlackDrawable : Drawable() {
        override fun draw(canvas: Canvas) {
            canvas.drawColor(Color.BLACK)
        }
        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(cf: ColorFilter?) {}
        override fun getOpacity() = PixelFormat.OPAQUE
    }

    private class GlowSpotsDrawable(
        private val primaryColor: Int,
        private val intensity: Float,
        private val light: Boolean,
    ) : Drawable() {
        // Rasterize the three gradients once, then blit the cached bitmap.
        // Drawing full-screen radial gradients on every frame is expensive on TVs.
        private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        private val spotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private var cachedBounds: android.graphics.Rect? = null
        private var cachedBitmap: Bitmap? = null
        private val spots = listOf(
            floatArrayOf(0.50f, 0.10f, 0.45f),
            floatArrayOf(0.90f, 0.18f, 0.36f),
            floatArrayOf(0.10f, 0.82f, 0.38f),
        )

        override fun draw(canvas: Canvas) {
            val b = bounds
            val w = b.width()
            val h = b.height()
            if (w <= 0 || h <= 0) return
            if (cachedBitmap == null || cachedBounds != b) {
                cachedBounds = android.graphics.Rect(b)
                cachedBitmap = buildBitmap(w, h)
            }
            canvas.drawBitmap(
                cachedBitmap!!,
                null,
                android.graphics.Rect(0, 0, w, h),
                bitmapPaint,
            )
        }

        private fun buildBitmap(w: Int, h: Int): Bitmap {
            // Gradients are smooth, so half resolution is visually identical
            // and keeps the cache around 2 MB at 1080p instead of 8 MB.
            val scale = 0.5f
            val bw = (w * scale).toInt().coerceAtLeast(1)
            val bh = (h * scale).toInt().coerceAtLeast(1)
            val bitmap = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            canvas.drawColor(if (light) Color.WHITE else Color.BLACK)
            val r = Color.red(primaryColor)
            val g = Color.green(primaryColor)
            val bl = Color.blue(primaryColor)
            for (spot in spots) {
                spotPaint.shader = RadialGradient(
                    spot[0] * bw, spot[1] * bh, spot[2] * minOf(bw, bh),
                    intArrayOf(
                        scaleAlpha(Color.argb(90, r, g, bl)),
                        scaleAlpha(Color.argb(40, r, g, bl)),
                        Color.TRANSPARENT
                    ),
                    floatArrayOf(0f, 0.40f, 1f),
                    Shader.TileMode.CLAMP
                )
                canvas.drawCircle(
                    spot[0] * bw, spot[1] * bh, spot[2] * minOf(bw, bh), spotPaint
                )
            }
            spotPaint.shader = null
            return bitmap
        }

        private fun scaleAlpha(color: Int): Int {
            // Light backgrounds wash out low alphas, so boost them there.
            val boost = if (light) 1.25f else 1f
            val a = (Color.alpha(color) * intensity * boost).toInt().coerceIn(0, 255)
            return Color.argb(a, Color.red(color), Color.green(color), Color.blue(color))
        }

        override fun setAlpha(alpha: Int) { bitmapPaint.alpha = alpha }
        override fun setColorFilter(cf: ColorFilter?) { bitmapPaint.colorFilter = cf }
        override fun getOpacity() = PixelFormat.TRANSLUCENT
    }

    private class GradientBgDrawable(
        private val primaryColor: Int,
        private val direction: Int,
        private val intensity: Float,
        private val light: Boolean,
    ) : Drawable() {
        private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        private val gradientPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private var cachedBounds: android.graphics.Rect? = null
        private var cachedBitmap: Bitmap? = null

        override fun draw(canvas: Canvas) {
            val b = bounds
            val w = b.width()
            val h = b.height()
            if (w <= 0 || h <= 0) return
            if (cachedBitmap == null || cachedBounds != b) {
                cachedBounds = android.graphics.Rect(b)
                cachedBitmap = buildBitmap(w, h)
            }
            canvas.drawBitmap(
                cachedBitmap!!, null, android.graphics.Rect(0, 0, w, h), bitmapPaint
            )
        }

        private fun buildBitmap(w: Int, h: Int): Bitmap {
            val scale = 0.5f
            val bw = (w * scale).toInt().coerceAtLeast(1)
            val bh = (h * scale).toInt().coerceAtLeast(1)
            val bitmap = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            canvas.drawColor(if (light) Color.WHITE else Color.BLACK)
            val r = Color.red(primaryColor)
            val g = Color.green(primaryColor)
            val bl = Color.blue(primaryColor)
            val x0: Float; val y0: Float; val x1: Float; val y1: Float
            when (direction) {
                1 -> { x0 = bw / 2f; y0 = bh.toFloat(); x1 = bw / 2f; y1 = bh * 0.30f }
                2 -> { x0 = 0f; y0 = bh / 2f; x1 = bw * 0.70f; y1 = bh / 2f }
                3 -> { x0 = bw.toFloat(); y0 = bh / 2f; x1 = bw * 0.30f; y1 = bh / 2f }
                else -> { x0 = bw / 2f; y0 = 0f; x1 = bw / 2f; y1 = bh * 0.70f }
            }
            gradientPaint.shader = LinearGradient(
                x0, y0, x1, y1,
                intArrayOf(
                    scaleAlpha(Color.argb(80, r, g, bl)),
                    scaleAlpha(Color.argb(35, r, g, bl)),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0f, 0.40f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawRect(0f, 0f, bw.toFloat(), bh.toFloat(), gradientPaint)
            gradientPaint.shader = null
            return bitmap
        }

        private fun scaleAlpha(color: Int): Int {
            // Light backgrounds wash out low alphas, so boost them there.
            val boost = if (light) 1.25f else 1f
            val a = (Color.alpha(color) * intensity * boost).toInt().coerceIn(0, 255)
            return Color.argb(a, Color.red(color), Color.green(color), Color.blue(color))
        }

        override fun setAlpha(alpha: Int) { bitmapPaint.alpha = alpha }
        override fun setColorFilter(cf: ColorFilter?) { bitmapPaint.colorFilter = cf }
        override fun getOpacity() = PixelFormat.TRANSLUCENT
    }

    private class VignetteBgDrawable(
        private val primaryColor: Int,
        private val intensity: Float,
        private val light: Boolean,
    ) : Drawable() {
        private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        private val vignettePaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private var cachedBounds: android.graphics.Rect? = null
        private var cachedBitmap: Bitmap? = null

        override fun draw(canvas: Canvas) {
            val b = bounds
            val w = b.width()
            val h = b.height()
            if (w <= 0 || h <= 0) return
            if (cachedBitmap == null || cachedBounds != b) {
                cachedBounds = android.graphics.Rect(b)
                cachedBitmap = buildBitmap(w, h)
            }
            canvas.drawBitmap(
                cachedBitmap!!, null, android.graphics.Rect(0, 0, w, h), bitmapPaint
            )
        }

        private fun buildBitmap(w: Int, h: Int): Bitmap {
            val scale = 0.5f
            val bw = (w * scale).toInt().coerceAtLeast(1)
            val bh = (h * scale).toInt().coerceAtLeast(1)
            val bitmap = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            canvas.drawColor(if (light) Color.WHITE else Color.BLACK)
            val r = Color.red(primaryColor)
            val g = Color.green(primaryColor)
            val bl = Color.blue(primaryColor)
            vignettePaint.shader = RadialGradient(
                bw / 2f, bh / 2f, maxOf(bw, bh) * 0.80f,
                intArrayOf(
                    Color.TRANSPARENT,
                    Color.TRANSPARENT,
                    scaleAlpha(Color.argb(45, r, g, bl)),
                    if (light) scaleAlpha(Color.argb(70, r, g, bl))
                    else scaleAlpha(Color.argb(110, 0, 0, 0))
                ),
                floatArrayOf(0f, 0.55f, 0.82f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawRect(0f, 0f, bw.toFloat(), bh.toFloat(), vignettePaint)
            vignettePaint.shader = null
            return bitmap
        }

        private fun scaleAlpha(color: Int): Int {
            // Light backgrounds wash out low alphas, so boost them there.
            val boost = if (light) 1.25f else 1f
            val a = (Color.alpha(color) * intensity * boost).toInt().coerceIn(0, 255)
            return Color.argb(a, Color.red(color), Color.green(color), Color.blue(color))
        }

        override fun setAlpha(alpha: Int) { bitmapPaint.alpha = alpha }
        override fun setColorFilter(cf: ColorFilter?) { bitmapPaint.colorFilter = cf }
        override fun getOpacity() = PixelFormat.TRANSLUCENT
    }

    private class SparkleDrawable(
        private val primaryColor: Int,
        private val intensity: Float,
        private val light: Boolean,
    ) : Drawable() {
        private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        private val starPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private var cachedBounds: android.graphics.Rect? = null
        private var cachedBitmap: Bitmap? = null

        private data class Star(val x: Float, val y: Float, val size: Float, val alpha: Int)

        // Fixed seed: static sky, no animation and no per-frame randomness.
        private val stars = run {
            val random = java.util.Random(20261212L)
            List(110) {
                Star(
                    x = random.nextFloat(),
                    y = random.nextFloat(),
                    size = 0.0012f + random.nextFloat() * 0.0035f,
                    alpha = (70 + random.nextFloat() * 150).toInt(),
                )
            }
        }

        override fun draw(canvas: Canvas) {
            val b = bounds
            val w = b.width()
            val h = b.height()
            if (w <= 0 || h <= 0) return
            if (cachedBitmap == null || cachedBounds != b) {
                cachedBounds = android.graphics.Rect(b)
                cachedBitmap = buildBitmap(w, h)
            }
            canvas.drawBitmap(
                cachedBitmap!!, null, android.graphics.Rect(0, 0, w, h), bitmapPaint
            )
        }

        private fun buildBitmap(w: Int, h: Int): Bitmap {
            val scale = 0.5f
            val bw = (w * scale).toInt().coerceAtLeast(1)
            val bh = (h * scale).toInt().coerceAtLeast(1)
            val bitmap = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            canvas.drawColor(if (light) Color.WHITE else Color.BLACK)
            // Pale stars vanish on white: give them a deeper tone in light mode.
            val starColor = if (light) ColorUtils.blendARGB(primaryColor, Color.BLACK, 0.35f) else primaryColor
            val r = Color.red(starColor)
            val g = Color.green(starColor)
            val bl = Color.blue(starColor)
            val unit = minOf(bw, bh)
            starPaint.style = Paint.Style.STROKE
            for (star in stars) {
                val cx = star.x * bw
                val cy = star.y * bh
                val radius = (star.size * unit).coerceAtLeast(0.7f)
                starPaint.color = starAlpha(Color.argb(star.alpha, r, g, bl))
                starPaint.strokeWidth = (radius * 0.5f).coerceAtLeast(0.6f)
                val arm = radius * 2.2f
                canvas.drawLine(cx - arm, cy, cx + arm, cy, starPaint)
                canvas.drawLine(cx, cy - arm, cx, cy + arm, starPaint)
                starPaint.style = Paint.Style.FILL
                canvas.drawCircle(cx, cy, radius, starPaint)
                starPaint.style = Paint.Style.STROKE
            }
            return bitmap
        }

        private fun starAlpha(color: Int): Int {
            val a = (Color.alpha(color) * intensity).toInt().coerceIn(0, 255)
            return Color.argb(a, Color.red(color), Color.green(color), Color.blue(color))
        }

        override fun setAlpha(alpha: Int) { bitmapPaint.alpha = alpha }
        override fun setColorFilter(cf: ColorFilter?) { bitmapPaint.colorFilter = cf }
        override fun getOpacity() = PixelFormat.TRANSLUCENT
    }
}
