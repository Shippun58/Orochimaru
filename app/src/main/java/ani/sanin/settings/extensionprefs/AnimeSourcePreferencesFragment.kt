package ani.sanin.settings.extensionprefs

import android.os.Bundle
import android.text.InputType
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.slider.Slider
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.preference.EditTextPreference
import androidx.preference.ListPreference
import androidx.preference.MultiSelectListPreference
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceGroup
import androidx.preference.PreferenceManager
import androidx.preference.SeekBarPreference
import androidx.preference.TwoStatePreference
import ani.sanin.R
import ani.sanin.connections.LogoApi
import ani.sanin.databinding.ActivitySettingsSubscreenBinding
import ani.sanin.media.anime.ExoplayerView
import ani.sanin.settings.SubscreenBuilder
import ani.sanin.snackString
import ani.sanin.util.FocusEffectUtil
import ani.sanin.util.customAlertDialog
import com.bumptech.glide.Glide
import eu.kanade.tachiyomi.animesource.ConfigurableAnimeSource
import eu.kanade.tachiyomi.animesource.online.AnimeHttpSource
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.PreferenceScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

class AnimeSourcePreferencesFragment : Fragment() {
    private var source: ConfigurableAnimeSource? = null
    private var setup: ((PreferenceScreen) -> Unit)? = null
    private var onDismiss: (() -> Unit)? = null
    private var explicitBaseUrl: String? = null
    private var explicitTitle: String? = null
    private var binding: ActivitySettingsSubscreenBinding? = null
    private lateinit var preferenceManager: PreferenceManager
    private var preferenceScreen: PreferenceScreen? = null

    fun getInstance(source: ConfigurableAnimeSource, callback: () -> Unit): AnimeSourcePreferencesFragment {
        this.source = source
        this.onDismiss = callback
        return this
    }

    fun getInstance(
        setup: (PreferenceScreen) -> Unit,
        baseUrl: String? = null,
        title: String? = null,
        callback: () -> Unit,
    ): AnimeSourcePreferencesFragment {
        this.setup = setup
        this.explicitBaseUrl = baseUrl
        this.explicitTitle = title
        this.onDismiss = callback
        return this
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        preferenceManager = PreferenceManager(requireContext())
        val screen = preferenceManager.createPreferenceScreen(requireContext())
        if (source != null) source?.setupPreferenceScreen(screen) else setup?.invoke(screen)
        preferenceManager.setPreferences(screen)
        preferenceScreen = screen
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        val viewBinding = ActivitySettingsSubscreenBinding.inflate(inflater, container, false)
        binding = viewBinding

        viewBinding.subscreenTitle.text = displayTitle
        viewBinding.subscreenSubtitle.text = "Source preferences, data & cache"
        viewBinding.subscreenSubtitle.visibility = View.VISIBLE
        viewBinding.subscreenIcon.setImageResource(R.drawable.ic_extension)
        viewBinding.subscreenBack.setOnClickListener { parentFragmentManager.popBackStack() }
        FocusEffectUtil.applyFocusListener(viewBinding.subscreenBack)

        rebuild()
        return viewBinding.root
    }

    override fun onDestroy() {
        super.onDestroy()
        binding = null
        if (isRemoving) onDismiss?.invoke()
    }

    private val displayTitle: String
        get() = explicitTitle?.takeIf { it.isNotBlank() }
            ?: source?.name?.takeIf { it.isNotBlank() }
            ?: "Extension settings"

    private fun rebuild() {
        val currentBinding = binding ?: return
        val sections = mutableListOf<SubscreenBuilder.Section>()
        preferenceScreen?.let { sections.addAll(convertGroup(it, "$displayTitle preferences")) }
        sections.add(dataCacheSection())
        val previousFocusKey = currentBinding.root.findFocus()?.let { focusKey(it) }
        SubscreenBuilder.build(
            requireContext(),
            currentBinding.subscreenContent,
            sections,
            onFocusChainChanged = { applyDynamicFocusChain(currentBinding.root) },
        )
        applyDynamicFocusChain(currentBinding.root)
        restoreFocus(currentBinding.root, previousFocusKey)
    }

