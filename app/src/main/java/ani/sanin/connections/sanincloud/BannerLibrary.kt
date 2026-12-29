package ani.sanin.connections.sanincloud

import android.content.ContentValues
import android.content.Context
import android.provider.MediaStore
import ani.sanin.settings.saving.PrefManager
import ani.sanin.settings.saving.PrefName
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

object BannerLibrary {
    private const val API = "https://stickerapi.sbs/api"

    fun sortKey(label: String): String = when (label) {
        "New" -> "latest"
        "Oldest" -> "oldest"
        "Featured" -> "featured"
        else -> "downloads"
    }

    fun formatOf(item: JSONObject): String =
        if (item.optString("image").endsWith(".gif", ignoreMissing = true)) "GIF" else "IMAGE"

    suspend fun fetch(page: Int, format: String, sortLabel: String): JSONObject = withContext(Dispatchers.IO) {
        val tag = if (format == "GIF") "gif" else "latest"
        val sort = sortKey(sortLabel)
        val url = "$API/banners?tag=$tag&page=$page&sort=$sort"
        val request = Request.Builder().url(url).get().build()
        val text = ani.sanin.okHttpClient.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw IllegalStateException("Banner list: ${response.code}")
            body
        }
        val data = JSONObject(text)
        if (format == "Static") {
            val all = data.optJSONArray("items") ?: JSONArray()
            val filtered = JSONArray()
            for (i in 0 until all.length()) {
                val item = all.optJSONObject(i) ?: continue
                if (formatOf(item) != "GIF") filtered.put(item)
            }
            data.put("items", filtered)
        }
        data
    }

    fun downloadUrl(item: JSONObject): String {
        val slug = item.optString("slug")
        return "$API/banner/$slug/download"
    }

    suspend fun saveToAccount(item: JSONObject) = withContext(Dispatchers.IO) {
        if (!SaninCloud.isSignedIn()) throw IllegalStateException("Sign in to Sanin Account first")
        val slug = item.optString("slug")
        val name = item.optString("name")
        val image = item.optString("image")
        val format = formatOf(item)
        val row = JSONObject().apply {
            put("slug", slug)
            put("name", name)
            put("image_url", image)
            put("format", format)
        }
        SaninCloud.call(
            "POST",
            "/rest/v1/user_banners?on_conflict=user_id,slug",
            JSONObject().put("rows", JSONArray().put(row)),
            prefer = "resolution=merge-duplicates,return=minimal"
        )
        setActiveBanner(image)
    }

    suspend fun saved(): JSONArray = withContext(Dispatchers.IO) {
        if (!SaninCloud.isSignedIn()) return@withContext JSONArray()
        JSONArray(SaninCloud.call("GET", "/rest/v1/user_banners?select=*&order=downloaded_at.desc"))
    }

    suspend fun setActiveBanner(url: String?) = withContext(Dispatchers.IO) {
        if (!SaninCloud.isSignedIn()) throw IllegalStateException("Sign in to Sanin Account first")
        val id = PrefManager.getVal<String>(PrefName.SaninCloudUserId)
        SaninCloud.call(
            "PATCH",
            "/rest/v1/profiles?id=eq.$id",
            JSONObject().put("banner_url", url ?: JSONObject.NULL)
        )
        PrefManager.setVal(PrefName.SaninCloudBannerUrl, url.orEmpty())
    }

    suspend fun downloadToDevice(context: Context, item: JSONObject) = withContext(Dispatchers.IO) {
        val slug = item.optString("slug")
        val name = item.optString("name").ifBlank { slug }
        val ext = if (formatOf(item) == "GIF") "gif" else "jpg"
        val mime = if (ext == "gif") "image/gif" else "image/jpeg"
        val request = Request.Builder().url(downloadUrl(item)).get().build()
        val bytes = ani.sanin.okHttpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IllegalStateException("Download: ${response.code}")
            response.body?.bytes() ?: ByteArray(0)
        }
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "Sanin_${name}_${slug}.$ext")
            put(MediaStore.Images.Media.MIME_TYPE, mime)
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Sanin")
        }
        val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IllegalStateException("Could not create file")
        context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
    }
}
