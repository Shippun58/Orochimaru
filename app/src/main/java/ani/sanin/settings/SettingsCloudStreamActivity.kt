package ani.sanin.settings

import android.content.Intent
import android.os.Bundle
import android.view.ViewGroup
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.updateLayoutParams
import ani.sanin.R
import ani.sanin.databinding.ActivitySettingsSubscreenBinding
import ani.sanin.initActivity
import ani.sanin.navBarHeight
import ani.sanin.settings.saving.PrefManager
import ani.sanin.settings.saving.PrefName
import ani.sanin.statusBarHeight
import ani.sanin.themes.ThemeManager
import ani.sanin.util.FocusEffectUtil

class SettingsCloudStreamActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ThemeManager(this).applyTheme()
        initActivity(this)

        val binding = ActivitySettingsSubscreenBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.subscreenContainer.updateLayoutParams<ViewGroup.MarginLayoutParams> {
            topMargin = statusBarHeight
            bottomMargin = navBarHeight
        }
        binding.subscreenBack.setOnClickListener { onBackPressedDispatcher.onBackPressed() }
        FocusEffectUtil.applyFocusListener(binding.subscreenBack)
        binding.subscreenTitle.text = "CloudStream Plugins"
        binding.subscreenSubtitle.text = "Repositories & plugin preferences"
        binding.subscreenIcon.setImageResource(R.drawable.ic_toggle_cloudstream_mono)

        SubscreenBuilder.build(this, binding.subscreenContent, listOf(
            SubscreenBuilder.Section(
                "Plugins & Repositories",
                R.drawable.ic_toggle_cloudstream_mono,
                defaultExpanded = true,
                entries = listOf(
                    SubscreenBuilder.Entry(
                        title = "Manage CloudStream Plugins",
                        desc = "Browse repositories, install & update plugins",
                        iconRes = R.drawable.ic_baseline_extension_24,
                        onClick = {
                            startActivity(
                                Intent(this, ExtensionsActivity::class.java)
                                    .putExtra(ExtensionsActivity.EXTRA_CLOUDSTREAM_MODE, true)
                            )
                        },
                    ),
                ),
            ),
            SubscreenBuilder.Section(
                "CloudStream Preferences",
                R.drawable.ic_round_new_releases_24,
                defaultExpanded = true,
                entries = listOf(
                    SubscreenBuilder.Entry(
                        title = "Skip Loading Plugin Logos",
                        desc = "Do not fetch icons for CloudStream plugins",
                        iconRes = R.drawable.ic_round_no_icon_24,
                        switch = PrefManager.getVal<Boolean>(PrefName.SkipCloudStreamIcons) to {
                            PrefManager.setVal(PrefName.SkipCloudStreamIcons, it)
                        },
                    ),
                    SubscreenBuilder.Entry(
                        title = "Auto-Update CloudStream Plugins",
                        desc = "Install plugin updates on startup",
                        switch = PrefManager.getVal<Boolean>(PrefName.AutoUpdateCloudStreamPlugins) to {
                            PrefManager.setVal(PrefName.AutoUpdateCloudStreamPlugins, it)
                        },
                    ),
                ),
            ),
        ))
    }
}
