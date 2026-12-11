package ani.sanin.media.comments

import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import ani.sanin.App
import ani.sanin.connections.comments.AnikotoAuth
import ani.sanin.connections.comments.AnikotoAPI
import ani.sanin.util.Logger
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.coroutines.resume

object AnikotoWebViewActions {
    private val handler = Handler(Looper.getMainLooper())
    private var webView: WebView? = null
    private var ready = false
    private val waiters = mutableListOf<(WebView) -> Unit>()
    private var nextRequestId = 1
    private val pending = mutableMapOf<Int, (String) -> Unit>()

    private suspend fun session(): WebView = withTimeout(20_000) {
        suspendCancellableCoroutine { cont ->
            handler.post {
                val current = webView
                if (current != null && ready) {
                    cont.resume(current)
                    return@post
                }
                waiters.add { view -> cont.resume(view) }
                if (current == null) {
                    val view = WebView(App.instance!!)
                    view.settings.javaScriptEnabled = true
                    view.settings.domStorageEnabled = true
                    view.settings.databaseEnabled = true
                    view.settings.userAgentString = AnikotoAPI.USER_AGENT
                    view.addJavascriptInterface(ActionBridge(), "AnikotoActionBridge")
                    view.webViewClient = object : WebViewClient() {
                        override fun onPageFinished(view: WebView?, url: String?) {
                            super.onPageFinished(view, url)
                            if (ready || url == null || !url.startsWith(AnikotoAuth.origin())) return
                            ready = true
                            val target = view ?: return
                            waiters.toList().forEach { it(target) }
                            waiters.clear()
                        }
                    }
                    webView = view
                    view.loadUrl("${AnikotoAuth.origin()}/home")
                }
            }
        }
    }

    private class ActionBridge {
        @JavascriptInterface
        fun onResult(id: Int, raw: String?) {
            handler.post {
                pending.remove(id)?.invoke(raw.orEmpty())
            }
        }
    }

    suspend fun post(path: String, fields: Map<String, String>): Boolean {
        val view = runCatching { session() }.getOrNull() ?: return false
        val requestId = nextRequestId++
        val allFields = fields.toMutableMap()
        if (allFields["_csrfToken"].isNullOrBlank()) {
            allFields["_csrfToken"] = AnikotoAuth.csrf()
        }
        // Field names only - never log the token or comment content.
        Logger.log("ANIKOTO_AUTH: posting $path fields=${allFields.keys.sorted().joinToString()}")
        val payload = Json.encodeToString(allFields)
        val js = """
            (function(){
                var id = $requestId;
                var data = $payload;
                var params = new URLSearchParams(data);
                fetch('$path', {
                    method: 'POST',
                    credentials: 'same-origin',
                    headers: {
                        'Content-Type': 'application/x-www-form-urlencoded',
                        'X-Requested-With': 'XMLHttpRequest'
                    },
                    body: params.toString()
                }).then(function(response){
                    return response.text().then(function(text){
                        window.AnikotoActionBridge.onResult(id, JSON.stringify({
                            code: response.status,
                            text: text
                        }));
                    });
                }).catch(function(error){
                    window.AnikotoActionBridge.onResult(id, JSON.stringify({
                        code: 0,
                        text: String(error)
                    }));
                });
            })()
        """.trimIndent()
        val raw = runCatching {
            withTimeout(20_000) {
                suspendCancellableCoroutine<String?> { cont ->
                    pending[requestId] = { value -> cont.resume(value) }
                    handler.post { view.evaluateJavascript(js, null) }
                }
            }
        }.getOrNull() ?: run {
            pending.remove(requestId)
            return false
        }
        val parsed = runCatching {
            Json.parseToJsonElement(raw).jsonObject
        }.getOrNull() ?: run {
            Logger.log("ANIKOTO_AUTH: action parse failed ${raw.take(200)}")
            return false
        }
        val code = parsed["code"]?.jsonPrimitive?.content.orEmpty()
        val text = parsed["text"]?.jsonPrimitive?.content.orEmpty()
        val statusNode = runCatching {
            Json.parseToJsonElement(text).jsonObject["status"]?.jsonPrimitive
        }.getOrNull()
        val statusValue = statusNode?.content.orEmpty()
        val status = statusNode?.booleanOrNull == true ||
            statusNode?.intOrNull?.let { it != 0 } == true ||
            statusValue.equals("200", ignoreCase = true) ||
            statusValue.equals("true", ignoreCase = true)
        Logger.log("ANIKOTO_AUTH: action $path code=$code status=$status text=${text.take(200)}")
        return status
    }
}
