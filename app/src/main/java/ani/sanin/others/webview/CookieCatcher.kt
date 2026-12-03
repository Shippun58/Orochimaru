package ani.sanin.others.webview

import android.annotation.SuppressLint
import android.app.Application
import android.os.Build
import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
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
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

class CookieCatcher : AppCompatActivity() {
    private lateinit var webView: WebView
    private lateinit var startUrl: String
    private var captureSession = false
    private var didInject = false
    private var pendingNotify = false
    private var pendingCallback: ((Boolean) -> Unit)? = null
    private var reloadTried = false

    private val loginLoggerJs = """
        (function(){
            if (window.__anikotoXhrLogged) return;
            window.__anikotoXhrLogged = true;
            var open = XMLHttpRequest.prototype.open;
            var send = XMLHttpRequest.prototype.send;
            XMLHttpRequest.prototype.open = function(method, url){
                this.__anikotoUrl = String(url || '');
                this.__anikotoMethod = String(method || '');
                return open.apply(this, arguments);
            };
            XMLHttpRequest.prototype.send = function(body){
                var url = this.__anikotoUrl || '';
                if (url.indexOf('auth/ajax/login') >= 0 || url.indexOf('auth/ajax/user/panel') >= 0) {
                    var request = this;
                    try { window.AnikotoBridge.log('REQ ' + this.__anikotoMethod + ' ' + url + ' bodyLen=' + String(body ? String(body).length : 0)); } catch (e) {}
                    this.addEventListener('load', function(){
                        var text = request.responseText || '';
                        var summary = '';
                        try {
                            var obj = JSON.parse(text);
                            summary = JSON.stringify({
                                status: obj.status,
                                messages: obj.messages,
                                msg: obj.msg,
                                url: obj.url,
                                resultType: typeof obj.result
                            });
                        } catch (e) {
                            summary = 'non-json len=' + text.length;
                        }
                        try { window.AnikotoBridge.log('RES ' + url + ' http=' + request.status + ' ' + summary.slice(0, 500)); } catch (e) {}
                        if (url.indexOf('auth/ajax/user/panel') >= 0) {
                            try {
                                var parsed = JSON.parse(text);
                                var userId = parsed && parsed.result && parsed.result.user ? String(parsed.result.user.id || '') : '';
                                if (userId && userId !== '0') {
                                    var meta = document.querySelector('meta[name=csrf-token]');
                                    window.AnikotoBridge.onSession(userId, meta ? (meta.content || '') : '', String(request.status));
                                }
                            } catch (e) {}
                        }
                        if (url.indexOf('auth/ajax/login') >= 0 && request.status === 200) {
                            try {
                                var parsed = JSON.parse(text);
                                if (parsed.status === 200 && !parsed.url) {
                                    setTimeout(function(){ location.reload(); }, 1200);
                                }
                            } catch (e) {}
                        }
                    });
                    this.addEventListener('error', function(){
                        try { window.AnikotoBridge.log('ERR ' + url); } catch (e) {}
                    });
                }
                return send.apply(this, arguments);
            };
        })()
    """.trimIndent()

