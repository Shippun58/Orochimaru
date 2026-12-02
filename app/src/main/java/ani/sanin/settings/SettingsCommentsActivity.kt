package ani.sanin.settings

import android.content.Intent
import android.os.Bundle
import android.view.ViewGroup
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.lifecycle.lifecycleScope
import ani.sanin.R
import ani.sanin.connections.comments.AnikotoAuth
import ani.sanin.databinding.ActivitySettingsSubscreenBinding
import ani.sanin.databinding.ItemSettingsAnikotoBinding
import ani.sanin.initActivity
import ani.sanin.navBarHeight
import ani.sanin.others.webview.CookieCatcher
import ani.sanin.settings.saving.PrefManager
import ani.sanin.settings.saving.PrefName
import ani.sanin.snackString
import ani.sanin.statusBarHeight
import ani.sanin.themes.ThemeManager
import ani.sanin.util.customAlertDialog
import kotlinx.coroutines.launch

class SettingsCommentsActivity : AppCompatActivity() {
    private lateinit var binding: ActivitySettingsSubscreenBinding
    private lateinit var anikoto: ItemSettingsAnikotoBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ThemeManager(this).applyTheme()
        initActivity(this)
        binding = ActivitySettingsSubscreenBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.subscreenContainer.updateLayoutParams<ViewGroup.MarginLayoutParams> {
            topMargin = statusBarHeight
            bottomMargin = navBarHeight
        }
        binding.subscreenBack.setOnClickListener { onBackPressedDispatcher.onBackPressed() }
        binding.subscreenTitle.text = "Comments"
        binding.subscreenSubtitle.text = "Sources & community accounts"
        binding.subscreenSubtitle.isVisible = true
        binding.subscreenIcon.setImageResource(R.drawable.ic_round_comment_24)

        SubscreenBuilder.build(
            this,
            binding.subscreenContent,
            listOf(
                SubscreenBuilder.Section(
                    title = "Sources",
                    iconRes = R.drawable.ic_round_comment_24,
                    entries = listOf(
                        SubscreenBuilder.Entry(
                            title = "Comment sources",
                            desc = "Choose where comments load from",
                            iconRes = R.drawable.ic_round_filter_list_24,
                            onClick = { showCommentsDialog() },
                        ),
                    ),
                ),
            ),
        )

        anikoto = ItemSettingsAnikotoBinding.inflate(layoutInflater, binding.subscreenContent, false)
        binding.subscreenContent.addView(anikoto.root)
        refreshAnikotoCard()

        anikoto.anikotoWebSignIn.setOnClickListener {
            startActivity(
                Intent(this, CookieCatcher::class.java)
                    .putExtra("url", "${AnikotoAuth.origin()}/home")
                    .putExtra("captureCsrf", true)
                    .putExtra(
                        "js",
                        "if (window.jQuery && jQuery('#sign').length) { jQuery('#sign').modal('show'); }",
                    )
            )
        }
        anikoto.anikotoCookieApply.setOnClickListener {
            val raw = anikoto.anikotoCookieInput.text?.toString().orEmpty()
            if (raw.isBlank()) {
                snackString("No cookies entered")
                return@setOnClickListener
            }
            AnikotoAuth.applyCookieString(raw)
            lifecycleScope.launch {
                AnikotoAuth.refreshCsrf()
                refreshAnikotoCard()
                snackString("Anikoto cookies saved")
            }
        }
        anikoto.anikotoSignOut.setOnClickListener {
            AnikotoAuth.clear()
            refreshAnikotoCard()
            snackString("Signed out of Anikoto")
        }
    }

    override fun onResume() {
        super.onResume()
        val saved = AnikotoAuth.saveCookiesFromWebView()
        if (saved.isNotBlank() && AnikotoAuth.csrf().isBlank() && AnikotoAuth.userId().isBlank()) {
            lifecycleScope.launch { AnikotoAuth.refreshCsrf() }
        }
        if (::anikoto.isInitialized) refreshAnikotoCard()
    }

    private fun refreshAnikotoCard() {
        val loggedIn = AnikotoAuth.isLoggedIn()
        anikoto.anikotoStatus.text = getString(
            if (loggedIn) R.string.anikoto_signed_in else R.string.anikoto_not_signed_in
        )
        anikoto.anikotoSignOut.isVisible = loggedIn
        val saved = AnikotoAuth.cookieString()
        if (anikoto.anikotoCookieInput.text?.toString() != saved) {
            anikoto.anikotoCookieInput.setText(saved)
        }
    }

    private fun showCommentsDialog() {
        val saninChecked = PrefManager.getVal<Int>(PrefName.CommentsEnabled) == 1
        val anikotoChecked = PrefManager.getVal<Int>(PrefName.AnikotoCommentsEnabled) == 1
        val items = arrayOf("Sanin", "Anikoto")
        val checked = booleanArrayOf(saninChecked, anikotoChecked)
        customAlertDialog().apply {
            setTitle("Comment sources")
            multiChoiceItems(items, checked) { result ->
                for (i in result.indices) checked[i] = result[i]
            }
            setPosButton("OK") {
                PrefManager.setVal(PrefName.CommentsEnabled, if (checked[0]) 1 else 2)
                PrefManager.setVal(PrefName.AnikotoCommentsEnabled, if (checked[1]) 1 else 0)
            }
            setNegButton("Cancel")
        }.show()
    }
}
