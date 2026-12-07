package ani.sanin.settings

import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.inputmethod.EditorInfo
import android.view.ViewGroup
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.updateLayoutParams
import androidx.documentfile.provider.DocumentFile
import ani.sanin.R
import ani.sanin.databinding.ActivitySettingsSubscreenBinding
import ani.sanin.databinding.DialogUserAgentBinding
import ani.sanin.initActivity
import ani.sanin.navBarHeight
import ani.sanin.restartApp
import ani.sanin.savePrefsToDownloads
import ani.sanin.settings.saving.PrefManager
import ani.sanin.settings.saving.PrefName
import ani.sanin.settings.saving.internal.Location
import ani.sanin.settings.saving.internal.PreferenceKeystore
import ani.sanin.settings.saving.internal.PreferencePackager
import ani.sanin.statusBarHeight
import ani.sanin.themes.ThemeManager
import ani.sanin.toast
import ani.sanin.util.TvKeyboardUtil
import ani.sanin.util.customAlertDialog

class SettingsCommonActivity : AppCompatActivity() {
    private lateinit var binding: ActivitySettingsSubscreenBinding

    private val importLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try {
                val jsonString = contentResolver.openInputStream(uri)?.readBytes() ?: throw Exception("Error reading file")
                val name = DocumentFile.fromSingleUri(this, uri)?.name ?: "settings"
                if (name.endsWith(".sani")) {
                    passwordDialog(false) { password ->
                        if (password != null) {
                            val salt = jsonString.copyOfRange(0, 16)
                            val encrypted = jsonString.copyOfRange(16, jsonString.size)
                            val decrypted = try { PreferenceKeystore.decryptWithPassword(password, encrypted, salt) }
                            catch (e: Exception) { toast(getString(R.string.incorrect_password)); return@passwordDialog }
                            if (PreferencePackager.unpack(decrypted)) restartApp()
                        } else toast(getString(R.string.password_cannot_be_empty))
                    }
                } else if (name.endsWith(".ani")) {
                    if (PreferencePackager.unpack(jsonString.toString(Charsets.UTF_8))) restartApp()
                } else toast(getString(R.string.unknown_file_type))
            } catch (e: Exception) { e.printStackTrace(); toast(getString(R.string.error_importing_settings)) }
        }
    }

    private val dnsNames = arrayOf(
        "None", "Cloudflare", "Google", "AdGuard", "Quad9",
        "AliDNS", "DNSPod", "360", "Quad101", "Mullvad",
        "Controld", "Njalla", "Shecan", "Libre",
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ThemeManager(this).applyTheme()
        initActivity(this)
        binding = ActivitySettingsSubscreenBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.subscreenContainer.updateLayoutParams<ViewGroup.MarginLayoutParams> {
            topMargin = statusBarHeight; bottomMargin = navBarHeight
        }
        binding.subscreenBack.setOnClickListener { onBackPressedDispatcher.onBackPressed() }
        binding.subscreenTitle.text = "Network & Data"
        binding.subscreenSubtitle.text = "Connection, behavior & backup"
        binding.subscreenIcon.setImageResource(R.drawable.ic_set_dns)

        val dohEnabled = PrefManager.getVal<Boolean>(PrefName.EnableDoh)
        val dnsIndex = PrefManager.getVal<Int>(PrefName.DohProvider).coerceIn(0, dnsNames.lastIndex)
        val customDoh = PrefManager.getVal<String>(PrefName.CustomDohUrl).trim()
        val dnsLabel = if (customDoh.isNotEmpty()) {
            customDoh
        } else if (dnsIndex == 0) {
            "Cloudflare (default)"
        } else {
            dnsNames[dnsIndex]
        }

        SubscreenBuilder.build(this, binding.subscreenContent, listOf(
            SubscreenBuilder.Section("Connection", R.drawable.ic_set_dns, entries = listOf(
                SubscreenBuilder.Entry(
                    title = "User Agent",
                    desc = "Custom HTTP identity string",
                    iconRes = R.drawable.ic_set_user_agent,
                    onClick = { showUserAgentDialog() },
                ),
                SubscreenBuilder.Entry(
                    title = "Verify TLS Certificates",
                    desc = "Keep HTTPS certificate validation enabled",
                    iconRes = R.drawable.ic_shield,
                    switch = PrefManager.getVal<Boolean>(PrefName.VerifyTlsCertificates) to {
                        PrefManager.setVal(PrefName.VerifyTlsCertificates, it)
                        restartApp()
                    },
                ),
            )),

            SubscreenBuilder.Section("DNS", R.drawable.ic_set_dns, entries = listOf(
                SubscreenBuilder.Entry(
                    title = "DNS over HTTPS",
                    desc = if (dohEnabled) dnsLabel else "System DNS (default)",
                    iconRes = R.drawable.ic_set_dns,
                    switch = dohEnabled to {
                        PrefManager.setVal(PrefName.EnableDoh, it)
                        restartApp()
                    },
                ),
                SubscreenBuilder.Entry(
                    title = "DNS Provider",
                    desc = dnsLabel,
                    iconRes = R.drawable.ic_round_dns_24,
                    isEnabled = dohEnabled,
                    choice = SubscreenBuilder.Choice(
                        title = "DNS Provider",
                        options = dnsNames.drop(1).toTypedArray(),
                        currentIndex = (dnsIndex - 1).coerceAtLeast(0),
                    ) { idx ->
                        PrefManager.setVal(PrefName.DohProvider, idx + 1)
                        PrefManager.removeVal(PrefName.CustomDohUrl)
                        restartApp()
                    },
                ),
                SubscreenBuilder.Entry(
                    title = "Custom DoH URL",
                    desc = customDoh.ifEmpty { "Optional custom DNS-over-HTTPS endpoint" },
                    iconRes = R.drawable.ic_round_dns_24,
                    isEnabled = dohEnabled,
                    onClick = { showCustomDohDialog() },
                ),
            )),

            SubscreenBuilder.Section("Proxy", R.drawable.swap_horizontal_circle_24, entries = listOf(
                SubscreenBuilder.Entry(
                    title = getString(R.string.proxy),
                    desc = getString(R.string.proxy_desc),
                    iconRes = R.drawable.swap_horizontal_circle_24,
                    switch = PrefManager.getVal<Boolean>(PrefName.EnableSocks5Proxy) to {
                        PrefManager.setVal(PrefName.EnableSocks5Proxy, it); restartApp()
                    },
                ),
                SubscreenBuilder.Entry(
                    title = getString(R.string.proxy_setup),
                    desc = getString(R.string.proxy_setup_desc),
                    iconRes = R.drawable.lan_24,
                    onClick = { ProxyDialogFragment().show(supportFragmentManager, "dialog") },
                ),
            )),

            SubscreenBuilder.Section("Backup & Restore", R.drawable.ic_set_backup, entries = listOf(
                SubscreenBuilder.Entry(
                    title = "Export Settings",
                    desc = "Save config to downloads folder",
                    iconRes = R.drawable.ic_set_backup,
                    onClick = { savePrefsToDownloads("SaninSettings", PrefManager.exportAllPrefs(listOf(Location.General, Location.UI, Location.Player)), this@SettingsCommonActivity) },
                ),
                SubscreenBuilder.Entry(
                    title = "Import Settings",
                    desc = "Load config from file",
                    iconRes = R.drawable.ic_set_backup,
                    onClick = { importLauncher.launch(arrayOf("application/json", "application/octet-stream")) },
                ),
            )),

        ))
    }

    private fun showCustomDohDialog() {
        val dialogView = DialogUserAgentBinding.inflate(layoutInflater)
        TvKeyboardUtil.setupTvInput(dialogView.userAgentTextBox)
        dialogView.userAgentTextBox.setText(PrefManager.getVal<String>(PrefName.CustomDohUrl))
        dialogView.userAgentTextBox.hint = "https://cloudflare-dns.com/dns-query"
        customAlertDialog().apply {
            setTitle("Custom DoH URL")
            setCustomView(dialogView.root)
            setPosButton(R.string.ok) {
                PrefManager.setVal(PrefName.CustomDohUrl, dialogView.userAgentTextBox.text?.toString()?.trim().orEmpty())
                restartApp()
            }
            setNeutralButton(R.string.reset) {
                PrefManager.removeVal(PrefName.CustomDohUrl)
                restartApp()
            }
            setNegButton(R.string.cancel)
        }.show()
    }

    private fun showUserAgentDialog() {
        val dialogView = DialogUserAgentBinding.inflate(layoutInflater)
        TvKeyboardUtil.setupTvInput(dialogView.userAgentTextBox)
        dialogView.userAgentTextBox.setText(PrefManager.getVal<String>(PrefName.DefaultUserAgent))
        customAlertDialog().apply {
            setTitle(R.string.user_agent)
            setCustomView(dialogView.root)
            setPosButton(R.string.ok) { PrefManager.setVal(PrefName.DefaultUserAgent, dialogView.userAgentTextBox.text.toString()) }
            setNeutralButton(R.string.reset) { PrefManager.removeVal(PrefName.DefaultUserAgent); dialogView.userAgentTextBox.setText("") }
            setNegButton(R.string.cancel)
        }.show()
    }

    private fun passwordDialog(isExporting: Boolean, callback: (CharArray?) -> Unit) {
        val password = CharArray(16).apply { fill('0') }
        val dialogView = DialogUserAgentBinding.inflate(layoutInflater)
        TvKeyboardUtil.setupTvInput(dialogView.userAgentTextBox)
        val box = dialogView.userAgentTextBox
        box.hint = getString(R.string.password); box.setSingleLine()
        val dialog = AlertDialog.Builder(this, R.style.MyPopup)
            .setTitle(getString(R.string.enter_password)).setView(dialogView.root)
            .setPositiveButton(R.string.ok, null)
            .setNegativeButton(R.string.cancel) { d, _ -> password.fill('0'); d.dismiss(); callback(null) }.create()
        fun handleOk() {
            if (box.text?.isNotBlank() == true) { box.text?.toString()?.trim()?.toCharArray(password); dialog.dismiss(); callback(password) }
            else toast(getString(R.string.password_cannot_be_empty))
        }
        box.setOnEditorActionListener { _, id, _ -> if (id == EditorInfo.IME_ACTION_DONE) { handleOk(); true } else false }
        dialogView.subtitle.visibility = android.view.View.VISIBLE
        if (!isExporting) dialogView.subtitle.text = getString(R.string.enter_password_to_decrypt_file)
        dialog.window?.apply { setDimAmount(0.8f); TvKeyboardUtil.retainWindowFocus(this) }
        dialog.show()
        FontManager.observeWindow(dialog.window)
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { handleOk() }
    }
}
