package ani.sanin.settings

import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import androidx.activity.addCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.view.updateLayoutParams
import androidx.recyclerview.widget.LinearLayoutManager
import ani.sanin.R
import ani.sanin.databinding.ActivitySettingsThemeBinding
import ani.sanin.initActivity
import ani.sanin.navBarHeight
import ani.sanin.restartApp
import ani.sanin.settings.saving.PrefManager
import ani.sanin.settings.saving.PrefName
import ani.sanin.statusBarHeight
import ani.sanin.themes.ThemeManager
import ani.sanin.util.FocusEffectUtil
import android.widget.SeekBar
import android.widget.TextView
import ani.sanin.util.customAlertDialog

class SettingsThemeActivity : AppCompatActivity() {
    private lateinit var binding: ActivitySettingsThemeBinding
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ThemeManager(this).applyTheme()
        initActivity(this)
        val context = this
        binding = ActivitySettingsThemeBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.apply {
            settingsThemeLayout.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                topMargin = statusBarHeight
                bottomMargin = navBarHeight
            }
            onBackPressedDispatcher.addCallback(context) {
                finish()
            }
            themeSettingsBack.isFocusable = true
            themeSettingsBack.setOnClickListener {
                onBackPressedDispatcher.onBackPressed()
            }
            FocusEffectUtil.applyFocusListener(themeSettingsBack)

            val themeModes = arrayOf("Light", "Dark", "System")

            settingsRecyclerView.adapter = SettingsAdapter(
                arrayListOf(
                    Settings(
                        type = 1,
                        name = "Theme Mode",
                        desc = "Light or Dark mode",
                        icon = R.drawable.ic_round_brightness_medium_24,
                        onClick = {
                            customAlertDialog().apply {
                                setTitle("Theme Mode")
                                singleChoiceItems(themeModes, PrefManager.getVal<Int>(PrefName.DarkMode)) { index ->
                                    PrefManager.setVal(PrefName.DarkMode, index)
                                    AppCompatDelegate.setDefaultNightMode(
                                        when (index) {
                                            1 -> AppCompatDelegate.MODE_NIGHT_YES
                                            2 -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
                                            else -> AppCompatDelegate.MODE_NIGHT_NO
                                        }
                                    )
                                    recreate()
                                }
                                show()
                            }
                        },
                    ),
                    Settings(
                        type = 1,
                        name = "Accent Tint",
                        desc = "Sanin's built-in accent colors",
                        icon = R.drawable.ic_palette,
                        isActivity = false,
                        attach = { b ->
                            b.settingsLayout.isFocusable = false
                            b.settingsLayout.setOnClickListener(null)
                            b.settingsLayout.setOnFocusChangeListener(null)
                            val circles = AccentSwatches.add(
                                this@SettingsThemeActivity,
                                b.attachView,
                                PrefManager.getVal<Int>(PrefName.AccentColor).coerceIn(0, 8),
                                PrefManager.getVal<Boolean>(PrefName.UseCustomTheme),
                                PrefManager.getVal<Int>(PrefName.CustomThemeInt),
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
                            circles.firstOrNull()?.let { first ->
                                themeSettingsBack.nextFocusDownId = first.id
                                first.nextFocusUpId = themeSettingsBack.id
                            }
                        },
                    ),
                    Settings(
                        type = 1,
                        name = "OLED Mode",
                        desc = "OLED background effects",
                        icon = R.drawable.ic_round_brightness_4_24,
                        onClick = {
                            customAlertDialog().apply {
                                setTitle("OLED Background Mode")
                                val labels = arrayOf(
                                    "Off\nNormal theme background",
                                    "Pure AMOLED\nPure black background",
                                    "Glow Spots\nBlack + radial glow orbs",
                                    "Gradient\nBlack + primary color gradient",
                                    "Vignette\nColored vignette from edges",
                                    "Sparkle\nTiny stars on the background"
                                )
                                singleChoiceItems(labels, PrefManager.getVal<Int>(PrefName.OledMode)) { index ->
                                    PrefManager.setVal(PrefName.OledMode, index)
                                    restartApp()
                                }
                                show()
                            }
                        },
                    ),
                    Settings(
                        type = 1,
                        name = "OLED Intensity",
                        desc = "Adjust effect strength",
                        icon = R.drawable.ic_round_brightness_4_24,
                        onClick = {
                            val currentIntensity = PrefManager.getVal<Float>(PrefName.OledIntensity)
                            val progress = (currentIntensity * 100).toInt()
                            val seekBar = SeekBar(this@SettingsThemeActivity).apply {
                                max = 100
                                this.progress = progress
                                setPadding(64, 32, 64, 16)
                            }
                            val label = TextView(this@SettingsThemeActivity).apply {
                                text = "${progress}%"
                                setPadding(64, 0, 0, 0)
                                textSize = 14f
                            }
                            seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                                    label.text = "${p}%"
                                }
                                override fun onStartTrackingTouch(sb: SeekBar?) {}
                                override fun onStopTrackingTouch(sb: SeekBar?) {}
                            })
                            val container = android.widget.LinearLayout(this@SettingsThemeActivity).apply {
                                orientation = android.widget.LinearLayout.VERTICAL
                                addView(label)
                                addView(seekBar)
                            }
                            customAlertDialog().apply {
                                setTitle("OLED Intensity")
                                setCustomView(container)
                                setPosButton(R.string.ok) {
                                    PrefManager.setVal(PrefName.OledIntensity, seekBar.progress / 100f)
                                    restartApp()
                                }
                                setNegButton(R.string.cancel)
                                show()
                            }
                        },
                    ),
                )
            )
            settingsRecyclerView.apply {
                layoutManager = LinearLayoutManager(context, LinearLayoutManager.VERTICAL, false)
                setHasFixedSize(true)
            }
        }
    }

}
