package ani.sanin.others.webview

import android.annotation.SuppressLint
import android.app.Application
import android.os.Build
import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.appcompat.app.AppCompatActivity
import ani.sanin.R
import ani.sanin.connections.comments.AnikotoAuth
import ani.sanin.themes.ThemeManager
import ani.sanin.util.FocusEffectUtil
import ani.sanin.util.Logger
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.util.system.getSerializableExtraCompat
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

class CookieCatcher : AppCompatActivity() {
    private lateinit var webView: WebView
    private var captureCsrf = false

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ThemeManager(this).applyTheme()

        val url = intent.getStringExtra("url") ?: getString(R.string.cursed_yt)
        val headers = intent
            .getSerializableExtraCompat<HashMap<String, String>>("headers")
            ?: hashMapOf()
        val injectJs = intent.getStringExtra("js").orEmpty()
        captureCsrf = intent.getBooleanExtra("captureCsrf", false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val process = Application.getProcessName()
            if (packageName != process) WebView.setDataDirectorySuffix(process)
        }
        setContentView(R.layout.activity_cookie_catcher)
        FocusEffectUtil.applyFocusListener(findViewById(android.R.id.content))

        webView = findViewById(R.id.cookieWebview)
        findViewById<android.view.View>(R.id.cookieDone).setOnClickListener {
            captureAnikotoCsrf()
            Injekt.get<NetworkHelper>().cookieJar.flush()
            finish()
        }

        val cookies: CookieManager? = Injekt.get<NetworkHelper>().cookieJar.manager
        cookies?.setAcceptThirdPartyCookies(webView, true)

        webView.apply {
            settings.javaScriptEnabled = true
            settings.databaseEnabled = true
            settings.domStorageEnabled = true
        }
        WebView.setWebContentsDebuggingEnabled(true)
        webView.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, finishedUrl: String?) {
                super.onPageFinished(view, finishedUrl)

                if (captureCsrf && !finishedUrl.isNullOrBlank()) {
                    AnikotoAuth.saveOrigin(finishedUrl)
                }
                if (injectJs.isNotBlank() &&
                    (finishedUrl == url || finishedUrl == "$url/")
                ) {
                    view?.postDelayed({
                        view.evaluateJavascript(injectJs, null)
                        captureAnikotoCsrf()
                    }, 800)
                }
                cookies?.flush()
            }
        }

        webView.loadUrl(url, headers)
    }

    private fun captureAnikotoCsrf() {
        if (!captureCsrf) return
        runCatching {
            webView.evaluateJavascript(
                "(function(){var t=document.querySelector('meta[name=csrf-token]');return t?t.content:'';})()",
            ) { result ->
                AnikotoAuth.saveCsrf(result.orEmpty())
                Logger.log("ANIKOTO_AUTH: webview csrf raw=$result")
            }
            webView.evaluateJavascript(
                "(function(){return window.app_vars&&app_vars.user_id?String(app_vars.user_id):'null';})()",
            ) { result ->
                Logger.log("ANIKOTO_AUTH: webview user_id=$result")
                if (!result.isNullOrBlank() && result.trim('"') != "null") {
                    AnikotoAuth.saveUserId(result)
                }
            }
        }
    }

    override fun onPause() {
        captureAnikotoCsrf()
        super.onPause()
        Injekt.get<NetworkHelper>().cookieJar.flush()
    }

    override fun onDestroy() {
        captureAnikotoCsrf()
        Injekt.get<NetworkHelper>().cookieJar.flush()
        super.onDestroy()
    }
}
