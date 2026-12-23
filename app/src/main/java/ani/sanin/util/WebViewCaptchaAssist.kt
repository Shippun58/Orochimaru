package ani.sanin.util

import android.webkit.JsResult
import android.webkit.WebChromeClient
import android.webkit.WebView

object WebViewCaptchaAssist {
    private const val SCRIPT = """
(function(){
  if (window.__saninCaptchaAssist) return;
  window.__saninCaptchaAssist = true;
  var consent = /accept(\s+all)?|allow(\s+all)?|agree|i agree|got it|done|continue|close|ok|confirm|cookie|privacy/i;
  function act(){
    var nodes = document.querySelectorAll('button,a,input[type=button],input[type=submit],[role=button],div,span');
    for (var i=0;i<nodes.length;i++){
      var e = nodes[i];
      var t = (e.innerText || e.value || e.getAttribute('aria-label') || '').trim();
      var meta = (e.className || '') + ' ' + (e.id || '') + ' ' + t;
      if (t.length < 28 && consent.test(t) && /cookie|consent|privacy|done|accept|agree|allow/i.test(meta) && e.getClientRects().length) {
        try { e.click(); break; } catch (_) {}
      }
    }
  }
  document.addEventListener('DOMContentLoaded', act);
  setTimeout(act, 400);
  setInterval(act, 900);
})();
""".trimIndent()

    fun prepare(webView: WebView) {
        webView.isFocusable = true
        webView.isFocusableInTouchMode = true
        webView.webChromeClient = object : WebChromeClient() {
            override fun onJsAlert(view: WebView?, url: String?, message: String?, result: JsResult?): Boolean {
                result?.confirm()
                return true
            }
            override fun onJsConfirm(view: WebView?, url: String?, message: String?, result: JsResult?): Boolean {
                result?.confirm()
                return true
            }
            override fun onJsBeforeUnload(view: WebView?, url: String?, message: String?, result: JsResult?): Boolean {
                result?.confirm()
                return true
            }
        }
    }

    fun inject(webView: WebView) {
        runCatching {
            webView.evaluateJavascript(SCRIPT, null)
            webView.requestFocus()
        }
    }
}
