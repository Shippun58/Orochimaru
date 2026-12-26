package ani.sanin.settings

import android.content.Intent
import android.os.Bundle
import android.view.ViewGroup
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.updateLayoutParams
import ani.sanin.R
import ani.sanin.databinding.ActivitySettingsSubscreenBinding
import ani.sanin.initActivity
import ani.sanin.media.MediaType
import ani.sanin.navBarHeight
import ani.sanin.parsers.AnimeSources
import ani.sanin.settings.saving.PrefManager
import ani.sanin.settings.saving.PrefName
import ani.sanin.statusBarHeight
import ani.sanin.themes.ThemeManager
import ani.sanin.util.FocusEffectUtil
import eu.kanade.domain.base.BasePreferences
import eu.kanade.tachiyomi.extension.anime.AnimeExtensionManager
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

class SettingsExtensionsActivity : AppCompatActivity() {
    private val extensionInstaller = Injekt.get<BasePreferences>().extensionInstaller()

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
        binding.subscreenTitle.text = "Aniyomi Extensions"
        binding.subscreenSubtitle.text = "Repositories & extension preferences"
        binding.subscreenIcon.setImageResource(R.drawable.ic_toggle_aniyomi_mono)

        SubscreenBuilder.build(this, binding.subscreenContent, listOf(
            SubscreenBuilder.Section(
                getString(R.string.anime_add_repository),
                R.drawable.ic_github,
                defaultExpanded = true,
                entries = listOf(
                    SubscreenBuilder.Entry(
                        title = "Manage Anime Repositories",
                        desc = getString(R.string.anime_add_repository_desc),
                        iconRes = R.drawable.ic_github,
                        onClick = { ctx ->
                            val animeRepos = PrefManager.getVal<Set<String>>(PrefName.AnimeExtensionRepos)
                            AddRepositoryBottomSheet.newInstance(
                                MediaType.ANIME,
                                animeRepos.toList(),
                                onRepositoryAdded = { input, mediaType ->
                                    AddRepositoryBottomSheet.addRepo(input, mediaType)
                                },
                                onRepositoryRemoved = { item, mediaType ->
                                    AddRepositoryBottomSheet.removeRepo(item, mediaType)
                                }
                            ).show(supportFragmentManager, "add_repo")
                        },
                    ),
                    SubscreenBuilder.Entry(
                        title = "Browse & Install Extensions",
                        desc = "Install, update or remove Aniyomi extensions",
                        iconRes = R.drawable.ic_baseline_extension_24,
                        onClick = { startActivity(Intent(this, ExtensionsActivity::class.java)) },
                    ),
                ),
            ),

            SubscreenBuilder.Section(
                "Aniyomi Preferences",
                R.drawable.ic_round_new_releases_24,
                defaultExpanded = true,
                entries = listOf(
                    SubscreenBuilder.Entry(
                        title = "Internal Anime Extensions",
                        desc = "Install anime extensions only to Sanin, without Android Package Manager",
                        iconRes = R.drawable.ic_baseline_extension_24,
                        switch = PrefManager.getVal<Boolean>(PrefName.InternalAnimeExtensions) to { enabled ->
                            PrefManager.setVal(PrefName.InternalAnimeExtensions, enabled)
                            Injekt.get<AnimeExtensionManager>().refreshInstalledExtensions()
                            AnimeSources.refreshPluginSources()
                        },
                    ),
                    SubscreenBuilder.Entry(
                        title = getString(R.string.force_legacy_installer),
                        desc = getString(R.string.force_legacy_installer_desc),
                        iconRes = R.drawable.ic_round_new_releases_24,
                        switch = (extensionInstaller.get() == BasePreferences.ExtensionInstaller.LEGACY) to {
                            extensionInstaller.set(
                                if (it) BasePreferences.ExtensionInstaller.LEGACY
                                else BasePreferences.ExtensionInstaller.PACKAGEINSTALLER
                            )
                        },
                    ),
                    SubscreenBuilder.Entry(
                        title = "Skip Loading Extension Logos",
                        desc = "Do not fetch icons for Aniyomi extensions",
                        iconRes = R.drawable.ic_round_no_icon_24,
                        switch = PrefManager.getVal<Boolean>(PrefName.SkipExtensionIcons) to {
                            PrefManager.setVal(PrefName.SkipExtensionIcons, it)
                        },
                    ),
                    SubscreenBuilder.Entry(
                        title = getString(R.string.NSFWExtention),
                        desc = getString(R.string.NSFWExtention_desc),
                        iconRes = R.drawable.ic_round_nsfw_24,
                        switch = PrefManager.getVal<Boolean>(PrefName.NSFWExtension) to {
                            PrefManager.setVal(PrefName.NSFWExtension, it)
                        },
                    ),
                    SubscreenBuilder.Entry(
                        title = "Auto-Update Aniyomi Extensions",
                        desc = "Check for extension updates on startup",
                        switch = PrefManager.getVal<Boolean>(PrefName.AutoUpdateExtensions) to { v: Boolean -> PrefManager.setVal(PrefName.AutoUpdateExtensions, v) },
                    ),
                ),
            ),
        ))
    }
}