    private fun focusKey(view: View): String? {
        if (view.id == R.id.subscreenBack) return "subscreenBack"
        return view.findViewById<android.widget.TextView>(R.id.sectionTitle)?.text?.toString()
            ?: view.findViewById<android.widget.TextView>(R.id.switchTitle)?.text?.toString()
            ?: view.findViewById<android.widget.TextView>(R.id.entryTitle)?.text?.toString()
            ?: view.findViewById<android.widget.TextView>(R.id.sliderTitle)?.text?.toString()
    }

    private fun restoreFocus(root: View, key: String?) {
        if (key.isNullOrBlank()) return
        val focusables = mutableListOf<View>()
        collectFocusables(root, focusables)
        focusables.firstOrNull { focusKey(it) == key }?.requestFocus()
    }

    private fun applyDynamicFocusChain(root: View) {
        val focusables = mutableListOf<View>()
        collectFocusables(root, focusables)

        for (index in focusables.indices) {
            val view = focusables[index]
            if (view.id == View.NO_ID) view.id = View.generateViewId()
            view.nextFocusUpId = if (index > 0) focusables[index - 1].id else view.id
            view.nextFocusDownId = if (index < focusables.lastIndex) focusables[index + 1].id else view.id
            view.nextFocusLeftId = view.id
            view.nextFocusRightId = view.id
        }
    }

