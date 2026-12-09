package ani.sanin.settings

import android.content.Context
import android.graphics.Color
import android.os.Build
import android.text.TextWatcher
import android.util.TypedValue
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import ani.sanin.R
import ani.sanin.themes.ThemeManager
import ani.sanin.util.FocusEffectUtil
import ani.sanin.util.customAlertDialog
import com.google.android.flexbox.AlignItems
import com.google.android.flexbox.FlexWrap
import com.google.android.flexbox.FlexboxLayout
import com.google.android.flexbox.JustifyContent
import com.google.android.material.color.utilities.Hct
import com.google.android.material.color.utilities.MaterialDynamicColors
import com.google.android.material.color.utilities.SchemeContent
import kotlin.math.roundToInt

object AccentSwatches {
    private const val CUSTOM = -1

    private data class Swatch(val value: Int, val name: String, val color: Int)

    private val presets = listOf(
        Swatch(8, "Monochrome", Color.WHITE),
        Swatch(0, "Sanin", ThemeManager.accentColorToInt(0)),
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
            flexWrap = FlexWrap.WRAP
            justifyContent = JustifyContent.FLEX_START
            alignItems = AlignItems.CENTER
            setPadding(4.dp(context), 4.dp(context), 4.dp(context), 4.dp(context))
        }

        val swatches = presets + Swatch(CUSTOM, "Custom", customColor)
        swatches.forEach { swatch ->
            val isSelected = if (swatch.value == CUSTOM) {
                useCustom
            } else {
                !useCustom && swatch.value == selected
            }
            val color = if (swatch.value == CUSTOM) themeAccent(context, customColor) else swatch.color
            val checkColor = contrastColor(color)

            val circle = ImageButton(context).apply {
                background = android.graphics.drawable.GradientDrawable().apply {
                    shape = android.graphics.drawable.GradientDrawable.OVAL
                    setColor(color)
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
                    if (swatch.value == CUSTOM) {
                        showCustomColorPicker(context, customColor, onCustom)
                    } else if (swatch.value != selected || useCustom) {
                        onSelect(swatch.value)
                    }
                }
                FocusEffectUtil.applyFocusListener(this)
            }
            circles.add(circle)

            val cell = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = android.view.Gravity.CENTER_HORIZONTAL
                layoutParams = FlexboxLayout.LayoutParams(64.dp(context), ViewGroup.LayoutParams.WRAP_CONTENT).apply {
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
        container.addView(row)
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

    private fun showCustomColorPicker(context: Context, initialColor: Int, onCommit: (Int) -> Unit) {
        val primary = themeColor(context, com.google.android.material.R.attr.colorPrimary)
        val hsv = FloatArray(3)
        Color.colorToHSV(initialColor, hsv)
        var hue = hsv[0].roundToInt()
        var saturation = (hsv[1] * 100).roundToInt()
        var darkness = ((1f - hsv[2]) * 100).roundToInt()
        var currentColor = initialColor
        var syncing = false

        fun fullColor(): Int = Color.HSVToColor(floatArrayOf(hue.toFloat(), saturation / 100f, 1f))

        fun computedColor(): Int = Color.HSVToColor(
            floatArrayOf(hue.toFloat(), saturation / 100f, 1f - darkness / 100f),
        )

        fun gradient(colors: IntArray): android.graphics.drawable.GradientDrawable =
            android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,
                colors,
            ).apply { cornerRadius = 6.dp(context).toFloat() }

        val dp = context.resources.displayMetrics.density
        val dialogView = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((20 * dp).toInt(), (12 * dp).toInt(), (20 * dp).toInt(), (8 * dp).toInt())
        }
        val preview = View(context).apply {
            layoutParams = LinearLayout.LayoutParams((64 * dp).toInt(), (64 * dp).toInt()).apply {
                gravity = android.view.Gravity.CENTER
                bottomMargin = (16 * dp).toInt()
            }
            background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL
                setColor(currentColor)
                setStroke((3 * dp).toInt(), Color.argb(80, 255, 255, 255))
            }
        }
        dialogView.addView(preview)

