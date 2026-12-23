package ani.sanin.parsers

import ani.sanin.Mapper
import ani.sanin.okHttpClient
import ani.sanin.util.Logger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import okhttp3.Request
import java.net.URLEncoder
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import android.util.Base64
import android.webkit.CookieManager
import android.webkit.WebSettings
import ani.sanin.App

@Serializable
data class KissaProfile(
    val buildId: String = "193",
    val saltMul: Int = 205,
    val saltAdd: Int = 41,
    val fragMul: Int = 215,
    val fragAdd: Int = 80,
    val bootPrefix: String = "ueQcEF8Ty:",
    val bootJoin: String = ":",
    val bootParts: List<String> = listOf("lane", "buildId", "host", "group", "epoch"),
    val maskFragments: List<String> = listOf(
        "hI3RQE5scOQ=", "aZlAcGKA4p8=", "BpZqf9YyKxs=", "iXO5zhmOKgI="
    ),
    val epochMs: Long = 315360000000L,
    val epochGraceMs: Long = 86400000L,
    val queryHash: String = "670bbf38d0868f446e2346c1e956ca2c40c416e733ca248fd54e04f1c8b99145",
    val lane: String = "k7",
    val group: String = "mkissa",
    val host: String = "mkissa.to",
)

data class KissaDecodedSource(
    val sourceUrl: String,
    val sourceName: String,
    val type: String,
    val priority: Float,
)

object MKissaCrypto {
    private const val CONFIG_URL = "https://anivault-proxy.shemaus58.workers.dev/mkissa/config"
    private const val API = "https://api.mkissa.net/api"
    private const val BOOT = "https://api.mkissa.net/client-crypto/v1/bootstrap"
    private const val SITE = "https://mkissa.to"
    private const val PLAYER = "https://allanime.day"
    private const val UA =
        "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0 Safari/537.36"
    private const val ALPHABET =
        "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~:/?#[]@!$&()*+,;=%"

    private val hexMap = ALPHABET.mapIndexed { i, ch ->
        (i xor 0x38).toString(16).padStart(2, '0') to ch
    }.toMap()

    private var cachedProfile: KissaProfile? = null
    private var profileAt = 0L
    private const val PROFILE_TTL = 6 * 60 * 60 * 1000L
    private const val RESOLVE_TTL = 10 * 60 * 1000L
    private const val MIN_REQUEST_GAP_MS = 1500L
    private data class CacheEntry(val at: Long, val ttl: Long, val sources: List<KissaDecodedSource>)
    private val resolveCache = LinkedHashMap<String, CacheEntry>()
    private var lastRequestAt = 0L

    private fun b64Decode(s: String): ByteArray =
        Base64.decode(s.replace('-', '+').replace('_', '/'), Base64.DEFAULT)

    private fun b64Encode(b: ByteArray): String =
        Base64.encodeToString(b, Base64.NO_WRAP)

    private fun toHex(b: ByteArray): String =
        b.joinToString("") { "%02x".format(it.toInt() and 0xFF) }

    private fun sha256(s: String): ByteArray =
        MessageDigest.getInstance("SHA-256").digest(s.toByteArray(Charsets.UTF_8))

    private fun hmacSha256(key: ByteArray, msg: String): ByteArray =
        Mac.getInstance("HmacSHA256").apply {
            init(SecretKeySpec(key, "HmacSHA256"))
        }.doFinal(msg.toByteArray(Charsets.UTF_8))

    private fun hashBuildId(p: KissaProfile): ByteArray {
        val out = ByteArray(32)
        for (i in 0 until 32) {
            val ch = p.buildId[i % p.buildId.length.coerceAtLeast(1)].code
            out[i] = (ch xor ((i * p.saltMul + p.saltAdd) and 0xFF)).toByte()
        }
        return out
    }

