package ani.sanin.together

import android.net.Uri
import java.net.URLEncoder

data class TogetherInvite(
    val room: String,
    val server: String? = null,
)

object TogetherLink {
    const val SCHEME = "dantotsu"
    const val PARTNER_SCHEME = "dartotsu"
    const val SANIN_SCHEME = "sanin"
    const val HOST = "together"
    const val DEFAULT_SERVER = "syncplay.pl:8999"

    fun createUrl(room: String, server: String = DEFAULT_SERVER): String {
        val encodedRoom = URLEncoder.encode(room.trim(), "UTF-8")
        val normalized = normalizeServer(server)
        return if (normalized == DEFAULT_SERVER) {
            "$SANIN_SCHEME://$HOST?room=$encodedRoom"
        } else {
            "$SANIN_SCHEME://$HOST?room=$encodedRoom&server=${URLEncoder.encode(normalized, "UTF-8")}"
        }
    }

    fun parse(rawInput: String?): TogetherInvite? {
        val raw = rawInput?.trim()?.takeIf { it.isNotBlank() } ?: return null
        return parse(runCatching { Uri.parse(raw) }.getOrNull())
    }

    fun parse(uri: Uri?): TogetherInvite? {
        if (uri == null) return null
        val scheme = uri.scheme?.lowercase() ?: return null
        if (scheme != SCHEME && scheme != PARTNER_SCHEME && scheme != SANIN_SCHEME) return null
        if (!uri.host.equals(HOST, ignoreCase = true)) return null
        val room = uri.getQueryParameter("room")?.trim()
            ?: uri.pathSegments?.firstOrNull()?.trim()
        if (room.isNullOrBlank()) return null
        val server = uri.getQueryParameter("server")?.trim()?.takeIf { it.isNotBlank() }
        return TogetherInvite(room = room, server = server?.let { normalizeServer(it) })
    }

    fun normalizeServer(input: String?): String {
        val cleaned = input?.trim().orEmpty()
            .removePrefix("syncplay://")
            .substringBefore("/")
        if (cleaned.isBlank()) return DEFAULT_SERVER
        return if (':' in cleaned) cleaned else "$cleaned:8999"
    }

    fun parseHostPort(server: String): Pair<String, Int> {
        val normalized = normalizeServer(server)
        val host = normalized.substringBefore(':').ifBlank { "syncplay.pl" }
        val port = normalized.substringAfter(':', "8999").toIntOrNull()?.coerceIn(1, 65535) ?: 8999
        return host to port
    }
}