        fun label(text: String): TextView = TextView(context).apply {
            this.text = text
            textSize = 12f
            setTextColor(primary)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = (4 * dp).toInt() }
        }

        fun seekBar(max: Int): SeekBar = SeekBar(context).apply {
            this.max = max
            progressDrawable = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
            isFocusable = true
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = (12 * dp).toInt() }
        }

        val hueLabel = label("Hue: $hue°")
        dialogView.addView(hueLabel)
        val hueBar = seekBar(360).apply { progress = hue }
        dialogView.addView(hueBar)

        val saturationLabel = label("Saturation: $saturation%")
        dialogView.addView(saturationLabel)
        val saturationBar = seekBar(100).apply { progress = saturation }
        dialogView.addView(saturationBar)

        val darknessLabel = label("Darkness: $darkness%")
        dialogView.addView(darknessLabel)
        val darknessBar = seekBar(100).apply { progress = darkness }
        dialogView.addView(darknessBar)

        val hex = EditText(context).apply {
            setText(hexOf(initialColor))
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
            isSingleLine = true
            hint = "#RRGGBB"
            textSize = 14f
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = (4 * dp).toInt() }
            FocusEffectUtil.applyFocusListener(this)
        }
        dialogView.addView(hex)

        fun refreshPreview() {
            (preview.background as? android.graphics.drawable.GradientDrawable)?.setColor(
                themeAccent(context, currentColor),
            )
        }

        fun refreshGradients() {
            val full = fullColor()
            hueBar.background = gradient(
                intArrayOf(
                    Color.RED, Color.YELLOW, Color.GREEN, Color.CYAN, Color.BLUE, Color.MAGENTA, Color.RED,
                ),
            )
            saturationBar.background = gradient(intArrayOf(Color.WHITE, full))
            darknessBar.background = gradient(intArrayOf(full, Color.BLACK))
        }

        fun updateHexFromSliders() {
            syncing = true
            currentColor = computedColor()
            hueLabel.text = "Hue: $hue°"
            saturationLabel.text = "Saturation: $saturation%"
            darknessLabel.text = "Darkness: $darkness%"
            hex.setText(hexOf(currentColor))
            refreshPreview()
            refreshGradients()
            syncing = false
        }

        fun updateSlidersFromHex(color: Int) {
            Color.colorToHSV(color, hsv)
            hue = hsv[0].roundToInt()
            saturation = (hsv[1] * 100).roundToInt()
            darkness = ((1f - hsv[2]) * 100).roundToInt()
            syncing = true
            hueBar.progress = hue
            saturationBar.progress = saturation
            darknessBar.progress = darkness
            hueLabel.text = "Hue: $hue°"
            saturationLabel.text = "Saturation: $saturation%"
            darknessLabel.text = "Darkness: $darkness%"
            syncing = false
            currentColor = color
            refreshPreview()
            refreshGradients()
        }

        fun bindSeekBar(bar: SeekBar, onProgress: (Int) -> Unit) {
            bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    onProgress(progress)
                    if (!syncing) updateHexFromSliders()
                }

                override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
                override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
            })
            bar.setOnKeyListener { _, keyCode, event ->
                if (event.action == KeyEvent.ACTION_DOWN &&
                    (keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT)
                ) {
                    val step = if (bar.max > 100) 5 else 1
                    val delta = if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) step else -step
                    bar.progress = (bar.progress + delta).coerceIn(0, bar.max)
                    true
                } else {
                    false
                }
            }
            FocusEffectUtil.applyFocusListener(bar)
        }

        bindSeekBar(hueBar) { hue = it }
        bindSeekBar(saturationBar) { saturation = it }
        bindSeekBar(darknessBar) { darkness = it }

        hex.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: android.text.Editable?) {
                if (syncing) return
                val color = parseHex(s?.toString().orEmpty())
                if (color == null) {
                    hex.error = "Use #RRGGBB"
                } else {
                    hex.error = null
                    updateSlidersFromHex(color)
                }
            }
        })

        val focusables = listOf(hueBar, saturationBar, darknessBar, hex)
        focusables.forEachIndexed { index, view ->
            if (view.id == View.NO_ID) view.id = View.generateViewId()
            view.nextFocusUpId = if (index > 0) focusables[index - 1].id else View.NO_ID
            view.nextFocusDownId = if (index < focusables.lastIndex) focusables[index + 1].id else View.NO_ID
            view.nextFocusLeftId = view.id
            view.nextFocusRightId = view.id
        }

        refreshGradients()

        context.customAlertDialog()
            .setTitle("Custom Color")
            .setCustomView(dialogView)
            .setPosButton("Apply") {
                val color = parseHex(hex.text.toString()) ?: currentColor
                onCommit(color)
            }
            .setNegButton("Cancel", null)
            .show()
    }

    private fun parseHex(text: String): Int? {
        val raw = text.trim().removePrefix("#")
        if (raw.length != 6 && raw.length != 8) return null
        return try {
            Color.parseColor("#$raw")
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private fun hexOf(color: Int): String {
        val value = color and 0x00FFFFFF
        return "#" + value.toString(16).padStart(6, '0').uppercase()
    }

    private fun themeAccent(context: Context, seed: Int): Int {
        val isDark = (context.resources.configuration.uiMode and
            android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        val contrast = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            (context.getSystemService(Context.UI_MODE_SERVICE) as? android.app.UiModeManager)
                ?.contrast?.toDouble() ?: 0.0
        } else {
            0.0
        }
        val scheme = SchemeContent(Hct.fromInt(seed), isDark, contrast)
        return MaterialDynamicColors().primary().getArgb(scheme)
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
