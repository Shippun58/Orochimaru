package ani.sanin.others.webview

import android.annotation.SuppressLint
import android.app.Application
import android.os.Build
import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import ani.sanin.R
import ani.sanin.connections.comments.AnikotoAuth
import ani.sanin.themes.ThemeManager
import ani.sanin.util.FocusEffectUtil
import ani.sanin.util.Logger
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.util.system.getSerializableExtraCompat
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

class CookieCatcher : AppCompatActivity() {
    private lateinit var webView: WebView
    private lateinit var startUrl: String
    private var captureSession = false

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ThemeManager(this).applyTheme()

        startUrl = intent.getStringExtra("url") ?: getString(R.string.cursed_yt)
        val headers = intent
            .getSerializableExtraCompat<HashMap<String, String>>("headers")
            ?: hashMapOf()
        val injectJs = intent.getStringExtra("js").orEmpty()
        captureSession = intent.getBooleanExtra("captureCsrf", false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val process = Application.getProcessName()
            if (packageName != process) WebView.setDataDirectorySuffix(process)
        }
        setContentView(R.layout.activity_cookie_catcher)
        FocusEffectUtil.applyFocusListener(findViewById(android.R.id.content))

        webView = findViewById(R.id.cookieWebview)
        findViewById<android.view.View>(R.id.cookieDone).setOnClickListener {
            captureAnikotoSession(notify = true) { signedIn ->
                if (signedIn) finish()
            }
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
                if (injectJs.isNotBlank() &&
                    (finishedUrl == startUrl || finishedUrl == "$startUrl/")
                ) {
                    view?.postDelayed({
                        view.evaluateJavascript(injectJs, null)
                        captureAnikotoSession(notify = false)
                    }, 900)
                }
                cookies?.flush()
            }
        }

        webView.loadUrl(startUrl, headers)
    }

    private fun captureAnikotoSession(
        notify: Boolean,
        onResult: ((Boolean) -> Unit)? = null,
    ) {
        if (!captureSession) {
            onResult?.invoke(true)
            return
        }
        val currentUrl = webView.url ?: startUrl
        val js = """
            (async function(){
                var domId = (window.app_vars && app_vars.user_id) ? String(app_vars.user_id) : '';
                var domMeta = document.querySelector('meta[name=csrf-token]');
                var domCsrf = domMeta ? (domMeta.content || '') : '';
                var id = domId;
                var csrf = domCsrf;
                var status = 0;
                try {
                    var response = await fetch('/home', {
                        credentials: 'same-origin',
                        cache: 'no-store',
                        headers: { 'X-Requested-With': 'XMLHttpRequest' }
                    });
                    status = response.status;
                    var html = await response.text();
                    if (!id) id = (html.match(/["']?user_id["']?\s*:\s*["']?(\d+)/) || [])[1] || '';
                    if (!csrf) {
                        var doc = new DOMParser().parseFromString(html, 'text/html');
                        var meta = doc.querySelector('meta[name=csrf-token]');
                        csrf = meta ? (meta.content || '') : '';
                    }
                } catch (error) {
                    status = 0;
                }
                return JSON.stringify({user: id, csrf: csrf, status: status});
            })()
        """.trimIndent()
        runCatching {
            webView.evaluateJavascript(js) { raw ->
                val outer = runCatching {
                    Json.parseToJsonElement(raw.orEmpty()).jsonPrimitive.content
                }.getOrNull().orEmpty()
                val obj = runCatching {
                    Json.parseToJsonElement(outer).jsonObject
                }.getOrNull()
                val user = obj?.get("user")?.jsonPrimitive?.contentOrNull.orEmpty()
                val token = obj?.get("csrf")?.jsonPrimitive?.contentOrNull.orEmpty()
                Logger.log(
                    "ANIKOTO_AUTH: webview user_id='$user' csrf=${token.length} " +
                        "status=${obj?.get("status")?.jsonPrimitive?.contentOrNull.orEmpty()}"
                )
                if (user.toLongOrNull() == null || user == "0") {
                    if (notify) toast("Not signed in yet — finish login first")
                    onResult?.invoke(false)
                    return@evaluateJavascript
                }
                AnikotoAuth.saveOrigin(currentUrl)
                AnikotoAuth.applyCookieString(
                    CookieManager.getInstance().getCookie(currentUrl).orEmpty()
                )
                AnikotoAuth.saveUserId(user)
                if (token.isNotBlank()) AnikotoAuth.saveCsrf(token) else AnikotoAuth.saveCsrf("")
                if (notify) toast("Signed in to Anikoto")
                onResult?.invoke(true)
            }
        }.onFailure {
            Logger.log(it)
            if (notify) toast("Could not read Anikoto session")
            onResult?.invoke(false)
        }
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    override fun onPause() {
        captureAnikotoSession(notify = false)
        super.onPause()
        Injekt.get<NetworkHelper>().cookieJar.flush()
    }

    override fun onDestroy() {
        Injekt.get<NetworkHelper>().cookieJar.flush()
        super.onDestroy()
    }
}
