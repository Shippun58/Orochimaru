package ani.sanin.others.webview

import android.annotation.SuppressLint
import android.app.Application
import android.app.UiModeManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.ImageButton
import android.widget.ProgressBar
import android.widget.Toast
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.isVisible
import ani.sanin.R
import ani.sanin.connections.comments.AnikotoAuth
import ani.sanin.themes.ThemeManager
import ani.sanin.util.FocusEffectUtil
import ani.sanin.util.Logger
import com.google.android.material.button.MaterialButton
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.util.system.getSerializableExtraCompat
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

class CookieCatcher : AppCompatActivity() {
    private lateinit var webView: WebView
    private lateinit var cookieUrl: TextView
    private lateinit var cookieProgress: ProgressBar
    private lateinit var cookieCursor: DpadCursorOverlay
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

        webView = findViewById(R.id.cookieWebview)
        cookieUrl = findViewById(R.id.cookieUrl)
        cookieProgress = findViewById(R.id.cookieProgress)
        cookieCursor = findViewById(R.id.cookieCursor)
        cookieUrl.text = startUrl

        val logo = findViewById<ImageButton>(R.id.cookieLogo)
        val backButton = findViewById<ImageButton>(R.id.cookieBack)
        val forwardButton = findViewById<ImageButton>(R.id.cookieForward)
        val syncButton = findViewById<MaterialButton>(R.id.cookieSync)
        val doneButton = findViewById<MaterialButton>(R.id.cookieDone)
        val navButtons = listOf(logo, backButton, forwardButton, syncButton)

        logo.setOnClickListener { finish() }
        backButton.setOnClickListener { if (webView.canGoBack()) webView.goBack() }
        forwardButton.setOnClickListener { if (webView.canGoForward()) webView.goForward() }
        syncButton.setOnClickListener { syncCookies(manual = true) }
        doneButton.setOnClickListener {
            reloadTried = false
            if (captureSession) {
                captureAnikotoSession(notify = true) { signedIn ->
                    if (signedIn) {
                        flushCookies()
                        finish()
                    }
                }
            } else {
                flushCookies()
                toast("Cookies synced")
                finish()
            }
        }

        navButtons.forEach { FocusEffectUtil.applyFocusListener(it) }
        FocusEffectUtil.applyFocusListener(doneButton, cornerRadiusPx = 14f * resources.displayMetrics.density)
        wireHorizontalFocus(navButtons)
        navButtons.forEach { it.nextFocusDownId = R.id.cookieWebview }
        webView.nextFocusUpId = syncButton.id
        webView.nextFocusDownId = doneButton.id
        doneButton.nextFocusUpId = R.id.cookieWebview
        doneButton.nextFocusLeftId = doneButton.id
        doneButton.nextFocusRightId = doneButton.id
        webView.setOnKeyListener { _, keyCode, event ->
            if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
            val atTop = webView.scrollY <= 0
            val atBottom = webView.scrollY + webView.height >= webView.contentHeight - 8
            when {
                keyCode == KeyEvent.KEYCODE_DPAD_UP && atTop -> {
                    syncButton.requestFocus()
                    true
                }
                keyCode == KeyEvent.KEYCODE_DPAD_DOWN && atBottom -> {
                    doneButton.requestFocus()
                    true
                }
                else -> false
            }
        }
        onBackPressedDispatcher.addCallback(this, object : androidx.activity.OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (webView.canGoBack()) webView.goBack() else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })

        val uiMode = getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
        backButton.isEnabled = false
        forwardButton.isEnabled = false
        if (uiMode?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION) {
            findViewById<TextView>(R.id.cookieHint).text =
                "Cookies sync automatically. D-pad scrolls, center selects."
        }

        webView.addJavascriptInterface(SessionBridge(), "AnikotoBridge")

        val cookies: CookieManager? = Injekt.get<NetworkHelper>().cookieJar.manager
        cookies?.setAcceptThirdPartyCookies(webView, true)

        webView.apply {
            settings.javaScriptEnabled = true
            settings.databaseEnabled = true
            settings.domStorageEnabled = true
        }
        webView.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                cookieProgress.isVisible = newProgress in 1..99
                cookieProgress.progress = newProgress
            }
            override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                backButton.isEnabled = view?.canGoBack() == true
                forwardButton.isEnabled = view?.canGoForward() == true
            }
        }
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
                cookieProgress.isVisible = false
                cookieUrl.text = finishedUrl?.takeIf { it.isNotBlank() } ?: startUrl
                backButton.isEnabled = view?.canGoBack() == true
                forwardButton.isEnabled = view?.canGoForward() == true
                view?.evaluateJavascript(loginLoggerJs, null)
                if (view != null) ani.sanin.util.WebViewCaptchaAssist.inject(view)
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
                flushCookies()
            }
        }

        webView.loadUrl(startUrl, headers)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        super.dispatchKeyEvent(event)

    private fun wireHorizontalFocus(views: List<View>) {
        views.forEachIndexed { index, view ->
            if (view.id == View.NO_ID) view.id = View.generateViewId()
            view.nextFocusLeftId = if (index > 0) views[index - 1].id else view.id
            view.nextFocusRightId = if (index < views.lastIndex) views[index + 1].id else view.id
            view.nextFocusUpId = view.id
        }
    }

    private fun flushCookies() {
        val currentUrl = webView.url ?: startUrl
        val cookieHeader = CookieManager.getInstance().getCookie(currentUrl).orEmpty()
        val count = cookieHeader.split(';').count { it.contains('=') }
        Injekt.get<NetworkHelper>().cookieJar.flush()
        Logger.log("COOKIE_BRIDGE: flushed $count cookies for $currentUrl")
    }

    private fun syncCookies(manual: Boolean) {
        if (captureSession) {
            captureAnikotoSession(notify = manual) { ok ->
                if (manual) toast(if (ok) "Cookies synced" else "Sync failed")
            }
            return
        }
        flushCookies()
        if (manual) toast("Cookies synced")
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
        flushCookies()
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
