package ani.sanin.connections.comments

import android.net.Uri
import android.webkit.CookieManager
import ani.sanin.settings.saving.PrefManager
import ani.sanin.settings.saving.PrefName
import ani.sanin.util.Logger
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

    private fun cookieUrls(): List<String> =
        listOf(origin(), BASE_URL, "https://www.anikoto.cz").distinct()

    fun origin(): String =
        PrefManager.getVal<String>(PrefName.AnikotoOrigin).ifBlank { BASE_URL }

    fun saveOrigin(url: String) {
        val parsed = runCatching { Uri.parse(url) }.getOrNull()
        val value = if (parsed?.scheme != null && !parsed.host.isNullOrBlank()) {
            "${parsed.scheme}://${parsed.host}"
        } else BASE_URL
        PrefManager.setVal(PrefName.AnikotoOrigin, value)
        Logger.log("ANIKOTO_AUTH: origin=$value")
    }

    fun cookieString(): String = PrefManager.getVal<String>(PrefName.AnikotoCookies).trim()

    fun csrf(): String =
        PrefManager.getVal<String>(PrefName.AnikotoCsrf).trim()
            .ifBlank { csrfFromCookie(cookieString()) }

    fun csrfFromCookie(raw: String): String = raw.split(';')
        .map { it.trim() }
        .firstOrNull { it.startsWith("csrfToken=", ignoreCase = true) }
        ?.substringAfter('=')
        ?.trim()
        .orEmpty()

    fun saveCsrf(token: String) {
        val clean = token.trim().trim('"')
        PrefManager.setVal(PrefName.AnikotoCsrf, clean)
        Logger.log("ANIKOTO_AUTH: saved csrf len=${clean.length}")
    }

    fun userId(): String = PrefManager.getVal<String>(PrefName.AnikotoUserId).trim()

    fun saveUserId(id: String) {
        val clean = id.trim().trim('"')
        PrefManager.setVal(PrefName.AnikotoUserId, clean)
        Logger.log("ANIKOTO_AUTH: saved user_id=$clean")
    }

    fun isLoggedIn(): Boolean =
        cookieString().isNotBlank() && (csrf().isNotBlank() || userId().isNotBlank())

    private fun collectCookies(): String {
        val pairs = cookieUrls().flatMap { url ->
            CookieManager.getInstance().getCookie(url).orEmpty()
                .split(';')
                .map { it.trim() }
                .filter { it.contains('=') }
        }
        return pairs.distinctBy { it.substringBefore('=') }.joinToString("; ")
    }

    fun saveCookiesFromWebView(): String {
        val raw = collectCookies()
        Logger.log("ANIKOTO_AUTH: webview cookies len=${raw.length}")
        applyCookieString(raw)
        return raw
    }

    fun restoreCookies() {
        val raw = cookieString()
        if (raw.isBlank()) return
        if (collectCookies().isBlank()) applyCookieString(raw)
    }

    fun applyCookieString(raw: String) {
        val normalized = raw.trim().trim(';').replace('\n', ' ').replace('\r', ' ')
        CookieManager.getInstance().setAcceptCookie(true)
        val pairs = normalized.split(';').map { it.trim() }.filter { it.contains('=') }
        pairs.forEach { pair ->
            cookieUrls().forEach { url ->
                CookieManager.getInstance().setCookie(url, pair)
                manager()?.setCookie(url, pair)
            }
        }
        CookieManager.getInstance().flush()
        manager()?.flush()
        PrefManager.setVal(PrefName.AnikotoCookies, normalized)
        Logger.log("ANIKOTO_AUTH: applied cookies len=${normalized.length}")
    }

    fun clear() {
        val names = collectCookies().split(';').map { it.trim() }
            .filter { it.contains('=') }
            .map { it.substringBefore('=').trim() }
            .distinct()
        names.forEach { name ->
            cookieUrls().forEach { url ->
                CookieManager.getInstance().setCookie(url, "$name=; Max-Age=0; path=/")
                manager()?.setCookie(url, "$name=; Max-Age=0; path=/")
            }
        }
        CookieManager.getInstance().flush()
        manager()?.flush()
        PrefManager.setVal(PrefName.AnikotoCookies, "")
        PrefManager.setVal(PrefName.AnikotoCsrf, "")
        PrefManager.setVal(PrefName.AnikotoUserId, "")
        PrefManager.setVal(PrefName.AnikotoOrigin, "")
    }

    private data class SessionCheck(
        val code: Int,
        val body: String,
        val userId: String?,
        val csrf: String,
    )

    suspend fun verifySession(): Boolean = withContext(Dispatchers.IO) {
        if (cookieString().isBlank()) return@withContext false
        val check = runCatching {
            val request = okhttp3.Request.Builder()
                .url("${origin()}/home")
                .header("User-Agent", AnikotoAPI.USER_AGENT)
                .header("Cookie", cookieString())
                .build()
            Injekt.get<NetworkHelper>().client.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                val id = Regex("\"user_id\"\\s*:\\s*(\\d+)")
                    .find(body)?.groupValues?.getOrNull(1)
                val token = Jsoup.parse(body).selectFirst("meta[name=csrf-token]")
                    ?.attr("content").orEmpty()
                SessionCheck(response.code, body, id, token)
            }
        }.getOrNull() ?: return@withContext false

        val guest = check.code !in 200..299 || check.userId.isNullOrBlank() ||
            check.body.contains("\"user_id\":null")
        Logger.log(
            "ANIKOTO_AUTH: verify code=${check.code} body=${check.body.length} " +
                "guest=$guest csrf=${check.csrf.length}"
        )
        if (guest) {
            PrefManager.setVal(PrefName.AnikotoUserId, "")
            PrefManager.setVal(PrefName.AnikotoCsrf, "")
            return@withContext false
        }
        saveUserId(check.userId!!)
        val token = check.csrf.ifBlank { csrfFromCookie(cookieString()) }
        if (token.isNotBlank()) saveCsrf(token) else saveCsrf("")
        true
    }

    suspend fun refreshCsrf(): Boolean = verifySession()
}
