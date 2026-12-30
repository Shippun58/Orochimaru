package ani.sanin.settings

import android.os.Bundle
import android.view.ViewGroup
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.LinearLayout
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.updateLayoutParams
import ani.sanin.R
import ani.sanin.getThemeColor
import ani.sanin.initActivity
import ani.sanin.navBarHeight
import ani.sanin.openLinkInBrowser
import ani.sanin.statusBarHeight
import ani.sanin.themes.ThemeManager
import com.google.android.material.button.MaterialButton

class PfpLibraryActivity : AppCompatActivity() {
    private lateinit var webView: WebView
    private lateinit var backCallback: OnBackPressedCallback

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ThemeManager(this).applyTheme()
        initActivity(this)

        val density = resources.displayMetrics.density
        val pad = (12 * density).toInt()
        val surface = getThemeColor(R.attr.colorSurfaceVariant)
        val onSurface = getThemeColor(R.attr.colorOnSurface)
        val primary = getThemeColor(R.attr.colorPrimary)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(surface)
        }
        val tabs = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(pad, pad, pad, pad)
        }
        val sources = listOf(
            "PFPs" to "https://discordpfp.gg",
            "Banners" to "https://discordpfp.gg/banners",
            "Matching" to "https://discordpfp.gg/pfps/matching"
        )
        webView = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.cacheMode = WebSettings.LOAD_DEFAULT
            webViewClient = WebViewClient()
        }
        backCallback = object : OnBackPressedCallback(false) {
            override fun handleOnBackPressed() {
                if (webView.canGoBack()) webView.goBack()
                else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        }
        onBackPressedDispatcher.addCallback(this, backCallback)
        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val host = request?.url?.host.orEmpty()
                if (host == "discordpfp.gg" || host.endsWith(".discordpfp.gg") || host == "cdn.pfps.gg") {
                    return false
                }
                openLinkInBrowser(request?.url.toString())
                return true
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                backCallback.isEnabled = webView.canGoBack()
            }
        }

        sources.forEachIndexed { index, (label, url) ->
            val button = MaterialButton(this).apply {
                text = label
                isAllCaps = false
                setTextColor(if (index == 0) getThemeColor(R.attr.colorOnPrimary) else onSurface)
                setBackgroundColor(if (index == 0) primary else surface)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    rightMargin = if (index < sources.size - 1) pad else 0
                }
                setOnClickListener {
                    for (i in 0 until tabs.childCount) {
                        val b = tabs.getChildAt(i) as MaterialButton
                        b.setBackgroundColor(if (i == index) primary else surface)
                        b.setTextColor(if (i == index) getThemeColor(R.attr.colorOnPrimary) else onSurface)
                    }
                    webView.loadUrl(url)
                }
            }
            tabs.addView(button)
        }
        root.addView(tabs)
        root.addView(webView, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        ))
        setContentView(root)
        root.updateLayoutParams<ViewGroup.MarginLayoutParams> {
            topMargin = statusBarHeight
            bottomMargin = navBarHeight
        }
        webView.loadUrl(sources[0].second)
    }
}
