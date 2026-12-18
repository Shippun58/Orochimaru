package ani.sanin.settings

import android.animation.ObjectAnimator
import android.app.AlertDialog
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.view.ViewOutlineProvider
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.util.TypedValue
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.ComposeView
import androidx.core.view.updateLayoutParams
import androidx.lifecycle.lifecycleScope
import ani.sanin.R
import ani.sanin.databinding.ActivitySettingsSubscreenBinding
import ani.sanin.getThemeColor
import ani.sanin.initActivity
import ani.sanin.isTvDevice
import ani.sanin.navBarHeight
import ani.sanin.restartApp
import ani.sanin.snackString
import ani.sanin.settings.saving.PrefManager
import ani.sanin.settings.saving.PrefName
import ani.sanin.statusBarHeight
import ani.sanin.themes.OledBackgroundManager
import ani.sanin.themes.ThemeManager
import ani.sanin.ui.components.ThemeModePill
import ani.sanin.util.FocusEffectUtil
import ani.sanin.util.RailFocusUtil
import ani.sanin.util.Logger
import ani.sanin.util.customAlertDialog
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.slider.Slider
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SettingsAppearanceActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySettingsSubscreenBinding

    private fun snappedSliderValue(raw: Float): Float =
        ((raw / 5f).roundToInt() * 5f).coerceIn(0f, 100f)

    private val fontPicker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@registerForActivityResult
        lifecycleScope.launch {
            val name = withContext(Dispatchers.IO) {
                FontManager.importFont(this@SettingsAppearanceActivity, uri)
            }
            if (name != null) {
                snackString("Font loaded. Open App Font to select it.")
                rebuildSubscreen()
            } else {
                snackString("Failed to import font")
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        themeOledExpanded = PrefManager.getVal(PrefName.ThemeOledExpanded)
        if (savedInstanceState != null) {
            themeOledExpanded = savedInstanceState.getBoolean("themeOledExpanded", themeOledExpanded)
        }
        ThemeManager(this).applyTheme()
        initActivity(this)
        binding = ActivitySettingsSubscreenBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.subscreenContainer.updateLayoutParams<ViewGroup.MarginLayoutParams> {
            topMargin = statusBarHeight
            bottomMargin = navBarHeight
        }
        binding.subscreenBack.setOnClickListener { onBackPressedDispatcher.onBackPressed() }
        binding.subscreenTitle.text = "Appearance"
        binding.subscreenSubtitle.text = "Colors, cards, blur & glass"
        binding.subscreenIcon.setImageResource(R.drawable.ic_set_theme)

        buildSections = {
            SubscreenBuilder.build(this, binding.subscreenContent, emptyList())
            addThemeAndOledSection(binding.subscreenContent)
            addHomeScreenSection(binding.subscreenContent)

        val uiScaleValues = floatArrayOf(0.55f, 0.65f, 0.75f, 0.85f, 1f, 1.15f, 1.25f)
        val uiScaleLabels = arrayOf("0.55x", "0.65x", "0.75x", "0.85x", "1.0x Default", "1.15x", "1.25x")
        val uiScaleDefaultIndex = uiScaleValues.indexOfFirst { it == 1f }.coerceAtLeast(0)

        SubscreenBuilder.build(this, binding.subscreenContent, listOf(
            SubscreenBuilder.Section(
                "Card Design", R.drawable.ic_set_cards,
                entries = listOf(
                    SubscreenBuilder.Entry(
                        title = "Scale",
                        desc = "How big cards appear",
                        choice = floatChoice(
                            "Scale", arrayOf("Tiny (1×)", "Small (1.25×)", "Default (1.5×)", "Big (1.75×)", "Large (2×)", "XL (2.25×)", "XXL (2.5×)"),
                            floatArrayOf(1.0f, 1.25f, 1.5f, 1.75f, 2.0f, 2.25f, 2.5f),
                            PrefManager.getVal<Float>(PrefName.CardSize),
                        ) { PrefManager.setVal(PrefName.CardSize, it); restartApp() },
                    ),
                    SubscreenBuilder.Entry(
                        title = "Shape",
                        desc = "Rounded or compact",
                        choice = SubscreenBuilder.Choice(
                            title = "Shape", options = arrayOf("Rounded", "Compact"),
                            currentIndex = PrefManager.getVal<Int>(PrefName.CardStyle).coerceAtMost(1),
                        ) { idx -> PrefManager.setVal(PrefName.CardStyle, idx); restartApp() },
                    ),
                    SubscreenBuilder.Entry(
                        title = "Orientation",
                        desc = "Landscape or portrait cards",
                        choice = SubscreenBuilder.Choice(
                            title = "Orientation", options = arrayOf("Landscape", "Portrait"),
                            currentIndex = PrefManager.getVal<Int>(PrefName.CardOrientation),
                        ) { idx -> PrefManager.setVal(PrefName.CardOrientation, idx); restartApp() },
                    ),
                    SubscreenBuilder.Entry(
                        title = "Title Placement",
                        desc = "Where the card title sits",
                        onClick = { ctx -> showTitlePlacementDialog() },
                    ),
                    SubscreenBuilder.Entry(
                        title = "Card Metadata",
                        desc = "Rating, airing & info badges on cards",
                        onClick = { ctx -> showCardMetadataDialog() },
                    ),
                    SubscreenBuilder.Entry(
                        title = "Corner Radius",
                        desc = "Roundness of standard cards",
                        choice = intChoice(
                            "Corner Radius",
                            arrayOf("Sharp (0)", "Slight (20)", "Soft (40)", "Standard (50)", "Round (60)", "Very Round (80)", "Pill (100)"),
                            intArrayOf(0, 20, 40, 50, 60, 80, 100),
                            PrefManager.getVal<Int>(PrefName.StandardCardRoundness),
                        ) { PrefManager.setVal(PrefName.StandardCardRoundness, it); restartApp() },
                    ),
                    SubscreenBuilder.Entry(
                        title = "Continue-Watch Radius",
                        desc = "Roundness of the continue card",
                        choice = intChoice(
                            "Continue-Watch Radius",
                            arrayOf("Sharp (0)", "Slight (20)", "Soft (40)", "Standard (50)", "Round (60)", "Very Round (80)", "Pill (100)"),
                            intArrayOf(0, 20, 40, 50, 60, 80, 100),
                            PrefManager.getVal<Int>(PrefName.ContinueWatchingCardRoundness),
                        ) { PrefManager.setVal(PrefName.ContinueWatchingCardRoundness, it); restartApp() },
                    ),
                    SubscreenBuilder.Entry(
                        title = "Hide Notification Dot",
                        desc = "Remove the red badge on bell icon",
                        switch = !PrefManager.getVal<Boolean>(PrefName.ShowNotificationRedDot) to {
                            PrefManager.setVal(PrefName.ShowNotificationRedDot, !it)
                        },
                    ),
                ),
            ),

            SubscreenBuilder.Section(
                "Banner & Blur", R.drawable.ic_set_blur,
                entries = listOf(
                    SubscreenBuilder.Entry(
                        title = "Blur Banners",
                        desc = "Apply blur to home banners",
                        switch = PrefManager.getVal<Boolean>(PrefName.BlurBanners) to {
                            PrefManager.setVal(PrefName.BlurBanners, it)
                            rebuildSubscreen()
                        },
                    ),
                    SubscreenBuilder.Entry(
                        title = "Show Media Banner",
                        desc = "Load banner art behind the info, watch & comment tabs",
                        switch = PrefManager.getVal<Boolean>(PrefName.ShowMediaBanner) to {
                            PrefManager.setVal(PrefName.ShowMediaBanner, it)
                            rebuildSubscreen()
                        },
                    ),
                    SubscreenBuilder.Entry(
                        title = "Banner Transparency",
                        desc = "How much banner art shows through. 0% hides it behind a flat surface, 100% shows the art fully.",
                        slider = SubscreenBuilder.SliderOption(
                            value = PrefManager.getVal<Float>(PrefName.BannerTransparency) * 100f,
                            valueFrom = 0f, valueTo = 100f, step = 1f,
                            suffix = "%"
                        ) { PrefManager.setVal(PrefName.BannerTransparency, it / 100f) },
                        isEnabled = PrefManager.getVal<Boolean>(PrefName.ShowMediaBanner),
                    ),
                    SubscreenBuilder.Entry(
                        title = "Banner Type",
                        desc = "Pick how your carousel banner looks.",
                        choice = SubscreenBuilder.Choice(
                            title = "Banner Type",
                            options = arrayOf("Compact", "Classic"),
                            currentIndex = PrefManager.getVal<Int>(PrefName.BannerType)
                                .coerceIn(0, 1),
                        ) { idx -> PrefManager.setVal(PrefName.BannerType, idx) },
                    ),
                    SubscreenBuilder.Entry(
                        title = "Blur Strength",
                        desc = "How strong the blur looks. 0 leaves the art sharp.",
                        slider = SubscreenBuilder.SliderOption(
                            value = PrefManager.getVal<Float>(PrefName.BlurStrength),
                            valueFrom = 0f, valueTo = 25f, step = 1f,
                        ) { PrefManager.setVal(PrefName.BlurStrength, it) },
                        isEnabled = PrefManager.getVal<Boolean>(PrefName.BlurBanners),
                    ),
                ),
            ),

            SubscreenBuilder.Section(
                "Glass Layers", R.drawable.ic_set_glass,
                entries = listOf(
                    SubscreenBuilder.Entry(
                        title = "Enable Glass",
                        desc = "Master toggle for glassmorphism",
                        switch = PrefManager.getVal<Boolean>(PrefName.GlassEffectEnabled) to {
                            PrefManager.setVal(PrefName.GlassEffectEnabled, it); rebuildSubscreen()
                        },
                    ),
                    SubscreenBuilder.Entry(title = "Nav Pills", switch = glassSwitch(PrefName.GlassEffectNavPills), isEnabled = PrefManager.getVal<Boolean>(PrefName.GlassEffectEnabled)),
                    SubscreenBuilder.Entry(title = "Side Rail", switch = glassSwitch(PrefName.GlassEffectSideRail), isEnabled = PrefManager.getVal<Boolean>(PrefName.GlassEffectEnabled)),
                    SubscreenBuilder.Entry(title = "Server Sheet", switch = glassSwitch(PrefName.GlassEffectServerSheet), isEnabled = PrefManager.getVal<Boolean>(PrefName.GlassEffectEnabled)),
                    SubscreenBuilder.Entry(title = "List Editor", switch = glassSwitch(PrefName.GlassEffectListEditor), isEnabled = PrefManager.getVal<Boolean>(PrefName.GlassEffectEnabled)),
                    SubscreenBuilder.Entry(title = "Source Picker", switch = glassSwitch(PrefName.GlassEffectSourceSelector), isEnabled = PrefManager.getVal<Boolean>(PrefName.GlassEffectEnabled)),
                    SubscreenBuilder.Entry(title = "Episode Drawer", switch = glassSwitch(PrefName.GlassEffectEpisodeDrawer), isEnabled = PrefManager.getVal<Boolean>(PrefName.GlassEffectEnabled)),
                    SubscreenBuilder.Entry(title = "Subtitle Sync", switch = glassSwitch(PrefName.GlassEffectSubtitleSync), isEnabled = PrefManager.getVal<Boolean>(PrefName.GlassEffectEnabled)),
                    SubscreenBuilder.Entry(title = "Keyboard", switch = glassSwitch(PrefName.GlassEffectKeyboard), isEnabled = PrefManager.getVal<Boolean>(PrefName.GlassEffectEnabled)),
                ),
            ),

            SubscreenBuilder.Section(
                "Glass Tuning", R.drawable.ic_set_glass,
                entries = listOf(
                    SubscreenBuilder.Entry(
                        title = "Blur Amount", desc = "How blurry the glass is", isEnabled = PrefManager.getVal<Boolean>(PrefName.GlassEffectEnabled),
                        choice = floatChoice("Blur Amount",
                            arrayOf("5", "10", "15", "20", "25", "30", "40", "50", "60", "80"),
                            floatArrayOf(5f, 10f, 15f, 20f, 25f, 30f, 40f, 50f, 60f, 80f),
                            PrefManager.getVal<Float>(PrefName.GlassEffectBlurRadius),
                        ) { PrefManager.setVal(PrefName.GlassEffectBlurRadius, it) },
                    ),
                    SubscreenBuilder.Entry(
                        title = "Tint Strength", isEnabled = PrefManager.getVal<Boolean>(PrefName.GlassEffectEnabled), desc = "Color overlay opacity",
                        choice = floatChoice("Tint Strength",
                            arrayOf("10%", "20%", "30%", "40%", "50%", "60%", "70%", "80%", "90%", "Full"),
                            floatArrayOf(0.1f, 0.2f, 0.3f, 0.4f, 0.5f, 0.6f, 0.7f, 0.8f, 0.9f, 1.0f),
                            PrefManager.getVal<Float>(PrefName.GlassEffectTintOpacity),
                        ) { PrefManager.setVal(PrefName.GlassEffectTintOpacity, it) },
                    ),
                    SubscreenBuilder.Entry(
                        title = "Color Pop", isEnabled = PrefManager.getVal<Boolean>(PrefName.GlassEffectEnabled), desc = "Vibrancy boost",
                        choice = floatChoice("Color Pop",
                            arrayOf("Flat", "Subtle", "Soft", "Normal", "Bright", "Vivid", "Punchy", "Intense"),
                            floatArrayOf(0.1f, 0.3f, 0.5f, 0.7f, 1.0f, 1.25f, 1.5f, 2.0f),
                            PrefManager.getVal<Float>(PrefName.GlassEffectVibrancy),
                        ) { PrefManager.setVal(PrefName.GlassEffectVibrancy, it) },
                    ),
                    SubscreenBuilder.Entry(
                        title = "Refraction Height", isEnabled = PrefManager.getVal<Boolean>(PrefName.GlassEffectEnabled), choice = floatChoice("Refraction Height",
                            arrayOf("Off", "Low", "Medium", "High", "Max"),
                            floatArrayOf(0f, 0.25f, 0.5f, 0.75f, 1.0f),
                            PrefManager.getVal<Float>(PrefName.GlassEffectRefractionHeight),
                        ) { PrefManager.setVal(PrefName.GlassEffectRefractionHeight, it) },
                    ),
                    SubscreenBuilder.Entry(
                        title = "Refraction Amount", isEnabled = PrefManager.getVal<Boolean>(PrefName.GlassEffectEnabled), choice = floatChoice("Refraction Amount",
                            arrayOf("Off", "Low", "Medium", "High", "Max"),
                            floatArrayOf(0f, 0.25f, 0.5f, 0.75f, 1.0f),
                            PrefManager.getVal<Float>(PrefName.GlassEffectRefractionAmount),
                        ) { PrefManager.setVal(PrefName.GlassEffectRefractionAmount, it) },
                    ),
                    SubscreenBuilder.Entry(
                        title = "Fringe Effect", isEnabled = PrefManager.getVal<Boolean>(PrefName.GlassEffectEnabled), desc = "Chromatic aberration at edges",
                        choice = floatChoice("Fringe Effect",
                            arrayOf("Off", "Low", "Medium", "High", "Max"),
                            floatArrayOf(0f, 0.25f, 0.5f, 0.75f, 1.0f),
                            PrefManager.getVal<Float>(PrefName.GlassEffectChromaticAberration),
                        ) { PrefManager.setVal(PrefName.GlassEffectChromaticAberration, it) },
                    ),
                    SubscreenBuilder.Entry(
                        title = "3D Depth", isEnabled = PrefManager.getVal<Boolean>(PrefName.GlassEffectEnabled), desc = "Parallax depth on glass",
                        switch = PrefManager.getVal<Boolean>(PrefName.GlassEffectDepth) to {
                            PrefManager.setVal(PrefName.GlassEffectDepth, it)
                        },
                    ),
                    SubscreenBuilder.Entry(
                        title = "Surface Tint", isEnabled = PrefManager.getVal<Boolean>(PrefName.GlassEffectEnabled), desc = "Color overlay on glass",
                        iconRes = R.drawable.ic_set_theme,
                        onClick = { showColorGrid("Surface Tint", PrefName.GlassEffectSurfaceTint) },
                    ),
                    SubscreenBuilder.Entry(
                        title = "Text on Glass", desc = "Text color over glass", isEnabled = PrefManager.getVal<Boolean>(PrefName.GlassEffectEnabled),
                        iconRes = R.drawable.ic_set_theme,
                        onClick = { showColorGrid("Text on Glass", PrefName.GlassEffectTextColor) },
                    ),
                ),
            ),

            SubscreenBuilder.Section(
                "Navigation Pills", R.drawable.ic_nav_pills_24,
                entries = listOf(
                    SubscreenBuilder.Entry(
                        title = "Pill Height", desc = "Button height",
                        choice = intChoice("Pill Height",
                            arrayOf("36dp", "42dp", "48dp", "52dp", "58dp", "64dp", "72dp"),
                            intArrayOf(36, 42, 48, 52, 58, 64, 72),
                            PrefManager.getVal<Int>(PrefName.NavPillHeight).coerceIn(36, 72),
                        ) { PrefManager.setVal(PrefName.NavPillHeight, it) },
                    ),
                    SubscreenBuilder.Entry(
                        title = "Icon Size", desc = "Size of icons inside pills",
                        choice = intChoice("Icon Size",
                            arrayOf("Tiny (12dp)", "Small (16dp)", "Medium (20dp)", "Default (23dp)", "Large (28dp)"),
                            intArrayOf(12, 16, 20, 23, 28),
                            PrefManager.getVal<Int>(PrefName.NavPillIconSize).coerceIn(8, 28),
                        ) { PrefManager.setVal(PrefName.NavPillIconSize, it) },
                    ),
                    SubscreenBuilder.Entry(
                        title = "Corner Round", desc = "How round the pill corners are",
                        choice = intChoice("Corner Round",
                            arrayOf("Square (0)", "Slight (6)", "Soft (12)", "Default (18)", "Round (24)", "Very Round (32)", "Full Pill (48)"),
                            intArrayOf(0, 6, 12, 18, 24, 32, 48),
                            PrefManager.getVal<Int>(PrefName.NavPillCornerRadius).coerceIn(0, 48),
                        ) { PrefManager.setVal(PrefName.NavPillCornerRadius, it) },
                    ),
                    SubscreenBuilder.Entry(
                        title = "Icon Tint", desc = "Color of the navigation pill icons",
                        iconRes = R.drawable.ic_set_theme,
                        onClick = { showColorGrid("Icon Tint", PrefName.NavPillIconColor) },
                    ),
                    SubscreenBuilder.Entry(
                        title = "Show Icon Labels", desc = "Show the text next to the selected pill",
                        switch = PrefManager.getVal<Boolean>(PrefName.NavPillShowLabel) to {
                            PrefManager.setVal(PrefName.NavPillShowLabel, it)
                        },
                    ),
                    SubscreenBuilder.Entry(
                        title = "Shrink Pill On Scroll", desc = "Collapse the rail to fewer icons while scrolling",
                        switch = PrefManager.getVal<Boolean>(PrefName.NavPillShrinkOnScroll) to {
                            PrefManager.setVal(PrefName.NavPillShrinkOnScroll, it)
                        },
                    ),

                ),
            ),
            SubscreenBuilder.Section(
                "Interface", R.drawable.ic_set_theme,
                entries = listOf(
                    SubscreenBuilder.Entry(
                        title = "App Font",
                        desc = FontManager.allFonts(this).firstOrNull { it.key == FontManager.currentAppKey() }?.label
                            ?: "Sanin (Poppins)",
                        iconRes = R.drawable.ic_set_theme,
                        onClick = { showAppFontDialog() },
                    ),
                    SubscreenBuilder.Entry(
                        title = "Import Custom Font",
                        desc = "Load a .ttf or .otf font into the library",
                        iconRes = R.drawable.ic_set_theme,
                        onClick = { fontPicker.launch("*/*") },
                    ),
                    SubscreenBuilder.Entry(
                        title = "UI Scale",
                        desc = "Resize all interface elements",
                        iconRes = R.drawable.ic_set_theme,
                        choice = SubscreenBuilder.Choice(
                            title = "UI Scale",
                            options = uiScaleLabels,
                            currentIndex = uiScaleValues.indexOfFirst {
                                it == PrefManager.getVal<Float>(PrefName.UIScale)
                            }.takeIf { it >= 0 } ?: uiScaleDefaultIndex,
                        ) { idx -> PrefManager.setVal(PrefName.UIScale, uiScaleValues[idx]) },
                    ),
                    SubscreenBuilder.Entry(
                        title = "Use Clearlogo in Posters",
                        desc = "Show the series logo on banners & cards instead of text titles",
                        switch = PrefManager.getVal<Boolean>(PrefName.UseClearlogoInPosters) to {
                            PrefManager.setVal(PrefName.UseClearlogoInPosters, it)
                        },
                    ),
                ),
            ),
        ), clear = false, onFocusChainChanged = { applyAppearanceFocusChain() })
            applyAppearanceFocusChain()
        }
        buildSections?.invoke()
        themeOledHeader?.post {
            if (binding.root.findFocus() == null) themeOledHeader?.requestFocus()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("themeOledExpanded", themeOledExpanded)
        super.onSaveInstanceState(outState)
    }

    private fun showAppFontDialog() {
        val scroll = ScrollView(this).apply {
            setPadding(16, 8, 16, 8)
            isFocusable = false
        }
        val list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        val focusables = mutableListOf<View>()
        val current = FontManager.currentAppKey()
        val primary = TypedValue().also {
            theme.resolveAttribute(com.google.android.material.R.attr.colorPrimary, it, true)
        }.data

        FontManager.allFonts(this).forEach { entry ->
            val downloaded = FontManager.isDownloaded(this, entry)
            val selected = entry.key == current
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                isFocusable = true
                setPadding(16, 14, 16, 14)
                setOnClickListener {
                    if (downloaded) {
                        PrefManager.setVal(PrefName.AppFont, entry.key)
                        FontManager.invalidate()
                        FontManager.applyToActivity(this@SettingsAppearanceActivity)
                        snackString("App font: ${entry.label}")
                        rebuildSubscreen()
                    } else {
                        lifecycleScope.launch {
                            snackString("Downloading ${entry.label}...")
                            val ok = withContext(Dispatchers.IO) {
                                FontManager.ensureDownloaded(this@SettingsAppearanceActivity, entry)
                            }
                            if (ok) {
                                PrefManager.setVal(PrefName.AppFont, entry.key)
                                FontManager.applyToActivity(this@SettingsAppearanceActivity)
                                withContext(Dispatchers.Main) {
                                    snackString("App font: ${entry.label}")
                                    rebuildSubscreen()
                                }
                            } else {
                                withContext(Dispatchers.Main) { snackString("Failed to download ${entry.label}") }
                            }
                        }
                    }
                }
            }
            focusables.add(row)

            val texts = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            texts.addView(TextView(this).apply {
                text = entry.label
                textSize = 15f
                setTextColor(primary)
                typeface = FontManager.typefaceFor(this@SettingsAppearanceActivity, entry)
            })
            texts.addView(TextView(this).apply {
                text = when {
                    selected -> "Selected"
                    !downloaded -> "Tap to download"
                    entry.custom -> "Custom font • long-press to remove"
                    entry.files.isNotEmpty() -> "Downloaded • long-press to remove"
                    else -> "Built-in"
                }
                textSize = 11f
                alpha = 0.65f
            })
            row.addView(texts)

            if (selected) {
                row.addView(ImageView(this).apply {
                    setImageResource(R.drawable.ic_check)
                    setColorFilter(primary)
                })
            }
            if (entry.custom || entry.files.isNotEmpty()) {
                row.setOnLongClickListener {
                    customAlertDialog().apply {
                        setTitle("Remove Font")
                        setMessage("Remove ${entry.label} from the font library?")
                        setPosButton("Remove") {
                            FontManager.deleteFont(this@SettingsAppearanceActivity, entry)
                            snackString("Removed ${entry.label}")
                            rebuildSubscreen()
                        }
                        setNegButton("Cancel", null)
                        show()
                    }
                    true
                }
            }
            list.addView(row)
        }

        FontManager.wireFocus(focusables)
        scroll.addView(list)
        customAlertDialog()
            .setTitle("App Font")
            .setCustomView(scroll)
            .setPosButton("Close", null)
            .show()
    }

    private var accentCircles: List<View> = emptyList()
    private var themeOledExpanded = false
    private var themeOledHeader: View? = null
    private var themePillView: View? = null
    private val oledCardTag = "oled_card".hashCode()
    private var oledSlider: Slider? = null

    private fun applyAppearanceFocusChain() {
        val focusables = mutableListOf<View>()
        collectAppearanceFocusables(binding.root, focusables)
        focusables.forEach { it.id = View.generateViewId() }

        val circleIds = accentCircles.map { it.id }.toSet()
        val firstCircle = focusables.indexOfFirst { it.id in circleIds }
        val lastCircle = focusables.indexOfLast { it.id in circleIds }
        val hasCircles = firstCircle >= 0 && lastCircle >= firstCircle
        val before = if (hasCircles) focusables.getOrNull(firstCircle - 1) else null
        val after = if (hasCircles) focusables.getOrNull(lastCircle + 1) else null

        focusables.forEachIndexed { index, view ->
            if (hasCircles && index in firstCircle..lastCircle) {
                view.nextFocusLeftId = if (index > firstCircle) focusables[index - 1].id else View.NO_ID
                view.nextFocusRightId = if (index < lastCircle) focusables[index + 1].id else View.NO_ID
                view.nextFocusUpId = before?.id ?: View.NO_ID
                view.nextFocusDownId = after?.id ?: View.NO_ID
            } else {
                view.nextFocusUpId = if (index > 0) focusables[index - 1].id else View.NO_ID
                view.nextFocusDownId =
                    if (index < focusables.lastIndex) focusables[index + 1].id else View.NO_ID
            }
        }
        if (hasCircles) {
            before?.nextFocusDownId = focusables[firstCircle].id
            after?.nextFocusUpId = focusables[lastCircle].id
        }
        val pillId = themePillView?.id ?: View.NO_ID
        val firstAccentId = accentCircles.firstOrNull()?.id ?: View.NO_ID
        val firstOledId = focusables.firstOrNull { it.getTag(oledCardTag) == true }?.id ?: View.NO_ID
        if (pillId != View.NO_ID) {
            themePillView?.nextFocusUpId = themeOledHeader?.id ?: View.NO_ID
            themePillView?.nextFocusDownId = firstAccentId
        }
        accentCircles.forEach { circle ->
            if (pillId != View.NO_ID) circle.nextFocusUpId = pillId
            if (firstOledId != View.NO_ID) circle.nextFocusDownId = firstOledId
        }
        val currentAccentUp = accentCircles.lastOrNull()?.id ?: View.NO_ID
        val currentSliderDown = oledSlider?.id ?: View.NO_ID
        focusables.filter { it.getTag(oledCardTag) == true }.forEach { card ->
            if (currentAccentUp != View.NO_ID) card.nextFocusUpId = currentAccentUp
            if (currentSliderDown != View.NO_ID) card.nextFocusDownId = currentSliderDown
        }

        val diagnostics = buildString {
            appendLine(
                "AppearanceFocus: focusables=${focusables.size} circles=$firstCircle..$lastCircle " +
                    "before=${before?.javaClass?.simpleName} after=${after?.javaClass?.simpleName}"
            )
            accentCircles.forEach {
                appendLine(
                    "AppearanceFocus: circle id=${it.id} U=${it.nextFocusUpId} " +
                        "D=${it.nextFocusDownId} L=${it.nextFocusLeftId} R=${it.nextFocusRightId}"
                )
            }
            focusables.forEachIndexed { index, view ->
                appendLine(
                    "AppearanceFocus: [$index] ${view.javaClass.simpleName} id=${view.id} " +
                        "U=${view.nextFocusUpId} D=${view.nextFocusDownId} " +
                        "L=${view.nextFocusLeftId} R=${view.nextFocusRightId}"
                )
            }
        }
        Logger.recordFocusSnapshot(diagnostics)
        Logger.log(diagnostics)
        android.util.Log.d("AppearanceFocus", diagnostics)
    }

    private fun collectAppearanceFocusables(view: View, output: MutableList<View>) {
        if (view.visibility != View.VISIBLE || !view.isEnabled) return
        if (view.javaClass.simpleName == "AndroidComposeView") {
            view.isFocusable = false
            return
        }
        if (view is HorizontalScrollView) view.isFocusable = false
        if (view is MaterialSwitch) {
            view.isFocusable = isTvDevice(this)
            if (view.isFocusable) output.add(view)
            return
        }
        if (view is Slider) {
            view.isFocusable = isTvDevice(this)
        }
        if (view.isFocusable) output.add(view)
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) {
                collectAppearanceFocusables(view.getChildAt(index), output)
            }
        }
    }

    private var buildSections: (() -> Unit)? = null

    private fun rebuildSubscreen() {
        buildSections?.invoke()
        themeOledHeader?.post {
            if (binding.root.findFocus() == null) themeOledHeader?.requestFocus()
        }
    }

    private fun glassSwitch(pref: PrefName): Pair<Boolean, (Boolean) -> Unit> =
        PrefManager.getVal<Boolean>(pref) to { v: Boolean -> PrefManager.setVal(pref, v) }

    private val homeSectionTitles = arrayOf(
        "Continue Watching", "Favorite", "Planned", "Missed Sequels", "Recommended"
    )
    private val homeSectionDescs = arrayOf(
        "Resume where you left off",
        "Your favourite anime",
        "What you plan to watch next",
        "Sequels you haven't caught up on",
        "Picks based on your taste",
    )

    private fun homeOrderList(): MutableList<Int> =
        PrefManager.getVal<List<Int>>(PrefName.HomeLayoutOrder).toMutableList().apply {
            val valid = filter { it in homeSectionTitles.indices }.distinct()
            clear(); addAll(valid)
            addAll(homeSectionTitles.indices.filterNot { it in valid })
        }

    private fun homeVisibilityList(): MutableList<Boolean> =
        PrefManager.getVal<List<Boolean>>(PrefName.HomeLayout).toMutableList().apply {
            while (size < homeSectionTitles.size) add(true)
            if (size > homeSectionTitles.size) subList(homeSectionTitles.size, size).clear()
        }

    private fun showBannerStyleDialog() {
        customAlertDialog().apply {
            setTitle("Banner Style")
            singleChoiceItems(
                arrayOf(
                    getString(R.string.home_banner_carousel),
                    getString(R.string.home_banner_profile),
                    getString(R.string.home_banner_navigating),
                    getString(R.string.home_banner_off),
                ),
                PrefManager.getVal<Int>(PrefName.HomeBannerMode),
            ) { idx -> PrefManager.setVal(PrefName.HomeBannerMode, idx) }
            show()
        }
    }

    private fun addHomeScreenSection(container: LinearLayout) {
        val inflater = layoutInflater
        val sectionView = inflater.inflate(R.layout.item_settings_section, container, false)
        val header = sectionView.findViewById<LinearLayout>(R.id.sectionHeader)
        val icon = sectionView.findViewById<ImageView>(R.id.sectionIcon)
        val title = sectionView.findViewById<TextView>(R.id.sectionTitle)
        val desc = sectionView.findViewById<TextView>(R.id.sectionDesc)
        val chevron = sectionView.findViewById<ImageView>(R.id.sectionChevron)
        val items = sectionView.findViewById<LinearLayout>(R.id.sectionItems)

        icon.setImageResource(R.drawable.ic_set_home)
        title.text = "Home Screen"
        desc.text = "Banner style & feed sections"
        desc.visibility = View.VISIBLE

        val bannerRow = inflater.inflate(R.layout.item_settings_section_entry, items, false)
        bannerRow.findViewById<ImageView>(R.id.entryIcon).setImageResource(R.drawable.ic_set_home)
        bannerRow.findViewById<TextView>(R.id.entryTitle).text = "Banner Style"
        bannerRow.findViewById<TextView>(R.id.entryDesc).apply {
            text = "How the home banner behaves"
            visibility = View.VISIBLE
        }
        FocusEffectUtil.applyFocusListener(bannerRow)
        bannerRow.setOnClickListener { showBannerStyleDialog() }
        items.addView(bannerRow)

        val sectionsRow = inflater.inflate(R.layout.item_settings_section_entry, items, false)
        sectionsRow.findViewById<ImageView>(R.id.entryIcon).setImageResource(R.drawable.ic_set_cards)
        sectionsRow.findViewById<TextView>(R.id.entryTitle).text = "Home Sections"
        sectionsRow.findViewById<TextView>(R.id.entryDesc).apply {
            text = "Choose, reorder & hide sections by mode"
            visibility = View.VISIBLE
        }
        FocusEffectUtil.applyFocusListener(sectionsRow)
        sectionsRow.setOnClickListener {
            startActivity(android.content.Intent(this, HomeSectionsActivity::class.java))
        }
        items.addView(sectionsRow)

        var expanded = false
        fun toggleSection() {
            expanded = !expanded
            ObjectAnimator.ofFloat(
                chevron, "rotation",
                if (expanded) 0f else 180f,
                if (expanded) 180f else 0f
            ).apply { duration = if (AnimUtils.enabled(PrefName.XpandableAnimations)) 250 else 0; start() }
            if (expanded) AnimUtils.rollExpand(items) else AnimUtils.rollCollapse(items)
            applyAppearanceFocusChain()
        }
        header.setOnClickListener { toggleSection() }
        FocusEffectUtil.applyFocusListener(header)
        chevron.rotation = 0f
        items.visibility = View.GONE

        container.addView(sectionView)
    }

    private fun showOledBackgroundDialog() {
        val initialMode = PrefManager.getVal<Int>(PrefName.OledMode)
        val view = layoutInflater.inflate(R.layout.dialog_oled_background, null)

        val group = view.findViewById<RadioGroup>(R.id.oledModeGroup)
        val buttons = listOf(
            view.findViewById<RadioButton>(R.id.oledModeOff),
            view.findViewById<RadioButton>(R.id.oledModeAmoled),
            view.findViewById<RadioButton>(R.id.oledModeGlow),
            view.findViewById<RadioButton>(R.id.oledModeGradient),
            view.findViewById<RadioButton>(R.id.oledModeVignette),
            view.findViewById<RadioButton>(R.id.oledModeSparkle),
        )

        group.clearCheck()
        buttons.getOrNull(initialMode)?.isChecked = true

        val slider = view.findViewById<Slider>(R.id.slider)
        val sliderValue = view.findViewById<TextView>(R.id.sliderValue)
        view.findViewById<TextView>(R.id.sliderTitle).text = "Intensity"
        view.findViewById<TextView>(R.id.sliderDesc).apply {
            text = "Strength of the selected OLED effect"
            visibility = View.VISIBLE
        }

        fun syncSliderEnabled() {
            val enabled = buttons.indexOfFirst { it.id == group.checkedRadioButtonId } != 0
            slider.isEnabled = enabled
            slider.alpha = if (enabled) 1f else 0.35f
            sliderValue.alpha = if (enabled) 1f else 0.35f
        }

        slider.valueFrom = 0f
        slider.valueTo = 100f
        slider.stepSize = 5f
        slider.value = snappedSliderValue(PrefManager.getVal<Float>(PrefName.OledIntensity) * 100f)
        sliderValue.text = "${slider.value.toInt()}%"
        syncSliderEnabled()
        slider.addOnChangeListener { _, value, fromUser ->
            sliderValue.text = "${value.toInt()}%"
            if (fromUser) PrefManager.setVal(PrefName.OledIntensity, value / 100f)
        }

        var changed = false
        group.setOnCheckedChangeListener { _, checkedId ->
            val idx = buttons.indexOfFirst { it.id == checkedId }
            if (idx >= 0) {
                PrefManager.setVal(PrefName.OledMode, idx)
                if (idx != initialMode) changed = true
                syncSliderEnabled()
            }
        }

        customAlertDialog().apply {
            setCustomView(view)
            setCancelable(true)
            onDismiss { if (changed) restartApp() }
            show()
        }
    }

    private fun showTitlePlacementDialog() {
        val initialPosition = PrefManager.getVal<Int>(PrefName.CardTitlePosition)
        val view = layoutInflater.inflate(R.layout.dialog_title_placement, null)

        val group = view.findViewById<RadioGroup>(R.id.titlePlacementGroup)
        val buttons = listOf(
            view.findViewById<RadioButton>(R.id.titlePlacementOverlay),
            view.findViewById<RadioButton>(R.id.titlePlacementBelow),
            view.findViewById<RadioButton>(R.id.titlePlacementHidden),
        )

        group.clearCheck()
        buttons.getOrNull(initialPosition)?.isChecked = true

        var changed = false
        group.setOnCheckedChangeListener { _, checkedId ->
            val idx = buttons.indexOfFirst { it.id == checkedId }
            if (idx >= 0 && idx != initialPosition) {
                PrefManager.setVal(PrefName.CardTitlePosition, idx)
                changed = true
            }
        }

        val slider = view.findViewById<Slider>(R.id.slider)
        val sliderValue = view.findViewById<TextView>(R.id.sliderValue)
        view.findViewById<TextView>(R.id.sliderTitle).text = "Gradient Intensity"
        view.findViewById<TextView>(R.id.sliderDesc).apply {
            text = "How dark the gradient behind the card title is. Lower looks cleaner."
            visibility = View.VISIBLE
        }
        slider.valueFrom = 0f
        slider.valueTo = 100f
        slider.stepSize = 1f
        slider.value = snappedSliderValue(PrefManager.getVal<Float>(PrefName.CardGradientIntensity) * 100f)
        sliderValue.text = "${slider.value.toInt()}%"
        slider.addOnChangeListener { _, value, _ ->
            sliderValue.text = "${value.toInt()}%"
            PrefManager.setVal(PrefName.CardGradientIntensity, value / 100f)
        }

        customAlertDialog().apply {
            setCustomView(view)
            setCancelable(true)
            onDismiss { if (changed) restartApp() }
            show()
        }
    }

    private fun showCardMetadataDialog() {
        val topPref = PrefManager.getVal<Int>(PrefName.CardMetadataTop)
        val bottomPref = PrefManager.getVal<Int>(PrefName.CardMetadataBottom)
        val view = layoutInflater.inflate(R.layout.dialog_card_metadata, null)

        val topRow = view.findViewById<View>(R.id.metadataTopRow)
        val topExpanded = view.findViewById<View>(R.id.metadataTopExpanded)
        val topChevron = view.findViewById<ImageView>(R.id.metadataTopChevron)
        val ratingCheck = view.findViewById<android.widget.CheckBox>(R.id.metadataRatingCheck)
        val airingCheck = view.findViewById<android.widget.CheckBox>(R.id.metadataAiringCheck)
        val topNone = view.findViewById<android.widget.CheckBox>(R.id.metadataTopNoneCheck)

        val bottomRow = view.findViewById<View>(R.id.metadataBottomRow)
        val bottomExpanded = view.findViewById<View>(R.id.metadataBottomExpanded)
        val bottomChevron = view.findViewById<ImageView>(R.id.metadataBottomChevron)
        val subDubCheck = view.findViewById<android.widget.CheckBox>(R.id.metadataSubDubCheck)
        val progressCheck = view.findViewById<android.widget.CheckBox>(R.id.metadataProgressCheck)
        val bottomNone = view.findViewById<android.widget.CheckBox>(R.id.metadataBottomNoneCheck)

        ratingCheck.isChecked = topPref and 1 != 0
        airingCheck.isChecked = topPref and 2 != 0
        topNone.isChecked = topPref == 0
        subDubCheck.isChecked = bottomPref == 1
        progressCheck.isChecked = bottomPref == 2
        bottomNone.isChecked = bottomPref == 0

        topRow.setOnClickListener {
            val closingBottom = bottomExpanded.visibility == View.VISIBLE
            if (bottomExpanded.visibility == View.VISIBLE) {
                bottomExpanded.animate().alpha(0f).setDuration(if (AnimUtils.enabled(PrefName.XpandableAnimations)) 120 else 0).withEndAction {
                    bottomExpanded.visibility = View.GONE; bottomExpanded.alpha = 1f
                }.start()
                bottomChevron.animate().rotation(0f).setDuration(if (AnimUtils.enabled(PrefName.XpandableAnimations)) 200 else 0).start()
            }
            if (topExpanded.visibility == View.VISIBLE) {
                topExpanded.animate().alpha(0f).setDuration(if (AnimUtils.enabled(PrefName.XpandableAnimations)) 120 else 0).withEndAction {
                    topExpanded.visibility = View.GONE; topExpanded.alpha = 1f
                }.start()
                topChevron.animate().rotation(0f).setDuration(if (AnimUtils.enabled(PrefName.XpandableAnimations)) 200 else 0).start()
            } else {
                topExpanded.visibility = View.VISIBLE
                topExpanded.alpha = 0f
                topExpanded.animate().alpha(1f).setDuration(if (AnimUtils.enabled(PrefName.XpandableAnimations)) 200 else 0).start()
                topChevron.animate().rotation(180f).setDuration(if (AnimUtils.enabled(PrefName.XpandableAnimations)) 200 else 0).start()
                if (closingBottom) bottomChevron.animate().rotation(0f).start()
            }
        }

        ratingCheck.setOnClickListener {
            if (ratingCheck.isChecked) topNone.isChecked = false
            PrefManager.setVal(PrefName.CardMetadataTop,
                (if (ratingCheck.isChecked) 1 else 0) or (if (airingCheck.isChecked) 2 else 0))
        }
        airingCheck.setOnClickListener {
            if (airingCheck.isChecked) topNone.isChecked = false
            PrefManager.setVal(PrefName.CardMetadataTop,
                (if (ratingCheck.isChecked) 1 else 0) or (if (airingCheck.isChecked) 2 else 0))
        }
        topNone.setOnClickListener {
            if (topNone.isChecked) { ratingCheck.isChecked = false; airingCheck.isChecked = false }
            PrefManager.setVal(PrefName.CardMetadataTop, 0)
        }

        bottomRow.setOnClickListener {
            if (topExpanded.visibility == View.VISIBLE) {
                topExpanded.animate().alpha(0f).setDuration(if (AnimUtils.enabled(PrefName.XpandableAnimations)) 120 else 0).withEndAction {
                    topExpanded.visibility = View.GONE; topExpanded.alpha = 1f
                }.start()
                topChevron.animate().rotation(0f).setDuration(if (AnimUtils.enabled(PrefName.XpandableAnimations)) 200 else 0).start()
            }
            if (bottomExpanded.visibility == View.VISIBLE) {
                bottomExpanded.animate().alpha(0f).setDuration(if (AnimUtils.enabled(PrefName.XpandableAnimations)) 120 else 0).withEndAction {
                    bottomExpanded.visibility = View.GONE; bottomExpanded.alpha = 1f
                }.start()
                bottomChevron.animate().rotation(0f).setDuration(if (AnimUtils.enabled(PrefName.XpandableAnimations)) 200 else 0).start()
            } else {
                bottomExpanded.visibility = View.VISIBLE
                bottomExpanded.alpha = 0f
                bottomExpanded.animate().alpha(1f).setDuration(if (AnimUtils.enabled(PrefName.XpandableAnimations)) 200 else 0).start()
                bottomChevron.animate().rotation(180f).setDuration(if (AnimUtils.enabled(PrefName.XpandableAnimations)) 200 else 0).start()
            }
        }

        val bottomChecks = listOf(subDubCheck, progressCheck, bottomNone)

        fun bottomSync(enabled: Int) {
            bottomChecks.forEach { it.setOnCheckedChangeListener(null) }
            subDubCheck.isChecked = enabled == 1
            progressCheck.isChecked = enabled == 2
            bottomNone.isChecked = enabled == 0
            PrefManager.setVal(PrefName.CardMetadataBottom, enabled)
            bottomChecks.forEach { cb ->
                cb.setOnCheckedChangeListener { _, _ -> }
            }
        }

        fun bottomClick(which: Int) {
            val target = if (which == 0 && (subDubCheck.isChecked || progressCheck.isChecked)) 0 else which
            bottomSync(target)
        }

        bottomChecks.forEach { cb ->
            cb.setOnCheckedChangeListener { _, _ -> }
        }
        subDubCheck.setOnClickListener { bottomClick(1) }
        progressCheck.setOnClickListener { bottomClick(2) }
        bottomNone.setOnClickListener { bottomClick(0) }

        customAlertDialog().apply {
            setCustomView(view)
            setCancelable(true)
            onDismiss { restartApp() }
            show()
        }
    }

        private fun floatChoice(title: String, labels: Array<String>, values: FloatArray, current: Float, onSelect: (Float) -> Unit) =
        SubscreenBuilder.Choice(title, labels,
            values.indices.minByOrNull { idx -> kotlin.math.abs(values[idx] - current) } ?: 0
        ) { idx -> onSelect(values[idx]) }

    private fun intChoice(title: String, labels: Array<String>, values: IntArray, current: Int, onSelect: (Int) -> Unit) =
        SubscreenBuilder.Choice(title, labels,
            values.indices.minByOrNull { idx -> kotlin.math.abs(values[idx] - current) } ?: 0
        ) { idx -> onSelect(values[idx]) }

    private fun addThemeAndOledSection(container: LinearLayout) {
        val inflater = layoutInflater
        val sectionView = inflater.inflate(R.layout.item_settings_section, container, false)
        val header = sectionView.findViewById<LinearLayout>(R.id.sectionHeader)
        val icon = sectionView.findViewById<ImageView>(R.id.sectionIcon)
        val title = sectionView.findViewById<TextView>(R.id.sectionTitle)
        val desc = sectionView.findViewById<TextView>(R.id.sectionDesc)
        val chevron = sectionView.findViewById<ImageView>(R.id.sectionChevron)
        val items = sectionView.findViewById<LinearLayout>(R.id.sectionItems)
        val d = resources.displayMetrics.density
        themeOledHeader = header

        icon.setImageResource(R.drawable.ic_set_theme)
        title.text = "Theme & Tint"
        desc.text = "Appearance, accent & background"
        desc.visibility = View.VISIBLE

        fun subHeader(text: String) = TextView(this).apply {
            this.text = text
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setTextColor(getThemeColor(com.google.android.material.R.attr.colorOnSurface))
            setPadding((24 * d).toInt(), (12 * d).toInt(), (24 * d).toInt(), (6 * d).toInt())
            isFocusable = false
        }

        items.addView(subHeader("App Theme"))
        fun selectThemeMode(mode: Int) {
            PrefManager.setVal(PrefName.DarkMode, mode)
            AppCompatDelegate.setDefaultNightMode(
                when (mode) {
                    1 -> AppCompatDelegate.MODE_NIGHT_YES
                    2 -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
                    else -> AppCompatDelegate.MODE_NIGHT_NO
                }
            )
            recreate()
        }
        val pillFocused = mutableStateOf(false)
        val themeOrder = listOf(2, 0, 1)
        items.addView(ComposeView(this).apply {
            themePillView = this
            id = View.generateViewId()
            isFocusable = true
            descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { setMargins((24 * d).toInt(), 0, (24 * d).toInt(), (8 * d).toInt()) }
            setOnFocusChangeListener { _, hasFocus -> pillFocused.value = hasFocus }
            setOnKeyListener { v, keyCode, event ->
                if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
                val index = themeOrder.indexOf(PrefManager.getVal<Int>(PrefName.DarkMode)).coerceAtLeast(0)
                when (keyCode) {
                    KeyEvent.KEYCODE_DPAD_LEFT -> {
                        if (index > 0) selectThemeMode(themeOrder[index - 1])
                        else (v.parent as? View)?.focusSearch(View.FOCUS_LEFT)?.requestFocus()
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_RIGHT -> {
                        if (index < themeOrder.lastIndex) selectThemeMode(themeOrder[index + 1])
                        else (v.parent as? View)?.focusSearch(View.FOCUS_RIGHT)?.requestFocus()
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                        selectThemeMode(themeOrder[(index + 1) % themeOrder.size])
                        true
                    }
                    KeyEvent.KEYCODE_MOVE_HOME -> { selectThemeMode(themeOrder.first()); true }
                    KeyEvent.KEYCODE_MOVE_END -> { selectThemeMode(themeOrder.last()); true }
                    else -> false
                }
            }
            setContent {
                ThemeModePill(
                    currentMode = PrefManager.getVal(PrefName.DarkMode),
                    focused = pillFocused.value,
                    onSelect = { mode -> selectThemeMode(mode) },
                )
            }
        })

        items.addView(subHeader("Accent Tint"))
        val selected = PrefManager.getVal<Int>(PrefName.AccentColor).coerceIn(0, 8)
        val useCustom = PrefManager.getVal<Boolean>(PrefName.UseCustomTheme)
        val customColor = PrefManager.getVal<Int>(PrefName.CustomThemeInt)
        val swatchHost = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((24 * d).toInt(), 0, (24 * d).toInt(), (8 * d).toInt())
        }
        accentCircles = AccentSwatches.add(
            this, swatchHost, selected, useCustom, customColor,
            onSelect = { index ->
                PrefManager.setVal(PrefName.AccentColor, index)
                PrefManager.setVal(PrefName.UseCustomTheme, false)
                restartApp()
            },
            onCustom = { color ->
                PrefManager.setVal(PrefName.AccentColor, 0)
                PrefManager.setVal(PrefName.CustomThemeInt, color)
                PrefManager.setVal(PrefName.UseCustomTheme, true)
                restartApp()
            },
        )
        items.addView(swatchHost)

        items.addView(subHeader("OLED Background"))
        val value = TypedValue()
        theme.resolveAttribute(com.google.android.material.R.attr.colorPrimary, value, true)
        val primary = value.data
        val light = OledBackgroundManager.isLight(this)
        val surfaceValue = TypedValue()
        theme.resolveAttribute(com.google.android.material.R.attr.colorSurface, surfaceValue, true)
        val surfaceColor = surfaceValue.data
        var intensity = PrefManager.getVal<Float>(PrefName.OledIntensity)
        val portrait = resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT
        val cardWidth = (if (portrait) 120 else 180) * d
        val cardHeight = (if (portrait) 180 else 120) * d
        val cardRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val cardScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setPadding((24 * d).toInt(), 0, (24 * d).toInt(), (8 * d).toInt())
            addView(cardRow)
        }
        val oledModes = listOf(0, 1, 2, 3, 4, 5)
        val oledLabels = mapOf(
            0 to "Off",
            1 to if (light) "Pure" else "Pure AMOLED",
            2 to "Glow",
            3 to "Gradient",
            4 to "Vignette",
            5 to "Sparkle",
        )
        val cardViews = mutableMapOf<Int, FrameLayout>()
        val checkViews = mutableMapOf<Int, ImageView>()
        val accent = getThemeColor(com.google.android.material.R.attr.colorPrimary)

        fun border(mode: Int) = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 12f * d
            val selectedMode = PrefManager.getVal<Int>(PrefName.OledMode) == mode
            if (selectedMode) {
                setStroke((3 * d).toInt(), accent)
            } else {
                val outline = if (light) Color.rgb(190, 190, 190) else Color.argb(45, 255, 255, 255)
                setStroke((1 * d).toInt(), outline)
            }
        }

        fun selectOled(mode: Int) {
            PrefManager.setVal(PrefName.OledMode, mode)
            cardViews.forEach { (m, view) -> view.foreground = border(m) }
            checkViews.forEach { (m, view) ->
                view.visibility = if (m == mode) View.VISIBLE else View.GONE
            }
            ThemeManager(this).applyTheme()
            if (mode >= 2) binding.root.background = null
        }

        oledModes.forEach { mode ->
            val column = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    cardWidth.toInt(), LinearLayout.LayoutParams.WRAP_CONTENT
                )
            }
            val card = FrameLayout(this).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, cardHeight.toInt()
                ).apply { setMargins((3 * d).toInt(), 0, (3 * d).toInt(), 0) }
                clipToOutline = true
                outlineProvider = object : ViewOutlineProvider() {
                    override fun getOutline(view: View, outline: android.graphics.Outline) {
                        outline.setRoundRect(0, 0, view.width, view.height, 12f * d)
                    }
                }
                background = if (mode == 0) OledBackgroundManager.solidDrawable(surfaceColor)
                else OledBackgroundManager.previewDrawable(mode, primary, intensity, light)
                foreground = border(mode)
                isFocusable = true
                if (isTvDevice(this@SettingsAppearanceActivity)) {
                    FocusEffectUtil.applyFocusListener(this, cornerRadiusPx = 12f * d)
                }
                setOnClickListener { selectOled(mode) }
            }
            val check = ImageView(this).apply {
                setImageResource(R.drawable.ic_check)
                setColorFilter(accent)
                layoutParams = FrameLayout.LayoutParams(
                    (22 * d).toInt(), (22 * d).toInt(),
                    android.view.Gravity.TOP or android.view.Gravity.END,
                ).apply { setMargins(0, (8 * d).toInt(), (8 * d).toInt(), 0) }
                visibility = if (PrefManager.getVal<Int>(PrefName.OledMode) == mode) {
                    View.VISIBLE
                } else View.GONE
            }
            card.addView(check)
            card.setTag(oledCardTag, true)
            checkViews[mode] = check
            column.addView(card)
            RailFocusUtil.wireRowItem(cardRow, card)
            column.addView(TextView(this).apply {
                text = oledLabels[mode]
                textSize = 11f
                gravity = android.view.Gravity.CENTER
                setTextColor(getThemeColor(com.google.android.material.R.attr.colorOnSurface))
                isFocusable = false
            })
            cardRow.addView(column)
            cardViews[mode] = card
        }
        items.addView(cardScroll)

        val sliderView = inflater.inflate(R.layout.item_settings_section_slider, items, false)
        sliderView.findViewById<TextView>(R.id.sliderTitle).text = "Intensity"
        sliderView.findViewById<TextView>(R.id.sliderDesc).text = "Strength of the OLED effect"
        val slider = sliderView.findViewById<Slider>(R.id.slider)
        if (slider.id == View.NO_ID) slider.id = View.generateViewId()
        oledSlider = slider
        val sliderValue = sliderView.findViewById<TextView>(R.id.sliderValue)
        slider.valueFrom = 0f
        slider.valueTo = 100f
        slider.stepSize = 5f
        slider.value = snappedSliderValue(intensity * 100f)
        sliderValue.text = "${slider.value.toInt()}%"
        slider.addOnChangeListener { _, value, fromUser ->
            sliderValue.text = "${value.toInt()}%"
            if (fromUser) {
                intensity = value / 100f
                PrefManager.setVal(PrefName.OledIntensity, intensity)
                cardViews.forEach { (mode, card) ->
                    card.background = if (mode == 0) OledBackgroundManager.solidDrawable(surfaceColor)
                    else OledBackgroundManager.previewDrawable(mode, primary, intensity, light)
                }
            }
        }
        items.addView(sliderView)

        var expanded = themeOledExpanded
        fun toggleSection() {
            expanded = !expanded
            themeOledExpanded = expanded
            PrefManager.setVal(PrefName.ThemeOledExpanded, expanded)
            ObjectAnimator.ofFloat(
                chevron, "rotation", if (expanded) 0f else 180f, if (expanded) 180f else 0f,
            ).apply {
                duration = if (AnimUtils.enabled(PrefName.XpandableAnimations)) 250 else 0
                start()
            }
            if (expanded) AnimUtils.rollExpand(items) else AnimUtils.rollCollapse(items)
            applyAppearanceFocusChain()
        }
        header.setOnClickListener { toggleSection() }
        if (isTvDevice(this)) FocusEffectUtil.applyFocusListener(header)
        chevron.visibility = View.VISIBLE
        chevron.rotation = if (expanded) 180f else 0f
        items.visibility = if (expanded) View.VISIBLE else View.GONE
        container.addView(sectionView)
    }

    private fun addAccentTintSection(container: LinearLayout) {
        val inflater = layoutInflater
        val sectionView = inflater.inflate(R.layout.item_settings_section, container, false)
        val header = sectionView.findViewById<LinearLayout>(R.id.sectionHeader)
        val title = sectionView.findViewById<TextView>(R.id.sectionTitle)
        val desc = sectionView.findViewById<TextView>(R.id.sectionDesc)
        val items = sectionView.findViewById<LinearLayout>(R.id.sectionItems)
        val chevron = sectionView.findViewById<ImageView>(R.id.sectionChevron)

        sectionView.findViewById<ImageView>(R.id.sectionIcon).setImageResource(R.drawable.ic_set_theme)
        title.text = "Accent Tint"
        desc.text = "Sanin's built-in accent colors"
        desc.visibility = View.VISIBLE

        var expanded = false
        fun toggleSection() {
            expanded = !expanded
            ObjectAnimator.ofFloat(
                chevron, "rotation",
                if (expanded) 0f else 180f,
                if (expanded) 180f else 0f,
            ).apply {
                duration = if (AnimUtils.enabled(PrefName.XpandableAnimations)) 250 else 0
                start()
            }
            if (expanded) AnimUtils.rollExpand(items) else AnimUtils.rollCollapse(items)
            applyAppearanceFocusChain()
        }
        header.setOnClickListener { toggleSection() }
        FocusEffectUtil.applyFocusListener(header)
        chevron.visibility = View.VISIBLE
        chevron.rotation = 0f
        items.visibility = View.GONE

        val selected = PrefManager.getVal<Int>(PrefName.AccentColor).coerceIn(0, 8)
        val useCustom = PrefManager.getVal<Boolean>(PrefName.UseCustomTheme)
        val customColor = PrefManager.getVal<Int>(PrefName.CustomThemeInt)
        val swatchHost = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        accentCircles = AccentSwatches.add(
            this,
            swatchHost,
            selected,
            useCustom,
            customColor,
            onSelect = { index ->
                PrefManager.setVal(PrefName.AccentColor, index)
                PrefManager.setVal(PrefName.UseCustomTheme, false)
                restartApp()
            },
            onCustom = { color ->
                PrefManager.setVal(PrefName.AccentColor, 0)
                PrefManager.setVal(PrefName.CustomThemeInt, color)
                PrefManager.setVal(PrefName.UseCustomTheme, true)
                restartApp()
            },
        )
        items.addView(swatchHost)
        container.addView(sectionView)
    }

    private val paletteColors = intArrayOf(
        Color.WHITE, Color.BLACK, Color.RED, Color.parseColor("#FF9800"),
        Color.YELLOW, Color.GREEN, Color.CYAN, Color.BLUE,
        Color.parseColor("#9C27B0"), Color.parseColor("#E91E63"),
        Color.GRAY, Color.parseColor("#607D8B"), Color.parseColor("#795548"),
        Color.parseColor("#4CAF50"), Color.parseColor("#03A9F4"), Color.parseColor("#FF5722"),
    )
    private val paletteNames = arrayOf(
        "White", "Black", "Red", "Orange", "Yellow", "Green",
        "Cyan", "Blue", "Purple", "Pink", "Grey", "Blue Grey",
        "Brown", "Green 500", "Light Blue", "Deep Orange",
    )

    private fun showColorGrid(title: String, pref: PrefName) {
        val dp = resources.displayMetrics.density
        val chipSize = (48 * dp).toInt()
        val margin = (4 * dp).toInt()
        val grid = GridLayout(this).apply {
            columnCount = 4; rowCount = (paletteColors.size + 3) / 4
            setPadding(margin, margin, margin, margin)
        }
        for (i in paletteColors.indices) {
            val chip = ImageButton(this).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL; setColor(paletteColors[i])
                    setStroke(if (paletteColors[i] == Color.BLACK) 2 else 0,
                        if (paletteColors[i] == Color.BLACK) Color.GRAY else Color.TRANSPARENT)
                }
                layoutParams = GridLayout.LayoutParams().apply {
                    width = chipSize; height = chipSize; setMargins(margin, margin, margin, margin)
                }
                contentDescription = paletteNames[i]; isFocusable = true
            }
            grid.addView(chip)
        }
        AlertDialog.Builder(this).setTitle(title).setView(grid)
            .setNegativeButton("Cancel", null).show().also { dialog ->
                FontManager.observeWindow(dialog.window)
                for (i in 0 until grid.childCount) {
                    grid.getChildAt(i).setOnClickListener {
                        PrefManager.setVal(pref, paletteColors[i]); dialog.dismiss()
                    }
                }
            }
    }
}