    @SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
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
        webView.addJavascriptInterface(SessionBridge(), "AnikotoBridge")
        findViewById<android.view.View>(R.id.cookieDone).setOnClickListener {
            reloadTried = false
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
            override fun onReceivedHttpError(
                view: WebView?,
                request: WebResourceRequest?,
                errorResponse: WebResourceResponse?,
            ) {
                super.onReceivedHttpError(view, request, errorResponse)
                Logger.log(
                    "ANIKOTO_WEBVIEW: HTTP_ERROR ${request?.url} ${errorResponse?.statusCode}"
                )
            }

            override fun onPageFinished(view: WebView?, finishedUrl: String?) {
                super.onPageFinished(view, finishedUrl)
                view?.evaluateJavascript(loginLoggerJs, null)
                if (!didInject && injectJs.isNotBlank() &&
                    (finishedUrl == startUrl || finishedUrl == "$startUrl/")
                ) {
                    didInject = true
                    view?.postDelayed({
                        view.evaluateJavascript(injectJs, null)
                        captureAnikotoSession(notify = false)
                    }, 900)
                }
                if (reloadTried && pendingCallback != null) {
                    view?.postDelayed({
                        captureAnikotoSession(pendingNotify, pendingCallback)
                    }, 600)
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
        pendingNotify = notify
        pendingCallback = onResult
        if (!captureSession) {
            onResult?.invoke(true)
            pendingCallback = null
            return
        }
        val js = """
            (function(){
                var id = (window.app_vars && app_vars.user_id) ? String(app_vars.user_id) : '';
                var meta = document.querySelector('meta[name=csrf-token]');
                var csrf = meta ? (meta.content || '') : '';
                var status = 0;
                var done = false;
                function finish(){
                    if (done) return;
                    done = true;
                    window.AnikotoBridge.onSession(id, csrf, String(status));
                }
                setTimeout(finish, 5000);
                try {
                    fetch('/auth/ajax/user/panel', {
                        credentials: 'same-origin',
                        cache: 'no-store',
                        headers: { 'X-Requested-With': 'XMLHttpRequest' }
                    }).then(function(response){
                        status = response.status;
                        return response.text();
                    }).then(function(text){
                        try {
                            var parsed = JSON.parse(text);
                            if (!id && parsed && parsed.result && parsed.result.user) {
                                id = String(parsed.result.user.id || '');
                            }
                        } catch (e) {}
                        if (!csrf) csrf = window.csrfToken || '';
                        finish();
                    }).catch(function(){ finish(); });
                } catch (error) {
                    finish();
                }
            })()
        """.trimIndent()
        runCatching {
            webView.evaluateJavascript(js, null)
        }.onFailure {
            Logger.log(it)
            if (notify) toast("Could not read Anikoto session")
            pendingCallback?.invoke(false)
            pendingCallback = null
        }
    }

    private inner class SessionBridge {
        @JavascriptInterface
        fun onSession(user: String?, csrf: String?, status: String?) {
            runOnUiThread { handleSessionResult(user.orEmpty(), csrf.orEmpty(), status.orEmpty()) }
        }

        @JavascriptInterface
        fun log(message: String?) {
            val clean = message.orEmpty().take(600)
            runOnUiThread { Logger.log("ANIKOTO_WEBVIEW: $clean") }
        }
    }

    private fun handleSessionResult(user: String, token: String, status: String) {
        Logger.log("ANIKOTO_AUTH: webview user_id='$user' csrf=${token.length} status=$status")
        if (user.toLongOrNull() == null || user == "0") {
            if (pendingNotify && !reloadTried) {
                reloadTried = true
                toast("Checking session...")
                webView.reload()
                return
            }
            if (pendingNotify) toast("Not signed in yet — finish login first")
            pendingCallback?.invoke(false)
            pendingCallback = null
            return
        }
        val currentUrl = webView.url ?: startUrl
        val cookieNames = CookieManager.getInstance().getCookie(currentUrl)
            .orEmpty().split(';').map { it.substringBefore('=').trim() }
            .filter { it.isNotBlank() }.distinct()
        Logger.log("ANIKOTO_AUTH: cookie names=${cookieNames.joinToString()}")
        AnikotoAuth.saveOrigin(currentUrl)
        AnikotoAuth.applyCookieString(CookieManager.getInstance().getCookie(currentUrl).orEmpty())
        AnikotoAuth.saveUserId(user)
        if (token.isNotBlank()) AnikotoAuth.saveCsrf(token) else AnikotoAuth.saveCsrf("")
        if (pendingNotify) toast("Signed in to Anikoto")
        pendingCallback?.invoke(true)
        pendingCallback = null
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
