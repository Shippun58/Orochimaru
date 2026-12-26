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
import ani.sanin.statusBarHeight
import ani.sanin.themes.ThemeManager

class SettingsExtrasActivity : AppCompatActivity() {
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
        binding.subscreenTitle.text = "Management"
        binding.subscreenSubtitle.text = "Content sources & diagnostics"
        binding.subscreenIcon.setImageResource(R.drawable.ic_settings_tools)

        SubscreenBuilder.build(this, binding.subscreenContent, listOf(
            SubscreenBuilder.Section(
                "Content Sources",
                R.drawable.ic_baseline_extension_24,
                defaultExpanded = true,
                entries = listOf(
                    SubscreenBuilder.Entry(
                        title = "Aniyomi Extensions",
                        desc = "Anime repositories, sources & preferences",
                        iconRes = R.drawable.ic_toggle_aniyomi_mono,
                        onClick = { startActivity(Intent(this, SettingsExtensionsActivity::class.java)) },
                    ),
                    SubscreenBuilder.Entry(
                        title = "CloudStream Plugins",
                        desc = "Movie & TV plugins, repositories & preferences",
                        iconRes = R.drawable.ic_toggle_cloudstream_mono,
                        onClick = { startActivity(Intent(this, SettingsCloudStreamActivity::class.java)) },
                    ),
                    SubscreenBuilder.Entry(
                        title = "Nuvio Plugins",
                        desc = "Nuvio JavaScript scrapers and repositories",
                        iconRes = R.drawable.ic_nuvio_logo_mono,
                        onClick = {
                            startActivity(
                                Intent(this, ExtensionsActivity::class.java)
                                    .putExtra(ExtensionsActivity.EXTRA_NUVIO_MODE, true)
                            )
                        },
                    ),
                    SubscreenBuilder.Entry(
                        title = "Stremio Add-ons",
                        desc = "Stremio manifests & installed add-ons",
                        iconRes = R.drawable.ic_stremio_watermark,
                        onClick = {
                            startActivity(
                                Intent(this, ExtensionsActivity::class.java)
                                    .putExtra(ExtensionsActivity.EXTRA_STREMIO_MODE, true)
                            )
                        },
                    ),
                ),
            ),

            SubscreenBuilder.Section(
                "Maintenance",
                R.drawable.ic_settings_tools,
                defaultExpanded = true,
                entries = listOf(
                    SubscreenBuilder.Entry(
                        title = "Cache Manager",
                        desc = "Free up storage space",
                        iconRes = R.drawable.ic_set_backup,
                        onClick = { startActivity(Intent(this, SettingsCacheActivity::class.java)) },
                    ),
                    SubscreenBuilder.Entry(
                        title = "Log Manager",
                        desc = "Diagnostics & error logs",
                        iconRes = R.drawable.ic_bug_report,
                        onClick = { startActivity(Intent(this, SettingsLogActivity::class.java)) },
                    ),
                ),
            ),
        ))
    }

    override fun onResume() { ThemeManager(this).applyTheme(); super.onResume() }
}
