package ani.sanin.connections.comments

import android.webkit.CookieManager
import ani.sanin.settings.saving.PrefManager
import ani.sanin.util.Logger
import ani.sanin.settings.saving.PrefName
import eu.kanade.tachiyomi.network.NetworkHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jsoup.Jsoup
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

object AnikotoAuth {
    const val BASE_URL = "https://anikoto.cz"

    private fun manager(): CookieManager? =
        runCatching { Injekt.get<NetworkHelper>().cookieJar.manager }.getOrNull()

    fun cookieString(): String = PrefManager.getVal<String>(PrefName.AnikotoCookies).trim()

    fun csrf(): String = PrefManager.getVal<String>(PrefName.AnikotoCsrf).trim()

    fun saveCsrf(token: String) {
        val clean = token.trim().trim('"')
        PrefManager.setVal(PrefName.AnikotoCsrf, clean)
        Logger.log("ANIKOTO_AUTH: saved csrf len=${clean.length}")
    }

    fun isLoggedIn(): Boolean = cookieString().isNotBlank() && csrf().isNotBlank()

    fun saveCookiesFromWebView(): String {
        val raw = runCatching { CookieManager.getInstance().getCookie(BASE_URL).orEmpty() }
            .getOrDefault("")
        Logger.log("ANIKOTO_AUTH: webview cookies len=${raw.length}")
        applyCookieString(raw)
        return raw
    }

    fun restoreCookies() {
        val raw = cookieString()
        if (raw.isBlank()) return
        if (CookieManager.getInstance().getCookie(BASE_URL).isNullOrBlank()) {
            applyCookieString(raw)
        }
    }

    fun applyCookieString(raw: String) {
        val normalized = raw.trim().trim(';').replace('\n', ' ').replace('\r', ' ')
        CookieManager.getInstance().setAcceptCookie(true)
        normalized.split(';').map { it.trim() }.filter { it.contains('=') }.forEach { pair ->
            CookieManager.getInstance().setCookie(BASE_URL, pair)
            manager()?.setCookie(BASE_URL, pair)
        }
        CookieManager.getInstance().flush()
        manager()?.flush()
        PrefManager.setVal(PrefName.AnikotoCookies, normalized)
        Logger.log("ANIKOTO_AUTH: applied cookies len=${normalized.length}")
    }

    fun clear() {
        val all = runCatching { CookieManager.getInstance().getCookie(BASE_URL).orEmpty() }
            .getOrDefault("")
        all.split(';').map { it.trim() }.filter { it.contains('=') }.forEach { pair ->
            val name = pair.substringBefore('=').trim()
            CookieManager.getInstance().setCookie(BASE_URL, "$name=; Max-Age=0; path=/")
            manager()?.setCookie(BASE_URL, "$name=; Max-Age=0; path=/")
        }
        CookieManager.getInstance().flush()
        manager()?.flush()
        PrefManager.setVal(PrefName.AnikotoCookies, "")
        PrefManager.setVal(PrefName.AnikotoCsrf, "")
    }

    suspend fun refreshCsrf(): Boolean = withContext(Dispatchers.IO) {
        if (cookieString().isBlank()) return@withContext false
        val token = runCatching {
            val request = okhttp3.Request.Builder()
                .url("$BASE_URL/home")
                .header("User-Agent", AnikotoAPI.USER_AGENT)
                .header("Cookie", cookieString())
                .build()
            Injekt.get<NetworkHelper>().client.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                Logger.log(
                    "ANIKOTO_AUTH: csrf fetch code=${response.code} body=${body.length} " +
                        "guest=${body.contains("\"user_id\":null")}"
                )
                Jsoup.parse(body).selectFirst("meta[name=csrf-token]")?.attr("content").orEmpty()
            }
        }.getOrDefault("")
        if (token.isNotBlank()) saveCsrf(token)
        Logger.log("ANIKOTO_AUTH: csrf ${if (token.isNotBlank()) "ok len=${token.length}" else "empty"}")
        token.isNotBlank()
    }
}
