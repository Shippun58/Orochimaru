package ani.sanin.connections.sanincloud

import ani.sanin.BuildConfig
import ani.sanin.currContext
import ani.sanin.settings.saving.PrefManager
import ani.sanin.settings.saving.PrefName
import android.content.res.Configuration
import eu.kanade.tachiyomi.network.NetworkHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import uy.kohesive.injekt.Injekt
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

    fun isSignedIn(): Boolean = PrefManager.getVal<String>(PrefName.SaninCloudAccessToken).isNotBlank()

    fun email(): String? = PrefManager.getVal<String>(PrefName.SaninCloudEmail).takeIf { it.isNotBlank() }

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

    private fun pending(): JSONObject {
        val raw = PrefManager.getCustomVal(PENDING_KEY, "{}")
        return try {
            JSONObject(raw)
        } catch (_: Exception) {
            JSONObject()
        }
    }

    private fun savePending(data: JSONObject) {
        PrefManager.setCustomVal(PENDING_KEY, data.toString())
    }

    private fun queue(table: String, row: JSONObject, keyFields: JSONArray) {
        val data = pending()
        val list = data.optJSONArray(table) ?: JSONArray()
        val signature = buildString {
            for (i in 0 until keyFields.length()) {
                append(row.optString(keyFields.getString(i)))
                append(':')
            }
        }
        var replaced = false
        for (i in 0 until list.length()) {
            val existing = list.optJSONObject(i) ?: continue
            val existingSignature = buildString {
                for (k in 0 until keyFields.length()) {
                    append(existing.optString(keyFields.getString(k)))
                    append(':')
                }
            }
            if (existingSignature == signature) {
                list.put(i, row)
                replaced = true
                break
            }
        }
        if (!replaced) list.put(row)
        data.put(table, list)
        savePending(data)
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

    private fun call(method: String, path: String, body: JSONObject? = null, authenticated: Boolean = true, prefer: String? = null): String {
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
        val response = Injekt.get<NetworkHelper>().client.newCall(builder.build()).execute()
        response.use {
            val text = it.body?.string().orEmpty()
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
        syncNow()
    }

    suspend fun refreshSession() = withContext(Dispatchers.IO) {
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
    }

    private fun pushTable(table: String, rows: JSONArray, onConflict: String) {
        if (rows.length() == 0) return
        val payload = JSONObject().put("rows", rows)
        call(
            "POST",
            "/rest/v1/$table?on_conflict=$onConflict",
            payload,
            prefer = "resolution=merge-duplicates,return=minimal"
        )
    }

    private fun pullTable(table: String, since: String, limit: Int = 500): JSONArray {
        val encoded = URLEncoder.encode(since, "UTF-8")
        val res = call(
            "GET",
            "/rest/v1/$table?select=*&updated_at=gt.$encoded&order=updated_at.asc&limit=$limit"
        )
        return JSONArray(res)
    }

    suspend fun syncNow() = withContext(Dispatchers.IO) {
        if (!isSignedIn()) return@withContext
        val since = PrefManager.getVal<String>(PrefName.SaninCloudLastSync)
        val data = pending()
        pushTable(
            "library_entries",
            data.optJSONArray("library_entries") ?: JSONArray(),
            "user_id,media_type,external_id"
        )
        pushTable(
            "playback_state",
            data.optJSONArray("playback_state") ?: JSONArray(),
            "user_id,media_type,external_id"
        )
        pushTable(
            "user_repositories",
            data.optJSONArray("user_repositories") ?: JSONArray(),
            "user_id,repo_type,url"
        )

        val device = JSONObject().apply {
            put("device_key", deviceKey())
            put("device_type", deviceType())
            put("last_seen_at", nowIso())
        }
        call(
            "POST",
            "/rest/v1/devices?on_conflict=user_id,device_key",
            JSONObject().put("rows", JSONArray().put(device)),
            prefer = "resolution=merge-duplicates,return=minimal"
        )

        if (since.isNotBlank()) {
            pullTable("library_entries", since)
            pullTable("playback_state", since)
            pullTable("user_repositories", since)
        }
        PrefManager.setVal(PrefName.SaninCloudLastSync, nowIso())
        savePending(JSONObject().apply {
            put("library_entries", JSONArray())
            put("playback_state", JSONArray())
            put("user_repositories", JSONArray())
        })
    }
}
