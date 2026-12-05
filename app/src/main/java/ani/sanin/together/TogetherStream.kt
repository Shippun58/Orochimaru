package ani.sanin.together

import android.util.Base64
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.URI
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlin.math.ceil

enum class TogetherRole { PRESENTER, VIEWER }

data class TogetherSubtitle(
    val url: String,
    val language: String,
    val label: String? = null,
)

data class TogetherAudio(
    val url: String,
    val language: String,
    val label: String? = null,
)

data class TogetherStream(
    val mediaTitle: String,
    val episodeLabel: String,
    val videoUrl: String,
    val headers: Map<String, String> = emptyMap(),
    val subtitles: List<TogetherSubtitle> = emptyList(),
    val audios: List<TogetherAudio> = emptyList(),
    val sharedBy: String? = null,
    val sharedById: String? = null,
) {
    companion object {
        const val WIRE_PREFIX = "~dt1|"
        private const val CHUNK_SIZE = 100
        private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }
        private val sensitiveHeaders = setOf(
            "authorization", "cookie", "set-cookie", "proxy-authorization", "api-key", "token",
        )

        fun safeHeaders(headers: Map<String, String>): Map<String, String> =
            headers.filterKeys { it.lowercase() !in sensitiveHeaders }

        fun isValidShareUrl(url: String?): Boolean {
            if (url.isNullOrBlank()) return false
            val trimmed = url.trim()
            if (trimmed.startsWith("magnet:", ignoreCase = true)) return true
            val uri = runCatching { URI(trimmed) }.getOrNull() ?: return false
            val scheme = uri.scheme?.lowercase() ?: return false
            if (scheme != "http" && scheme != "https") return false
            val host = uri.host?.lowercase() ?: return false
            if (host == "localhost" || host == "127.0.0.1" || host == "::1" || host.endsWith(".local")) {
                return false
            }
            if (isPrivateOrLocalHost(host)) return false
            return true
        }

        private fun isPrivateOrLocalHost(host: String): Boolean {
            if (host == "localhost" || host.endsWith(".local") || host == "::1") return true
            val ipv4 = host.split('.').mapNotNull { it.toIntOrNull() }
            if (ipv4.size == 4 && ipv4.all { it in 0..255 }) {
                if (ipv4[0] == 10 || ipv4[0] == 127) return true
                if (ipv4[0] == 169 && ipv4[1] == 254) return true
                if (ipv4[0] == 172 && ipv4[1] in 16..31) return true
                if (ipv4[0] == 192 && ipv4[1] == 168) return true
            }
            val lower = host.lowercase()
            return lower.startsWith("fc") || lower.startsWith("fd") || lower.startsWith("fe80:")
        }

        fun encodeSidebandChunks(streamId: String, payload: String): List<String> {
            val count = maxOf(1, ceil(payload.length / CHUNK_SIZE.toDouble()).toInt())
            return (0 until count).map { index ->
                val start = index * CHUNK_SIZE
                val end = minOf(payload.length, start + CHUNK_SIZE)
                "$WIRE_PREFIX$streamId|$index|$count|${payload.substring(start, end)}"
            }
        }

        fun serializeStreamPayload(stream: TogetherStream): String {
            val safe = stream.copy(headers = safeHeaders(stream.headers))
            val obj = buildJsonObject {
                put("i", JsonPrimitive(safe.mediaTitle))
                put("n", JsonPrimitive(safe.episodeLabel))
                put("v", JsonPrimitive(safe.videoUrl))
                if (safe.headers.isNotEmpty()) {
                    put("h", buildJsonObject {
                        safe.headers.forEach { (key, value) -> put(key, JsonPrimitive(value)) }
                    })
                }
                if (safe.subtitles.isNotEmpty()) {
                    put("s", buildJsonArray {
                        safe.subtitles.forEach { sub ->
                            add(buildJsonObject {
                                put("f", JsonPrimitive(sub.url))
                                put("l", JsonPrimitive(sub.language))
                                sub.label?.let { put("t", JsonPrimitive(it)) }
                            })
                        }
                    })
                }
                if (safe.audios.isNotEmpty()) {
                    put("a", buildJsonArray {
                        safe.audios.forEach { audio ->
                            add(buildJsonObject {
                                put("f", JsonPrimitive(audio.url))
                                put("l", JsonPrimitive(audio.language))
                                audio.label?.let { put("t", JsonPrimitive(it)) }
                            })
                        }
                    })
                }
            }.toString()
            val bytes = ByteArrayOutputStream()
            GZIPOutputStream(bytes).use { it.write(obj.toByteArray(Charsets.UTF_8)) }
            return "S:" + Base64.encodeToString(
                bytes.toByteArray(),
                Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING,
            )
        }

        fun deserializeStreamPayload(encoded: String, sharedBy: String? = null, sharedById: String? = null): TogetherStream? {
            if (!encoded.startsWith("S:")) return null
            val base64 = encoded.removePrefix("S:")
            return runCatching {
                val compressed = Base64.decode(
                    base64,
                    Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP,
                )
                val raw = GZIPInputStream(ByteArrayInputStream(compressed)).bufferedReader(Charsets.UTF_8).readText()
                val obj = json.parseToJsonElement(raw).jsonObject
                val url = obj["v"]?.jsonPrimitive?.contentOrNull ?: return null
                val headers = (obj["h"] as? JsonObject)
                    ?.mapNotNull { (key, value) -> value.jsonPrimitive.contentOrNull?.let { key to it } }
                    ?.toMap().orEmpty()
                val subtitles = (obj["s"] as? JsonArray)?.mapNotNull { element ->
                    val sub = element as? JsonObject ?: return@mapNotNull null
                    val url = sub["f"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                    TogetherSubtitle(
                        url = url,
                        language = sub["l"]?.jsonPrimitive?.contentOrNull ?: "Sub",
                        label = sub["t"]?.jsonPrimitive?.contentOrNull,
                    )
                }.orEmpty()
                val audios = (obj["a"] as? JsonArray)?.mapNotNull { element ->
                    val audio = element as? JsonObject ?: return@mapNotNull null
                    val url = audio["f"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                    TogetherAudio(
                        url = url,
                        language = audio["l"]?.jsonPrimitive?.contentOrNull ?: "Audio",
                        label = audio["t"]?.jsonPrimitive?.contentOrNull,
                    )
                }.orEmpty()
                TogetherStream(
                    mediaTitle = obj["i"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    episodeLabel = obj["n"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    videoUrl = url,
                    headers = safeHeaders(headers),
                    subtitles = subtitles,
                    audios = audios,
                    sharedBy = sharedBy,
                    sharedById = sharedById,
                )
            }.getOrNull()
        }
    }
}