    private fun deriveMaskKey(p: KissaProfile): ByteArray {
        val hashed = hashBuildId(p)
        val out = ByteArray(32)
        p.maskFragments.forEachIndexed { fi, f ->
            val frag = b64Decode(f)
            val off = fi * 8
            for (bi in 0 until 8) {
                out[off + bi] = (frag[bi].toInt() xor hashed[off + bi].toInt() xor
                    (((fi * p.fragMul + bi * p.fragAdd) and 0xFF))).toByte()
            }
        }
        return out
    }

    private fun deriveKey(p: KissaProfile, partB: String): ByteArray {
        val mask = deriveMaskKey(p)
        val part = b64Decode(partB)
        return ByteArray(32) { i -> (mask[i].toInt() xor (part.getOrNull(i) ?: 0).toInt()).toByte() }
    }

    private fun bootToken(p: KissaProfile, epoch: Long): String {
        val mask = deriveMaskKey(p)
        val inner = hmacSha256(mask, p.bootPrefix + p.buildId)
        val values = mapOf(
            "group" to p.group,
            "host" to p.host,
            "lane" to p.lane,
            "buildId" to p.buildId,
            "epoch" to epoch.toString(),
        )
        val payload = p.bootParts.joinToString(p.bootJoin) { values[it].orEmpty() }
        return toHex(hmacSha256(inner, payload))
    }

