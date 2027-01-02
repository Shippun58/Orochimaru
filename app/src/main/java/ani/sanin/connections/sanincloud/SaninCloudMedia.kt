package ani.sanin.connections.sanincloud

import ani.sanin.cloudstream.TmdbStreamResolver
import ani.sanin.connections.simkl.Simkl
import ani.sanin.media.Media
import ani.sanin.media.anime.Anime
import ani.sanin.settings.saving.PrefManager
import ani.sanin.settings.saving.PrefName
import kotlin.math.roundToInt

fun saninCloudSelected(): Boolean =
    PrefManager.getVal<Int>(PrefName.SelectedTracker) == 3 ||
        PrefManager.getVal<String>(PrefName.AnimeCatalogueSource).equals("sanin", true) ||
        PrefManager.getVal<String>(PrefName.ContentSource).equals("sanin", true)

fun shouldUseSimkl(): Boolean = Simkl.token != null && !saninCloudSelected()

fun shouldUseSaninCloud(): Boolean =
    SaninCloud.isSignedIn() && (saninCloudSelected() || Simkl.token == null)

fun Media.saninCloudTarget(): Pair<Int, Long>? {
    val session = TmdbStreamResolver.sessionFor(id)
    if (session != null) return (if (session.mediaType == "tv") 2 else 1) to session.mediaId.toLong()
    if (id > 0) return 0 to id.toLong()
    val malId = idMAL
    if (malId != null && malId > 0) return 0 to malId.toLong()
    return null
}

fun Media.saninCloudTitle(): String? =
    userPreferredName.ifBlank { nameRomaji }.ifBlank { name.orEmpty() }.ifBlank { null }

fun saninCloudStatus(status: String?): Int = when (status) {
    "PLANNING" -> 1
    "CURRENT", "REPEATING" -> 2
    "COMPLETED" -> 3
    "PAUSED" -> 4
    "DROPPED" -> 5
    else -> 0
}

fun saninCloudStatusLabel(status: Int): String = when (status) {
    1 -> "PLANNING"
    2 -> "CURRENT"
    3 -> "COMPLETED"
    4 -> "PAUSED"
    5 -> "DROPPED"
    else -> "CURRENT"
}

fun saninCloudStatusIndex(status: Int): Int = when (status) {
    1 -> 0
    2 -> 1
    3 -> 2
    4 -> 4
    5 -> 5
    else -> 0
}

fun saninCloudStatusFromIndex(index: Int): Int = when (index) {
    0 -> 1
    1, 3 -> 2
    2 -> 3
    4 -> 4
    5 -> 5
    else -> 0
}

fun Media.enqueueCloud(
    status: String? = null,
    progress: Int? = null,
    score: Int? = null,
    rewatches: Int? = null,
    notes: String? = null,
    isFavorite: Boolean? = null,
    deleted: Boolean = false
) {
    if (!SaninCloud.isSignedIn()) return
    val (type, externalId) = saninCloudTarget() ?: return
    SaninCloud.enqueueLibrary(
        mediaType = type,
        externalId = externalId,
        status = saninCloudStatus(status),
        progress = progress,
        score = score?.div(10f),
        isFavorite = isFavorite,
        rewatches = rewatches,
        notes = notes,
        title = saninCloudTitle(),
        deleted = deleted
    )
}

object SaninCloudLibrary {
    fun animeMedia(): List<Media> =
        SaninCloudCache.libraryRows()
            .filter { it.optInt("media_type") == 0 }
            .map { row ->
                val title = row.optString("title").ifBlank { "Anime ${row.optLong("external_id")}" }
                val status = saninCloudStatusLabel(row.optInt("status", 2))
                Media(
                    anime = Anime(totalEpisodes = row.optInt("total_episodes").takeIf { it > 0 }),
                    id = row.optLong("external_id").toInt(),
                    name = title,
                    nameRomaji = title,
                    userPreferredName = title,
                    isAdult = false,
                    userStatus = status,
                    userProgress = row.optInt("progress"),
                    userScore = row.optDouble("score", 0.0).let { (it * 10).roundToInt() },
                    isFav = row.optBoolean("is_favorite"),
                    notes = row.optString("notes").ifBlank { null },
                    userRepeat = row.optInt("rewatches")
                )
            }

    fun tmdbItems(): List<Simkl.SimklWatchedItem> =
        SaninCloudCache.libraryRows()
            .filter { it.optInt("media_type") == 1 || it.optInt("media_type") == 2 }
            .mapNotNull { row -> toTmdbItem(row) }

    fun tmdbContinueItems(): List<Simkl.SimklWatchedItem> {
        val playback = SaninCloudCache.playbackRows()
            .filter { it.optInt("media_type") == 1 || it.optInt("media_type") == 2 }
            .filter { it.optLong("position_ms") > 10000L && !it.optBoolean("completed") }
            .associateBy { it.optInt("media_type") to it.optLong("external_id") }
        val library = tmdbItems().mapNotNull { item ->
            val type = if (item.mediaType == "tv") 2 else if (item.mediaType == "movie") 1 else return@mapNotNull null
            val id = item.ids?.tmdb?.toLong() ?: return@mapNotNull null
            (type to id) to item
        }.toMap()
        val watchingKeys = library.filter { it.value.status == "watching" }.keys
        val keys = (playback.keys + watchingKeys).distinct()
        return keys.mapNotNull { (type, id) ->
            val key = type to id
            val item = library[key] ?: toTmdbItem(
                org.json.JSONObject()
                    .put("media_type", type)
                    .put("external_id", id)
                    .put("title", "TMDB $id")
                    .put("status", 2)
            ) ?: return@mapNotNull null
            val state = playback[key] ?: return@mapNotNull item
            val s = state.optInt("season")
            val e = state.optInt("episode")
            val lastWatched = if (item.mediaType == "tv" && s > 0 && e > 0) "S${s}E$e" else null
            item.copy(
                lastWatched = lastWatched ?: item.lastWatched,
                watchedEpisodesCount = item.watchedEpisodesCount ?: state.optInt("episode")
            )
        }
    }

    private fun toTmdbItem(row: org.json.JSONObject): Simkl.SimklWatchedItem? {
        val type = row.optInt("media_type")
        val id = row.optLong("external_id")
        if (id <= 0L || id > Int.MAX_VALUE) return null
        val title = row.optString("title").ifBlank { "TMDB $id" }
        val ids = Simkl.ScrobbleIds(tmdb = id.toInt())
        val status = when (row.optInt("status", 2)) {
            1 -> "plantowatch"
            2 -> "watching"
            3 -> "completed"
            4 -> "hold"
            5 -> "dropped"
            else -> null
        }
        val rating = row.optDouble("score", 0.0).let { (it * 10).roundToInt() }.takeIf { it > 0 }
        val progress = row.optInt("progress").takeIf { it > 0 }
        return Simkl.SimklWatchedItem(
            status = status,
            userRating = rating,
            watchedEpisodesCount = progress,
            show = if (type == 2) Simkl.SimklShowData(title = title, ids = ids) else null,
            movie = if (type == 1) Simkl.SimklMovieData(title = title, ids = ids) else null
        )
    }
}
