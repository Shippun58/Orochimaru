package ani.sanin.connections.sanincloud

import ani.sanin.settings.saving.PrefManager
import org.json.JSONArray
import org.json.JSONObject

object SaninCloudCache {
    private const val LIBRARY_KEY = "sanin_cloud_cache_library"
    private const val PLAYBACK_KEY = "sanin_cloud_cache_playback"

    fun save(table: String, rows: JSONArray) {
        if (rows.length() == 0) return
        val key = if (table == "library_entries") LIBRARY_KEY else if (table == "playback_state") PLAYBACK_KEY else return
        val existing = read(key)
        val fields = if (table == "library_entries") listOf("media_type", "external_id") else listOf("media_type", "external_id")
        for (i in 0 until rows.length()) {
            val row = rows.optJSONObject(i) ?: continue
            val sig = signature(row, fields)
            var replaced = false
            for (j in 0 until existing.length()) {
                if (signature(existing.optJSONObject(j) ?: continue, fields) == sig) {
                    existing.put(j, row)
                    replaced = true
                    break
                }
            }
            if (!replaced) existing.put(row)
        }
        PrefManager.setCustomVal(key, existing.toString())
    }

    fun library(mediaType: Int, externalId: Long): JSONObject? =
        find(read(LIBRARY_KEY), listOf("media_type", "external_id"), mediaType, externalId)
            ?.takeIf { it.optString("deleted_at").isBlank() }

    fun playback(mediaType: Int, externalId: Long): JSONObject? =
        find(read(PLAYBACK_KEY), listOf("media_type", "external_id"), mediaType, externalId)

    fun libraryRows(): List<JSONObject> =
        read(LIBRARY_KEY).let { arr ->
            (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
                .filter { it.optString("deleted_at").isBlank() }
        }

    fun playbackRows(): List<JSONObject> =
        read(PLAYBACK_KEY).let { arr ->
            (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
        }

    fun clear() {
        PrefManager.setCustomVal(LIBRARY_KEY, "[]")
        PrefManager.setCustomVal(PLAYBACK_KEY, "[]")
    }

    private fun read(key: String): JSONArray {
        val raw = PrefManager.getCustomVal(key, "[]")
        return try {
            JSONArray(raw)
        } catch (_: Exception) {
            JSONArray()
        }
    }

    private fun signature(row: JSONObject, fields: List<String>): String = buildString {
        fields.forEach { append(row.optString(it)).append(':') }
    }

    private fun find(arr: JSONArray, fields: List<String>, mediaType: Int, externalId: Long): JSONObject? {
        val target = signature(JSONObject().put("media_type", mediaType).put("external_id", externalId), fields)
        for (i in 0 until arr.length()) {
            val row = arr.optJSONObject(i) ?: continue
            if (signature(row, fields) == target) return row
        }
        return null
    }
}