    private fun buildAaReq(p: KissaProfile, epoch: Long, key: ByteArray): String {
        val ts = (System.currentTimeMillis() / 300000L) * 300000L
        val payloadIv = "$epoch:${p.buildId}:${p.queryHash}:$ts:${p.lane}"
        val payload = """{"v":1,"ts":$ts,"epoch":$epoch,"buildId":"${p.buildId}","qh":"${p.queryHash}","k":"${p.lane}"}"""
        val iv = sha256(payloadIv).copyOfRange(0, 12)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        }
        val ct = cipher.doFinal(payload.toByteArray(Charsets.UTF_8))
        val out = ByteArray(1 + iv.size + ct.size)
        out[0] = 1
        System.arraycopy(iv, 0, out, 1, iv.size)
        System.arraycopy(ct, 0, out, 1 + iv.size, ct.size)
        return b64Encode(out)
    }

    private fun decodeTobeparsed(blob: String, key: ByteArray): String {
        val raw = b64Decode(blob)
        if (raw.size <= 29) return ""
        val iv = raw.copyOfRange(1, 13)
        val rest = raw.copyOfRange(13, raw.size)
        val tag = rest.copyOfRange(rest.size - 16, rest.size)
        val ct = rest.copyOfRange(0, rest.size - 16)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        }
        return String(cipher.doFinal(ct + tag), Charsets.UTF_8)
    }

    private fun decodeHexUrl(s: String): String {
        val sb = StringBuilder()
        var i = 0
        while (i + 1 < s.length) {
            val pair = s.substring(i, i + 2).lowercase()
            sb.append(hexMap[pair] ?: pair)
            i += 2
        }
        return sb.toString().replace(Regex("/clock\\b"), "/clock.json")
    }

    private fun epochs(p: KissaProfile): List<Long> {
        val span = p.epochMs.coerceAtLeast(1L)
        val e = System.currentTimeMillis() / span
        val near = System.currentTimeMillis() - e * span < p.epochGraceMs
        return if (near && e > 0) listOf(e - 1, e) else listOf(e)
    }

    private fun get(url: String, headers: Map<String, String> = emptyMap(), timeoutMs: Int = 12000): Pair<Int, String> {
        synchronized(this) {
            val wait = MIN_REQUEST_GAP_MS - (System.currentTimeMillis() - lastRequestAt)
            if (wait > 0) Thread.sleep(wait)
            lastRequestAt = System.currentTimeMillis()
        }
        val ctx = runCatching { App.currentContext() }.getOrNull()
        val webUa = ctx?.let { runCatching { WebSettings.getDefaultUserAgent(it) }.getOrNull() }
        val cookies = runCatching {
            CookieManager.getInstance()?.getCookie("https://mkissa.to/")
        }.getOrNull()?.takeIf { it.isNotBlank() }
        val builder = Request.Builder().url(url)
            .header("User-Agent", webUa ?: UA)
        if (!cookies.isNullOrBlank()) builder.header("Cookie", cookies)
        headers.forEach { (k, v) -> builder.header(k, v) }
        builder.get().build()
        okHttpClient.newBuilder()
            .callTimeout(timeoutMs.toLong(), java.util.concurrent.TimeUnit.MILLISECONDS)
            .build()
            .newCall(builder.build())
            .execute()
            .use { resp -> return resp.code to resp.body?.string().orEmpty() }
    }

    private suspend fun loadProfile(force: Boolean = false): KissaProfile = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        if (!force) {
            cachedProfile?.takeIf { now - profileAt < PROFILE_TTL }?.let { return@withContext it }
        }
        val (code, body) = runCatching {
            get(CONFIG_URL, timeoutMs = 8000)
        }.getOrElse {
            Logger.logSync("MKissaCrypto: config fetch failed ${it.message}")
            return@withContext cachedProfile ?: KissaProfile()
        }
        if (code != 200) {
            Logger.logSync("MKissaCrypto: config HTTP $code")
            return@withContext cachedProfile ?: KissaProfile()
        }
        val profile = runCatching {
            Mapper.json.decodeFromString<KissaProfile>(body)
        }.getOrElse { return@withContext cachedProfile ?: KissaProfile() }
        cachedProfile = profile
        profileAt = now
        Logger.logSync("MKissaCrypto: loaded profile build=${profile.buildId}")
        profile
    }

    suspend fun resolve(
        showId: String,
        translationType: String,
        episodeString: String
    ): List<KissaDecodedSource> = withContext(Dispatchers.IO) {
        val cacheKey = "$showId|$translationType|$episodeString"
        synchronized(resolveCache) {
            val hit = resolveCache[cacheKey]
            if (hit != null && System.currentTimeMillis() - hit.at < hit.ttl) {
                Logger.logSync("MKissaCrypto: cache hit ${hit.sources.size} source(s) $cacheKey")
                return@withContext hit.sources
            }
        }
        var profile = loadProfile()
        Logger.logSync("MKissaCrypto: resolving $showId ep $episodeString ($translationType) build=${profile.buildId}")
        repeat(2) { attempt ->
            var bootDone = false
            for (epoch in epochs(profile)) {
                val url = "$BOOT?buildId=${profile.buildId}&k=${profile.lane}"
                val headers = mapOf(
                    "Referer" to "$SITE/",
                    "Origin" to SITE,
                    "x-build-id" to profile.buildId,
                    "x-aa-boot" to bootToken(profile, epoch),
                )
                val (code, body) = runCatching { get(url, headers) }
                    .getOrElse { return@withContext emptyList() }
                if (code != 200) {
                    Logger.logSync("MKissaCrypto: bootstrap HTTP $code body=${body.take(140)}")
                    continue
                }
                val partB = runCatching {
                    (Mapper.json.parseToJsonElement(body) as? JsonObject)?.get("partB")
                        as? JsonPrimitive
                }.getOrNull()?.contentOrNull ?: continue
                val key = deriveKey(profile, partB)
                val bootEpoch = runCatching {
                    ((Mapper.json.parseToJsonElement(body) as? JsonObject)?.get("epoch")
                        as? JsonPrimitive)?.longOrNull
                }.getOrNull() ?: epoch
                bootDone = true

                val vars = buildJsonVars(showId, translationType, episodeString)
                val ext = buildJsonExt(profile, bootEpoch, key)
                val epUrl = "$API?variables=${URLEncoder.encode(vars, "UTF-8")}" +
                    "&extensions=${URLEncoder.encode(ext, "UTF-8")}"
                val (epCode, epBody) = runCatching {
                    get(epUrl, mapOf("Referer" to "$SITE/", "Origin" to SITE, "x-build-id" to profile.buildId), 15000)
                }.getOrElse { return@withContext emptyList() }
                if (epCode != 200) {
                    Logger.logSync("MKissaCrypto: episode HTTP $epCode")
                    return@withContext emptyList()
                }
                if (epBody.contains("NEED_CAPTCHA")) {
                    Logger.logSync("MKissaCrypto: NEED_CAPTCHA from $SITE")
                    synchronized(resolveCache) {
                        resolveCache[cacheKey] = CacheEntry(System.currentTimeMillis(), 60_000L, emptyList())
                    }
                    return@withContext emptyList()
                }
                if (epBody.contains("PersistedQueryNotFound") && attempt == 0) {
                    profile = loadProfile(force = true)
                    break
                }
                if (epBody.contains("AA_CRYPTO_") && attempt == 0) break
                val blob = Regex("\"tobeparsed\"\\s*:\\s*\"([^\"]+)\"").find(epBody)?.groupValues?.getOrNull(1)
                    ?: run {
                        Logger.logSync("MKissaCrypto: no tobeparsed in response ${epBody.take(160)}")
                        return@withContext emptyList()
                    }
                val plain = runCatching { decodeTobeparsed(blob, key) }.getOrElse {
                    Logger.logSync("MKissaCrypto: decrypt failed ${it.message}")
                    return@withContext emptyList()
                }
                val sources = parseSources(plain)
                if (sources.isEmpty()) {
                    Logger.logSync("MKissaCrypto: 0 sources, plain=${plain.take(600)}")
                }
                if (sources.isNotEmpty()) {
                    synchronized(resolveCache) {
                        resolveCache[cacheKey] = CacheEntry(System.currentTimeMillis(), RESOLVE_TTL, sources)
                        if (resolveCache.size > 64) resolveCache.remove(resolveCache.keys.first())
                    }
                }
                Logger.logSync("MKissaCrypto: resolved ${sources.size} source(s) build=${profile.buildId}")
                return@withContext sources
            }
            if (!bootDone) {
                Logger.logSync("MKissaCrypto: bootstrap failed for build=${profile.buildId}")
                if (attempt == 0) profile = loadProfile(force = true)
                else return@withContext emptyList()
            }
        }
        emptyList()
    }

    private fun buildJsonVars(showId: String, type: String, ep: String): String =
        """{"showId":"$showId","translationType":"$type","episodeString":"$ep","qat":true}"""

    private fun buildJsonExt(p: KissaProfile, epoch: Long, key: ByteArray): String {
        val aaReq = buildAaReq(p, epoch, key)
        return """{"persistedQuery":{"version":1,"sha256Hash":"${p.queryHash}"},"k":"${p.lane}","aaReq":"$aaReq"}"""
    }

    fun decodeSourceUrl(raw: String): String {
        var url = if (raw.startsWith("--")) decodeHexUrl(raw.substring(2)) else raw
        if (!url.startsWith("http://") && !url.startsWith("https://") && !url.startsWith("/")) return ""
        if (url.startsWith("/")) url = PLAYER + url.replace(Regex("/clock\\b"), "/clock.json")
        return url
    }

    fun cacheResolved(showId: String, type: String, ep: String, sources: List<KissaDecodedSource>) {
        if (sources.isEmpty()) return
        synchronized(resolveCache) {
            resolveCache["$showId|$type|$ep"] = CacheEntry(System.currentTimeMillis(), RESOLVE_TTL, sources)
            if (resolveCache.size > 64) resolveCache.remove(resolveCache.keys.first())
        }
    }

    private fun parseSources(plain: String): List<KissaDecodedSource> {
        val root = Mapper.json.parseToJsonElement(plain) as? JsonObject ?: return emptyList()
        val data = root["data"] as? JsonObject
        val episode = (data?.get("episode") ?: root["episode"]) as? JsonObject ?: return emptyList()
        val array = episode["sourceUrls"] as? JsonArray ?: return emptyList()
        return array.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val raw = (obj["sourceUrl"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
            val url = decodeSourceUrl(raw)
            if (url.isBlank()) return@mapNotNull null
            KissaDecodedSource(
                sourceUrl = url,
                sourceName = (obj["sourceName"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
                type = (obj["type"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
                priority = ((obj["priority"] as? JsonPrimitive)?.doubleOrNull ?: 0.0).toFloat(),
            )
        }
    }
}
