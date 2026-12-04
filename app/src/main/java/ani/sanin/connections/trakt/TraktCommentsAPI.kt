package ani.sanin.connections.trakt

import ani.sanin.connections.comments.Comment
import ani.sanin.settings.saving.PrefManager
import ani.sanin.settings.saving.PrefName
import ani.sanin.util.Logger
import eu.kanade.tachiyomi.network.NetworkHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import okhttp3.Request
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.util.concurrent.ConcurrentHashMap

object TraktCommentsAPI {
    private const val BASE = "https://api.trakt.tv"
    const val PAGE_SIZE = 20

    private val client get() = Injekt.get<NetworkHelper>().client
    private val idCache = ConcurrentHashMap<String, Int?>()
    private val reactionCache = ConcurrentHashMap<Int, Map<String, Int>>()

    private val reactionEmoji = mapOf(
        "like" to "👍",
        "dislike" to "👎",
        "love" to "❤️",
        "laugh" to "😂",
        "shocked" to "😲",
        "bravo" to "👏",
        "spoiler" to "🙈",
    )

    fun formatReactions(distribution: Map<String, Int>): String =
        distribution.entries
            .filter { it.value > 0 }
            .sortedByDescending { it.value }
            .joinToString(" ") { "${reactionEmoji[it.key] ?: "💬"} ${it.value}" }

    suspend fun loadComments(
        tmdbId: Int?,
        mediaType: String,
        title: String?,
        year: Int?,
        season: Int? = null,
        episode: Int? = null,
        page: Int = 1,
        sort: String? = null,
        includeReactions: Boolean = false,
    ): List<Comment> = withContext(Dispatchers.IO) {
        val type = if (mediaType.equals("tv", ignoreCase = true)) "show" else "movie"
        val traktId = resolveId(tmdbId, type, title, year)
        if (traktId == null) {
            Logger.log("Trakt comments: no match for tmdb=$tmdbId type=$type title=$title")
            return@withContext emptyList()
        }
        val path = when {
            season != null && episode != null ->
                "/shows/$traktId/seasons/$season/episodes/$episode/comments"
            season != null -> "/shows/$traktId/seasons/$season/comments"
            type == "show" -> "/shows/$traktId/comments"
            else -> "/movies/$traktId/comments"
        }
        val sortKey = when (sort) {
            "highest_rated", "lowest_rated" -> "rating"
            else -> "added"
        }
        val query = "?page=$page&limit=$PAGE_SIZE&sort=$sortKey"
        val items = getList<TraktCommentItem>("$path$query") ?: emptyList()
        Logger.log("Trakt comments: $path -> ${items.size} comments")
        val tagLabel = when {
            season != null && episode != null -> "S${season}E${episode}"
            season != null -> "S${season}"
            else -> null
        }
        val mapped = items.map {
            it.toComment(parentId = null, tag = episode, tagLabel = tagLabel)
        }
        if (!includeReactions) return@withContext mapped
        val semaphore = Semaphore(4)
        coroutineScope {
            mapped.map { comment ->
                async {
                    val distribution = semaphore.withPermit {
                        getReactionSummary(comment.commentId)
                    }?.distribution.orEmpty()
                    comment.copy(traktReactions = distribution.filter { it.value > 0 })
                }
            }.awaitAll()
        }
    }

    suspend fun getReplies(commentId: Int): List<Comment> = withContext(Dispatchers.IO) {
        val items = getList<TraktCommentItem>("/comments/$commentId/replies") ?: emptyList()
        items.map { it.toComment(parentId = commentId) }
    }

    suspend fun getReactionSummary(commentId: Int): TraktReactionSummary? =
        withContext(Dispatchers.IO) {
            reactionCache[commentId]?.let {
                return@withContext TraktReactionSummary(distribution = it)
            }
            val summary = getObject<TraktReactionSummary>("/comments/$commentId/reactions/summary")
            if (summary != null) reactionCache[commentId] = summary.distribution
            summary
        }