    private fun collectFocusables(view: View, output: MutableList<View>) {
        if (view.visibility != View.VISIBLE || !view.isEnabled) return
        if (view is MaterialSwitch) {
            view.isFocusable = false
            view.isClickable = false
            return
        }
        if (view is Slider) {
            view.isFocusable = false
            return
        }
        if (view.isFocusable) output.add(view)
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) {
                collectFocusables(view.getChildAt(index), output)
            }
        }
    }

    private fun convertGroup(
        group: PreferenceGroup,
        fallbackTitle: String,
    ): List<SubscreenBuilder.Section> {
        val sections = mutableListOf<SubscreenBuilder.Section>()
        val looseEntries = mutableListOf<SubscreenBuilder.Entry>()

        for (index in 0 until group.preferenceCount) {
            val preference = group.getPreference(index) ?: continue
            when (preference) {
                is PreferenceCategory -> {
                    val entries = directEntries(preference)
                    if (entries.isNotEmpty()) {
                        sections.add(
                            SubscreenBuilder.Section(
                                title = preference.title?.toString()?.takeIf { it.isNotBlank() } ?: fallbackTitle,
                                iconRes = R.drawable.ic_baseline_tune_24,
                                desc = preference.summary?.toString(),
                                entries = entries,
                                defaultExpanded = true,
                            ),
                        )
                    }
                }

                is PreferenceScreen -> sections.addAll(convertGroup(preference, fallbackTitle))

                else -> preference.toEntry()?.let { looseEntries.add(it) }
            }
        }

        if (looseEntries.isNotEmpty()) {
            sections.add(
                0,
                SubscreenBuilder.Section(
                    title = fallbackTitle,
                    iconRes = R.drawable.ic_extension,
                    entries = looseEntries,
                    defaultExpanded = true,
                ),
            )
        }
        return sections
    }

    private fun directEntries(group: PreferenceGroup): List<SubscreenBuilder.Entry> =
        buildList {
            for (index in 0 until group.preferenceCount) {
                val preference = group.getPreference(index) ?: continue
                if (preference is PreferenceGroup) {
                    addAll(convertGroup(preference, preference.title?.toString() ?: "Preferences").flatMap { it.entries })
                } else {
                    preference.toEntry()?.let { add(it) }
                }
            }
        }

    private fun Preference.toEntry(): SubscreenBuilder.Entry? {
        val entryTitle = title?.toString()?.takeIf { it.isNotBlank() } ?: key ?: return null
        val entryDesc = summary?.toString()?.takeIf { it.isNotBlank() }
        val enabled = isEnabled

        return when (this) {
            is TwoStatePreference -> SubscreenBuilder.Entry(
                title = entryTitle,
                desc = entryDesc,
                iconRes = R.drawable.ic_baseline_tune_24,
                switch = isChecked to { value -> applyChange(this, value) },
                isEnabled = enabled,
            )

            is ListPreference -> {
                val values = entryValues?.map { it.toString() } ?: emptyList()
                val labels = entries?.map { it.toString() } ?: values
                SubscreenBuilder.Entry(
                    title = entryTitle,
                    desc = entryDesc ?: labels.getOrNull(values.indexOf(value)),
                    iconRes = R.drawable.ic_ios_settings,
                    choice = SubscreenBuilder.Choice(
                        title = entryTitle,
                        options = labels.toTypedArray(),
                        currentIndex = values.indexOf(value).coerceAtLeast(0),
                        onSelect = { index -> values.getOrNull(index)?.let { applyChange(this, it) } },
                    ),
                    isEnabled = enabled,
                )
            }

            is MultiSelectListPreference -> SubscreenBuilder.Entry(
                title = entryTitle,
                desc = entryDesc,
                iconRes = R.drawable.ic_settings_tools,
                onClick = { showMultiSelect(this) },
                isEnabled = enabled,
            )

            is EditTextPreference -> SubscreenBuilder.Entry(
                title = entryTitle,
                desc = entryDesc ?: text,
                iconRes = R.drawable.ic_round_settings_24,
                onClick = { showTextInput(this) },
                isEnabled = enabled,
            )

            is SeekBarPreference -> SubscreenBuilder.Entry(
                title = entryTitle,
                desc = entryDesc,
                iconRes = R.drawable.ic_baseline_tune_24,
                slider = SubscreenBuilder.SliderOption(
                    value = value.toFloat(),
                    valueFrom = min.toFloat(),
                    valueTo = max.toFloat(),
                    step = 1f,
                ) { value -> applyChange(this, value.toInt()) },
                isEnabled = enabled,
            )

            else -> SubscreenBuilder.Entry(
                title = entryTitle,
                desc = entryDesc,
                iconRes = R.drawable.ic_extension,
                onClick = { clickPreference(this) },
                isEnabled = enabled,
            )
        }
    }

    private fun clickPreference(preference: Preference) {
        val listener = preference.onPreferenceClickListener
        when {
            listener != null && listener.onPreferenceClick(preference) -> rebuild()
            preference.intent != null -> {
                try {
                    requireContext().startActivity(preference.intent)
                    rebuild()
                } catch (e: Exception) {
                    snackString("Failed: ${e.message}")
                }
            }
        }
    }

    private fun applyChange(preference: Preference, value: Any): Boolean {
        if (!preference.callChangeListener(value)) return false
        when (preference) {
            is TwoStatePreference -> preference.isChecked = value as Boolean
            is ListPreference -> preference.value = value as String
            is EditTextPreference -> preference.text = value as String
            is MultiSelectListPreference -> @Suppress("UNCHECKED_CAST") preference.values = value as Set<String>
            is SeekBarPreference -> {
                val next = (value as Number).toInt().coerceIn(preference.min, preference.max)
                preference.value = next
            }
        }
        rebuild()
        return true
    }

    private fun showMultiSelect(preference: MultiSelectListPreference) {
        val values = preference.entryValues?.map { it.toString() } ?: emptyList()
        val labels = preference.entries?.map { it.toString() } ?: values
        val selected = preference.values ?: emptySet()
        var checked = BooleanArray(values.size) { index -> values.getOrNull(index) in selected }

        requireContext().customAlertDialog()
            .setTitle(preference.title?.toString() ?: "Select options")
            .multiChoiceItems(labels.toTypedArray(), checked) { newChecked -> checked = newChecked.copyOf() }
            .setPosButton("OK") {
                val next = values.filterIndexed { index, _ -> checked.getOrNull(index) == true }.toSet()
                applyChange(preference, next)
            }
            .setNegButton("Cancel", null)
            .show()
    }

    private fun showTextInput(preference: EditTextPreference) {
        val input = EditText(requireContext()).apply {
            inputType = InputType.TYPE_CLASS_TEXT
            hint = preference.title?.toString() ?: "Value"
            setText(preference.text.orEmpty())
            setPadding(48, 24, 48, 24)
        }

        requireContext().customAlertDialog()
            .setTitle(preference.title?.toString() ?: "Edit value")
            .setCustomView(input)
            .setPosButton("OK") { applyChange(preference, input.text.toString()) }
            .setNegButton("Cancel", null)
            .show()
    }

    private fun dataCacheSection(): SubscreenBuilder.Section {
        val name = source?.name?.takeIf { it.isNotBlank() } ?: "this source"
        return SubscreenBuilder.Section(
            title = "Data & cache",
            iconRes = R.drawable.ic_baseline_storage_24,
            desc = "Source cookies and temporary files",
            defaultExpanded = true,
            entries = listOf(
                SubscreenBuilder.Entry(
                    title = "Clear cache & cookies",
                    desc = "Delete saved cookies, Cloudflare tokens and temporary cache",
                    iconRes = R.drawable.ic_round_delete_24,
                    onClick = {
                        confirmAction(
                            "Clear cache & cookies",
                            "Delete saved cookies, Cloudflare tokens and temporary cache for $name?",
                        ) {
                            clearSourceCookies()
                            clearCache()
                        }
                    },
                ),
                SubscreenBuilder.Entry(
                    title = "Clear cookies",
                    desc = "Delete saved cookies and Cloudflare tokens",
                    iconRes = R.drawable.monke_cookie,
                    onClick = {
                        confirmAction(
                            "Clear cookies",
                            "Delete saved cookies and Cloudflare tokens for $name?",
                        ) { clearSourceCookies() }
                    },
                ),
                SubscreenBuilder.Entry(
                    title = "Clear cache",
                    desc = "Delete temporary network and image cache",
                    iconRes = R.drawable.ic_baseline_storage_24,
                    onClick = {
                        confirmAction(
                            "Clear cache",
                            "Delete temporary network and image cache?",
                        ) { clearCache() }
                    },
                ),
            ),
        )
    }

    private fun confirmAction(title: String, message: String, action: suspend () -> Unit) {
        requireContext().customAlertDialog()
            .setTitle(title)
            .setMessage(message)
            .setPosButton("Clear") {
                lifecycleScope.launch {
                    try {
                        action()
                        snackString("Done")
                    } catch (e: Exception) {
                        snackString("Failed: ${e.message}")
                    }
                }
            }
            .setNegButton("Cancel", null)
            .show()
    }

    private fun sourceUrl(): String? {
        val raw = explicitBaseUrl?.takeIf { it.isNotBlank() }
            ?: (source as? AnimeHttpSource)?.baseUrl?.takeIf { it.isNotBlank() }
            ?: return null
        return if (raw.startsWith("http", ignoreCase = true)) raw else "https://$raw"
    }

    private suspend fun clearSourceCookies() {
        val url = sourceUrl()?.toHttpUrlOrNull() ?: return
        val jar = Injekt.get<NetworkHelper>().cookieJar
        jar.remove(url, maxAge = 0)
        val cleanHost = url.host.removePrefix("www.")
        if (cleanHost != url.host) {
            url.newBuilder().host(cleanHost).build().let { jar.remove(it, maxAge = 0) }
        }
        jar.flush()
    }

    private suspend fun clearCache() {
        val context = requireContext().applicationContext
        Glide.get(context).clearMemory()
        LogoApi.clearCache()
        withContext(Dispatchers.IO) {
            Glide.get(context).clearDiskCache()
            Injekt.get<NetworkHelper>().client.cache?.evictAll()
            ExoplayerView.clearAllCaches()
        }
    }
}
