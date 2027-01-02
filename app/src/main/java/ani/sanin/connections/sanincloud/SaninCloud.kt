package ani.sanin.connections.sanincloud

import ani.sanin.BuildConfig
import ani.sanin.currContext
import ani.sanin.settings.saving.PrefManager
import ani.sanin.settings.saving.PrefName
import android.content.res.Configuration
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID

object SaninCloud {
    private val baseUrl = BuildConfig.SANIN_SUPABASE_URL
    private val publishableKey = BuildConfig.SANIN_SUPABASE_PUBLISHABLE_KEY
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    private val isoFormat = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
        timeZone = TimeZone.getTimeZone("UTC")
    }

    private const val PENDING_KEY = "sanin_cloud_pending_v1"
    private const val PENDING_BACKUP_KEY = "sanin_cloud_pending_backup"
    private val queueLock = Any()
    private val syncLock = Any()

    fun isSignedIn(): Boolean = PrefManager.getVal<String>(PrefName.SaninCloudAccessToken).isNotBlank()

    fun email(): String? = PrefManager.getVal<String>(PrefName.SaninCloudEmail).takeIf { it.isNotBlank() }

    fun username(): String = PrefManager.getVal<String>(PrefName.SaninCloudUsername).takeIf { it.isNotBlank() }
        ?: email()?.substringBefore("@") ?: "Sanin"

    fun avatarUrl(): String? = PrefManager.getVal<String>(PrefName.SaninCloudAvatarUrl).takeIf { it.isNotBlank() }

    fun xp(): Int = PrefManager.getVal<Int>(PrefName.SaninCloudXp)

    fun level(): Int = PrefManager.getVal<Int>(PrefName.SaninCloudLevel)

    private fun stringArray(pref: PrefName): List<String> {
        return try {
            val arr = JSONArray(PrefManager.getVal<String>(pref))
            (0 until arr.length()).map { arr.getString(it) }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun earnedBadges(): List<String> = stringArray(PrefName.SaninCloudEarnedBadges)

    fun selectedBadges(): List<String> = stringArray(PrefName.SaninCloudSelectedBadges)

    fun decoration(): String? = PrefManager.getVal<String>(PrefName.SaninCloudDecoration).takeIf { it.isNotBlank() }

    fun nameplate(): String? = PrefManager.getVal<String>(PrefName.SaninCloudNameplate).takeIf { it.isNotBlank() }

    fun bannerUrl(): String? = PrefManager.getVal<String>(PrefName.SaninCloudBannerUrl).takeIf { it.isNotBlank() }

    var decorationDefinitions: Map<String, JSONObject> = emptyMap()
        private set

    var nameplateDefinitions: Map<String, JSONObject> = emptyMap()
        private set

    fun deviceKey(): String {
        val saved = PrefManager.getVal<String>(PrefName.SaninCloudDeviceKey)
        if (saved.isNotBlank()) return saved
        val generated = UUID.randomUUID().toString()
        PrefManager.setVal(PrefName.SaninCloudDeviceKey, generated)
        return generated
    }

    fun deviceType(): String {
        val ctx = currContext() ?: return "phone"
        val tv = ctx.resources.configuration.uiMode and Configuration.UI_MODE_TYPE_MASK ==
            Configuration.UI_MODE_TYPE_TELEVISION
        return if (tv) "tv" else "phone"
    }

    fun nextRev(): Long {
        val rev = PrefManager.getVal<Long>(PrefName.SaninCloudRev) + 1
        PrefManager.setVal(PrefName.SaninCloudRev, rev)
        return rev
    }

    fun nowIso(): String = isoFormat.format(Date())

    private fun pending(): JSONObject = synchronized(queueLock) {
        val raw = PrefManager.getCustomVal(PENDING_KEY, "{}")
        try {
            JSONObject(raw)
        } catch (_: Exception) {
            PrefManager.setCustomVal(PENDING_BACKUP_KEY, raw)
            JSONObject()
        }
    }

    private fun savePending(data: JSONObject) = synchronized(queueLock) {
        PrefManager.setCustomVal(PENDING_KEY, data.toString())
    }

    private fun signature(row: JSONObject, keyFields: JSONArray): String = buildString {
        for (i in 0 until keyFields.length()) {
            append(row.optString(keyFields.getString(i)))
            append(':')
        }
    }

    private fun removePushed(table: String, pushed: JSONArray, keyFields: JSONArray) = synchronized(queueLock) {
        val data = pending()
        val list = data.optJSONArray(table) ?: return@synchronized
        val pushedSignatures = (0 until pushed.length()).mapNotNull { i ->
            pushed.optJSONObject(i)?.let { signature(it, keyFields) }
        }.toSet()
        val remaining = JSONArray()
        for (i in 0 until list.length()) {
            val row = list.optJSONObject(i) ?: continue
            if (signature(row, keyFields) !in pushedSignatures) remaining.put(row)
        }
        data.put(table, remaining)
        savePending(data)
    }

    private fun queue(table: String, row: JSONObject, keyFields: JSONArray) = synchronized(queueLock) {
        val data = pending()
        val list = data.optJSONArray(table) ?: JSONArray()
        val sig = signature(row, keyFields)
        var replaced = false
        for (i in 0 until list.length()) {
            val existing = list.optJSONObject(i) ?: continue
            if (signature(existing, keyFields) == sig) {
                list.put(i, row)
                replaced = true
                break
            }
        }
        if (!replaced) list.put(row)
        data.put(table, list)
        savePending(data)
        if (table == "library_entries" || table == "playback_state") {
            runCatching { SaninCloudCache.save(table, JSONArray().put(row)) }
        }
    }

    fun enqueueLibrary(
        mediaType: Int,
        externalId: Long,
        status: Int? = null,
        progress: Int? = null,
        score: Float? = null,
        isFavorite: Boolean? = null,
        rewatches: Int? = null,
        notes: String? = null,
        title: String? = null,
        deleted: Boolean = false
    ) {
        if (!isSignedIn()) return
        val row = JSONObject().apply {
            put("media_type", mediaType)
            put("external_id", externalId)
            put("client_updated_at", nowIso())
            put("device_key", deviceKey())
            put("client_rev", nextRev())
            if (deleted) {
                put("deleted_at", nowIso())
            } else {
                put("deleted_at", JSONObject.NULL)
                status?.let { put("status", it) }
                progress?.let { put("progress", it) }
                score?.let { put("score", it.toDouble()) }
                isFavorite?.let { put("is_favorite", it) }
                rewatches?.let { put("rewatches", it) }
                notes?.let { put("notes", it.take(300)) }
                title?.let { put("title", it.take(200)) }
            }
        }
        queue("library_entries", row, JSONArray(listOf("media_type", "external_id")))
    }

    fun enqueuePlayback(
        mediaType: Int,
        externalId: Long,
        season: Int,
        episode: Int,
        positionMs: Long,
        durationMs: Long,
        completed: Boolean = false
    ) {
        if (!isSignedIn()) return
        val row = JSONObject().apply {
            put("media_type", mediaType)
            put("external_id", externalId)
            put("season", season)
            put("episode", episode)
            put("position_ms", if (completed) 0 else positionMs.coerceAtLeast(0))
            put("duration_ms", durationMs.coerceAtLeast(0))
            put("device_key", deviceKey())
            put("client_updated_at", nowIso())
            put("client_rev", nextRev())
        }
        queue("playback_state", row, JSONArray(listOf("media_type", "external_id")))
    }

    fun enqueueRepository(
        repoType: String,
        url: String,
        displayName: String? = null,
        deleted: Boolean = false
    ) {
        if (!isSignedIn()) return
        val row = JSONObject().apply {
            put("repo_type", repoType)
            put("url", url)
            put("client_updated_at", nowIso())
            if (deleted) {
                put("deleted_at", nowIso())
            } else {
                put("deleted_at", JSONObject.NULL)
                displayName?.let { put("display_name", it.take(120)) }
            }
        }
        queue("user_repositories", row, JSONArray(listOf("repo_type", "url")))
    }

    fun call(method: String, path: String, body: Any? = null, authenticated: Boolean = true, prefer: String? = null, retryAuth: Boolean = true): String {
        val builder = Request.Builder().url("$baseUrl$path")
        builder.addHeader("apikey", publishableKey)
        if (authenticated) {
            val token = PrefManager.getVal<String>(PrefName.SaninCloudAccessToken)
            if (token.isBlank()) throw IllegalStateException("Not signed in to Sanin Account")
            builder.addHeader("Authorization", "Bearer $token")
        }
        prefer?.let { builder.addHeader("Prefer", it) }
        val payload = body?.toString()?.toRequestBody(jsonMediaType)
        builder.method(method, payload)
        val response = ani.sanin.okHttpClient.newCall(builder.build()).execute()
        response.use {
            val text = it.body?.string().orEmpty()
            if (it.code == 401 && authenticated && retryAuth &&
                PrefManager.getVal<String>(PrefName.SaninCloudRefreshToken).isNotBlank()
            ) {
                try {
                    refreshSessionBlocking()
                    return call(method, path, body, authenticated, prefer, retryAuth = false)
                } catch (_: Exception) {
                    throw IllegalStateException("Session expired — please log in again")
                }
            }
            if (!it.isSuccessful) {
                throw IllegalStateException("Sanin Cloud ${it.code}: $text")
            }
            return text
        }
    }

    private fun saveSession(data: JSONObject) {
        val token = data.optString("access_token")
        if (token.isBlank()) throw IllegalStateException("No access token returned")
        PrefManager.setVal(PrefName.SaninCloudAccessToken, token)
        PrefManager.setVal(PrefName.SaninCloudRefreshToken, data.optString("refresh_token"))
        val user = data.optJSONObject("user")
        PrefManager.setVal(PrefName.SaninCloudUserId, user?.optString("id").orEmpty())
        PrefManager.setVal(PrefName.SaninCloudEmail, user?.optString("email").orEmpty())
        PrefManager.setVal(PrefName.SaninCloudLastSync, "")
    }

    suspend fun signIn(email: String, password: String) = withContext(Dispatchers.IO) {
        val body = JSONObject().apply {
            put("email", email.trim())
            put("password", password)
        }
        val res = call("POST", "/auth/v1/token?grant_type=password", body, authenticated = false)
        saveSession(JSONObject(res))
        refreshProfile()
        syncNow()
    }

    suspend fun signUp(email: String, password: String) = withContext(Dispatchers.IO) {
        val body = JSONObject().apply {
            put("email", email.trim())
            put("password", password)
            put("data", JSONObject().put("username", email.trim().substringBefore("@")))
        }
        val res = call("POST", "/auth/v1/signup", body, authenticated = false)
        saveSession(JSONObject(res))
        refreshProfile()
        syncNow()
    }

    suspend fun refreshSession() = withContext(Dispatchers.IO) {
        refreshSessionBlocking()
    }

    suspend fun recoverPassword(email: String) = withContext(Dispatchers.IO) {
        call("POST", "/auth/v1/recover", JSONObject().put("email", email.trim()), authenticated = false)
    }

    suspend fun updatePassword(password: String) = withContext(Dispatchers.IO) {
        call("PUT", "/auth/v1/user", JSONObject().put("password", password))
    }

    fun applyRecoveryTokens(access: String, refresh: String) {
        PrefManager.setVal(PrefName.SaninCloudAccessToken, access)
        PrefManager.setVal(PrefName.SaninCloudRefreshToken, refresh)
    }

    private fun refreshSessionBlocking() {
        val refresh = PrefManager.getVal<String>(PrefName.SaninCloudRefreshToken)
        if (refresh.isBlank()) throw IllegalStateException("No refresh token")
        val body = JSONObject().apply {
            put("refresh_token", refresh)
        }
        val res = call("POST", "/auth/v1/token?grant_type=refresh_token", body, authenticated = false)
        saveSession(JSONObject(res))
    }

    fun signOut() {
        PrefManager.setVal(PrefName.SaninCloudAccessToken, "")
        PrefManager.setVal(PrefName.SaninCloudRefreshToken, "")
        PrefManager.setVal(PrefName.SaninCloudUserId, "")
        PrefManager.setVal(PrefName.SaninCloudEmail, "")
        PrefManager.setVal(PrefName.SaninCloudLastSync, "")
        PrefManager.setCustomVal(PENDING_KEY, "{}")
        clearLocalProfile()
    }

    private fun pushTable(table: String, rows: JSONArray, onConflict: String): JSONArray {
        val pushed = JSONArray()
        for (start in rows.length() downTo 1 step 100) {
            val chunk = JSONArray()
            val from = maxOf(0, start - 100)
            for (i in from until start) chunk.put(rows.get(i))
            call(
                "POST",
                "/rest/v1/$table?on_conflict=$onConflict",
                chunk,
                prefer = "resolution=merge-duplicates,return=minimal"
            )
            for (i in 0 until chunk.length()) pushed.put(chunk.get(i))
        }
        return pushed
    }

    private fun pullTable(table: String, since: String, limit: Int = 500): JSONArray {
        val encoded = URLEncoder.encode(since, "UTF-8")
        val res = call(
            "GET",
            "/rest/v1/$table?select=*&updated_at=gt.$encoded&order=updated_at.asc&limit=$limit"
        )
        return JSONArray(res)
    }

    private fun pullAll(table: String, since: String): JSONArray {
        val merged = JSONArray()
        var cursor = since
        repeat(5) {
            val page = pullTable(table, cursor)
            if (page.length() == 0) return@merged merged
            for (i in 0 until page.length()) merged.put(page.optJSONObject(i))
            if (page.length() < 500) return@merged merged
            cursor = page.optJSONObject(page.length() - 1)?.optString("updated_at") ?: return@merged merged
        }
        return merged
    }

    suspend fun syncNow() = withContext(Dispatchers.IO) {
        if (!isSignedIn()) return@withContext
        synchronized(syncLock) {
            val since = PrefManager.getVal<String>(PrefName.SaninCloudLastSync)
            val data = pending()
            val tables = listOf(
                Triple("library_entries", "user_id,media_type,external_id", JSONArray(listOf("media_type", "external_id"))),
                Triple("playback_state", "user_id,media_type,external_id", JSONArray(listOf("media_type", "external_id"))),
                Triple("user_repositories", "user_id,repo_type,url", JSONArray(listOf("repo_type", "url")))
            )
            for ((table, conflict, keys) in tables) {
                val rows = data.optJSONArray(table) ?: JSONArray()
                if (rows.length() == 0) continue
                runCatching {
                    val pushed = pushTable(table, rows, conflict)
                    removePushed(table, pushed, keys)
                }
            }

            val device = JSONObject().apply {
                put("device_key", deviceKey())
                put("device_type", deviceType())
                put("last_seen_at", nowIso())
            }
            runCatching {
                call(
                    "POST",
                    "/rest/v1/devices?on_conflict=user_id,device_key",
                    JSONArray().put(device),
                    prefer = "resolution=merge-duplicates,return=minimal"
                )
            }

            val pullSince = since.ifBlank { "2000-01-01T00:00:00Z" }
            val a = runCatching { SaninCloudCache.save("library_entries", pullAll("library_entries", pullSince)) }
            val b = runCatching { SaninCloudCache.save("playback_state", pullAll("playback_state", pullSince)) }
            runCatching { pullTable("user_repositories", pullSince) }
            if (a.isSuccess && b.isSuccess) PrefManager.setVal(PrefName.SaninCloudLastSync, nowIso())
        }
        runCatching { evaluateBadges() }
        runCatching { refreshProfile() }
    }

    suspend fun evaluateBadges() = withContext(Dispatchers.IO) {
        if (!isSignedIn()) return@withContext
        val res = call("POST", "/rest/v1/rpc/evaluate_badges", JSONObject())
        val data = JSONObject(res)
        PrefManager.setVal(PrefName.SaninCloudXp, data.optInt("xp"))
        PrefManager.setVal(PrefName.SaninCloudLevel, data.optInt("level", 1))
        val earned = data.optJSONArray("earned") ?: JSONArray()
        PrefManager.setVal(PrefName.SaninCloudEarnedBadges, earned.toString())
    }

    suspend fun refreshProfile() = withContext(Dispatchers.IO) {
        if (!isSignedIn()) return@withContext
        val id = PrefManager.getVal<String>(PrefName.SaninCloudUserId)
        val res = call("GET", "/rest/v1/profiles?select=username,avatar_url,selected_badges,xp,avatar_decoration,nameplate,banner_url&id=eq.$id")
        val rows = JSONArray(res)
        if (rows.length() > 0) {
            val row = rows.getJSONObject(0)
            val decoration = row.optString("avatar_decoration")
            val plate = row.optString("nameplate")
            val banner = row.optString("banner_url")
            PrefManager.setVal(PrefName.SaninCloudDecoration, if (decoration == "null") "" else decoration)
            PrefManager.setVal(PrefName.SaninCloudNameplate, if (plate == "null") "" else plate)
            PrefManager.setVal(PrefName.SaninCloudBannerUrl, if (banner == "null") "" else banner)
            val username = row.optString("username")
            PrefManager.setVal(PrefName.SaninCloudUsername, if (username == "null") "" else username)
            val avatar = row.optString("avatar_url")
            if (avatar != "null" && avatar.isNotBlank()) {
                PrefManager.setVal(PrefName.SaninCloudAvatarUrl, avatar)
            }
            val badges = row.optJSONArray("selected_badges") ?: JSONArray()
            PrefManager.setVal(PrefName.SaninCloudSelectedBadges, badges.toString())
            PrefManager.setVal(PrefName.SaninCloudXp, row.optInt("xp"))
            PrefManager.setVal(PrefName.SaninCloudLevel, 1 + row.optInt("xp") / 500)
        }
    }

    suspend fun uploadAvatar(jpeg: ByteArray) = withContext(Dispatchers.IO) {
        if (!isSignedIn()) throw IllegalStateException("Not signed in")
        val id = PrefManager.getVal<String>(PrefName.SaninCloudUserId)
        val path = "/storage/v1/object/avatars/$id/avatar.jpg"
        val request = Request.Builder()
            .url("$baseUrl$path")
            .addHeader("apikey", publishableKey)
            .addHeader("Authorization", "Bearer ${PrefManager.getVal<String>(PrefName.SaninCloudAccessToken)}")
            .addHeader("Content-Type", "image/jpeg")
            .addHeader("x-upsert", "true")
            .post(jpeg.toRequestBody("image/jpeg".toMediaType()))
            .build()
        ani.sanin.okHttpClient.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw IllegalStateException("Upload failed: ${response.code} $text")
        }
        val avatarUrl = "$baseUrl/storage/v1/object/public/avatars/$id/avatar.jpg?t=${System.currentTimeMillis()}"
        call(
            "PATCH",
            "/rest/v1/profiles?id=eq.$id",
            JSONObject().put("avatar_url", avatarUrl)
        )
        PrefManager.setVal(PrefName.SaninCloudAvatarUrl, avatarUrl)
    }

    var badgeDefinitions: Map<String, JSONObject> = emptyMap()
        private set

    suspend fun badgeCatalog(): JSONArray = withContext(Dispatchers.IO) {
        JSONArray(call("GET", "/rest/v1/badges?select=*&order=id.asc"))
    }

    suspend fun refreshBadgeCatalog() = withContext(Dispatchers.IO) {
        val arr = badgeCatalog()
        badgeDefinitions = (0 until arr.length()).mapNotNull { i ->
            arr.optJSONObject(i)?.let { it.optString("id") to it }
        }.toMap()
    }

    suspend fun saveSelectedBadges(ids: List<String>) = withContext(Dispatchers.IO) {
        if (!isSignedIn()) return@withContext
        val id = PrefManager.getVal<String>(PrefName.SaninCloudUserId)
        val arr = JSONArray()
        ids.take(4).forEach { arr.put(it) }
        call("PATCH", "/rest/v1/profiles?id=eq.$id", JSONObject().put("selected_badges", arr))
        PrefManager.setVal(PrefName.SaninCloudSelectedBadges, arr.toString())
    }

    suspend fun saveUsername(name: String) = withContext(Dispatchers.IO) {
        if (!isSignedIn()) return@withContext
        val id = PrefManager.getVal<String>(PrefName.SaninCloudUserId)
        val clean = name.trim().take(24)
        call("PATCH", "/rest/v1/profiles?id=eq.$id", JSONObject().put("username", clean))
        PrefManager.setVal(PrefName.SaninCloudUsername, clean)
    }

    suspend fun refreshCustomizationCatalog() = withContext(Dispatchers.IO) {
        val dec = JSONArray(call("GET", "/rest/v1/avatar_decorations?select=*&order=sort_order.asc"))
        val plates = JSONArray(call("GET", "/rest/v1/nameplates?select=*&order=sort_order.asc"))
        decorationDefinitions = (0 until dec.length()).mapNotNull { i ->
            dec.optJSONObject(i)?.let { it.optString("id") to it }
        }.toMap()
        nameplateDefinitions = (0 until plates.length()).mapNotNull { i ->
            plates.optJSONObject(i)?.let { it.optString("id") to it }
        }.toMap()
    }

    suspend fun saveCustomization(decoration: String?, plate: String?) = withContext(Dispatchers.IO) {
        if (!isSignedIn()) return@withContext
        val id = PrefManager.getVal<String>(PrefName.SaninCloudUserId)
        val body = JSONObject().apply {
            put("avatar_decoration", decoration ?: JSONObject.NULL)
            put("nameplate", plate ?: JSONObject.NULL)
        }
        call("PATCH", "/rest/v1/profiles?id=eq.$id", body)
        PrefManager.setVal(PrefName.SaninCloudDecoration, decoration.orEmpty())
        PrefManager.setVal(PrefName.SaninCloudNameplate, plate.orEmpty())
    }

    fun clearLocalProfile() {
        PrefManager.setVal(PrefName.SaninCloudDecoration, "")
        PrefManager.setVal(PrefName.SaninCloudNameplate, "")
        PrefManager.setVal(PrefName.SaninCloudBannerUrl, "")
        SaninCloudCache.clear()
        PrefManager.setVal(PrefName.SaninCloudUsername, "")
        PrefManager.setVal(PrefName.SaninCloudAvatarUrl, "")
        PrefManager.setVal(PrefName.SaninCloudXp, 0)
        PrefManager.setVal(PrefName.SaninCloudLevel, 1)
        PrefManager.setVal(PrefName.SaninCloudEarnedBadges, "[]")
        PrefManager.setVal(PrefName.SaninCloudSelectedBadges, "[]")
    }
}