    private suspend fun resolveId(tmdbId: Int?, type: String, title: String?, year: Int?): Int? {
        val key = "$type|$tmdbId|${title.orEmpty()}|$year"
        idCache[key]?.let { return it }
        val byId = tmdbId?.let { id ->
            getList<TraktSearchHit>("/search/tmdb/$id?type=$type")
                ?.firstNotNullOfOrNull { it.movie?.ids?.trakt ?: it.show?.ids?.trakt }
        }
        val resolved = byId ?: title?.takeIf { it.isNotBlank() }?.let { name ->
            val yearPart = year?.let { "&year=$it" }.orEmpty()
            getList<TraktSearchHit>("/search?query=${encode(name)}&type=$type$yearPart")
                ?.maxByOrNull { it.score ?: 0.0 }
                ?.let { it.movie?.ids?.trakt ?: it.show?.ids?.trakt }
        }
        idCache[key] = resolved
        return resolved
    }

    private fun encode(value: String): String =
        java.net.URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    private suspend inline fun <reified T> getObject(path: String): T? {
        val key: String = PrefManager.getVal(PrefName.TraktCommentsClientId)
        if (key.isBlank()) return null
        return try {
            val request = Request.Builder()
                .url("$BASE$path")
                .get()
                .addHeader("Content-Type", "application/json")
                .addHeader("trakt-api-version", "2")
                .addHeader("trakt-api-key", key)
                .build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    Logger.log("Trakt comments HTTP ${response.code} for $path")
                    return null
                }
                val body = response.body?.string() ?: return null
                traktJson.decodeFromString<T>(body)
            }
        } catch (e: Exception) {
            Logger.log("Trakt comments failed for $path: ${e.message}")
            null
        }
    }

    private suspend inline fun <reified T> getList(path: String): List<T>? =
        getObject<List<T>>(path)

    private fun TraktCommentItem.toComment(
        parentId: Int?,
        tag: Int? = null,
        tagLabel: String? = null,
    ): Comment {
        val user = user
        val text = comment.orEmpty().let {
            if (spoiler == true) "||$it||" else it
        }
        val gifMarkdown = gif?.url?.let { "\n\n![gif]($it)" }.orEmpty()
        val content = text + gifMarkdown
        return Comment(
            commentId = id ?: 0,
            userId = user?.ids?.slug ?: user?.username.orEmpty(),
            mediaId = 0,
            parentCommentId = parentId ?: this.parentId?.takeIf { it != 0 },
            content = content,
            timestamp = createdAt.orEmpty(),
            deleted = false,
            tag = tag,
            upvotes = likes ?: 0,
            downvotes = 0,
            userVoteType = null,
            username = user?.name ?: user?.username ?: "Trakt user",
            profilePictureUrl = user?.images?.avatar?.full,
            replyCount = replies ?: 0,
            totalVotes = likes ?: 0,
            isTrakt = true,
            traktTagLabel = tagLabel,
        )
    }
}

@Serializable
data class TraktCommentItem(
    val id: Int? = null,
    @SerialName("parent_id") val parentId: Int? = null,
    val comment: String? = null,
    val spoiler: Boolean? = null,
    @SerialName("created_at") val createdAt: String? = null,
    val likes: Int? = null,
    val replies: Int? = null,
    val gif: TraktGif? = null,
    val user: TraktCommentUser? = null,
)

@Serializable
data class TraktGif(
    val url: String? = null,
    val slug: String? = null,
)

@Serializable
data class TraktReactionSummary(
    @SerialName("reaction_count") val reactionCount: Int = 0,
    @SerialName("user_count") val userCount: Int = 0,
    val distribution: Map<String, Int> = emptyMap(),
)

@Serializable
data class TraktCommentUser(
    val username: String? = null,
    val name: String? = null,
    val ids: TraktUserIds? = null,
    val images: TraktUserImages? = null,
)

@Serializable
data class TraktUserImages(
    val avatar: TraktAvatar? = null,
)

@Serializable
data class TraktAvatar(
    val full: String? = null,
)

@Serializable
data class TraktSearchHit(
    val type: String? = null,
    val score: Double? = null,
    val movie: TraktSearchMedia? = null,
    val show: TraktSearchMedia? = null,
)

@Serializable
data class TraktSearchMedia(
    val title: String? = null,
    val year: Int? = null,
    val ids: TraktIds? = null,
)
