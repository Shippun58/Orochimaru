package ani.sanin.connections.kinodata

import ani.sanin.connections.tmdb.Tmdb
import ani.sanin.connections.tmdb.TmdbMedia
import ani.sanin.limitedAsyncMap
import ani.sanin.util.Logger
import eu.kanade.tachiyomi.network.NetworkHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.Request
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.net.URLEncoder

@Serializable
private data class KinodataPage(val items: List<KinodataItem> = emptyList())

@Serializable
private data class KinodataItem(
    val title: String? = null,
    @SerialName("title_en") val titleEn: String? = null,
    @SerialName("title_ru") val titleRu: String? = null,
    val year: Int? = null,
    val kind: String? = null,
    @SerialName("tmdb_id") val tmdbId: String? = null,
    @SerialName("tmdb_tv_id") val tmdbTvId: String? = null,
    @SerialName("imdb_id") val imdbId: String? = null,
    @SerialName("poster_url_en") val posterUrlEn: String? = null,
    @SerialName("poster_url_ru") val posterUrlRu: String? = null,
    @SerialName("rating_imdb") val ratingImdb: Double? = null,
    @SerialName("votes_imdb") val votesImdb: Int? = null,
    val genres: List<KinodataGenre> = emptyList()
)

@Serializable
private data class KinodataGenre(val slug: String? = null)

object Kinodata {
    private const val BASE = "https://api.kinodata.space/v1.3"
    private const val KEY = "kd_live_828743a2410ccb3fc79ba8c7a2b800f390d2da29f0df49422caa3c1754c50832"
    private val json = Json { ignoreUnknownKeys = true }
    private val client by lazy {
        Injekt.get<NetworkHelper>().client.newBuilder()
            .callTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
            .build()
    }
    private val genreIds = mapOf(
        "action" to 28,
        "adventure" to 12,
        "animation" to 16,
        "comedy" to 35,
        "crime" to 80,
        "documentary" to 99,
        "drama" to 18,
        "family" to 10751,
        "fantasy" to 14,
        "history" to 36,
        "horror" to 27,
        "music" to 10402,
        "mystery" to 9648,
        "romance" to 10749,
        "thriller" to 53,
        "war" to 10752,
        "western" to 37
    )

    suspend fun exploreRow(row: Tmdb.ExploreRow, mediaType: String, page: Int): List<TmdbMedia> {
        val query = filters(row, mediaType).toMutableList()
        query.add("limit" to "20")
        query.add("offset" to ((page - 1) * 20).toString())
        return fetch(query)
    }

    suspend fun banner(mediaType: String): List<TmdbMedia> {
        val query = filters(Tmdb.ExploreRow.POPULAR, mediaType).toMutableList()
        query.add("limit" to "20")
        return fetch(query).limitedAsyncMap(concurrency = 6) { media ->
            val detail = runCatching { Tmdb.detail(media.type, media.id) }.getOrNull()
            if (detail == null) {
                media
            } else {
                media.copy(
                    overview = detail.overview?.takeIf { it.isNotBlank() } ?: media.overview,
                    backdropPath = detail.backdropPath ?: media.backdropPath,
                    voteAverage = if (detail.voteAverage > 0) detail.voteAverage else media.voteAverage
                )
            }
        }
    }

    private fun filters(row: Tmdb.ExploreRow, mediaType: String): List<Pair<String, String>> {
        val base = when (mediaType) {
            "animation" -> listOf(
                "kind" to "cartoon",
                "kind.not" to "anime",
                "tag" to "Провокационный",
                "age_limit" to "18"
            )
            "tv" -> listOf(
                "kind" to "series,tv_show,mini_series",
                "tag" to "Страстный",
                "age_limit" to "18"
            )
            else -> listOf(
                "kind" to "movie",
                "tag.all" to "Эротический,Откровенный",
                "age_limit" to "18"
            )
        }
        val extra = when (row) {
            Tmdb.ExploreRow.IN_CINEMA -> listOf("released" to "true", "sort" to "-release_date")
            Tmdb.ExploreRow.TRENDING -> listOf("sort" to "-popularity")
            Tmdb.ExploreRow.TOP_RATED -> when (mediaType) {
                "animation" -> listOf("rating_imdb.gte" to "6", "sort" to "-rating_imdb")
                "tv" -> listOf("sort" to "-rating_imdb")
                else -> listOf("rating_imdb.gte" to "5", "votes_imdb.gte" to "100", "sort" to "-rating_imdb")
            }
            Tmdb.ExploreRow.LATEST_RELEASE -> listOf("sort" to "-release_date")
            Tmdb.ExploreRow.UPCOMING -> listOf("sort" to "divergence")
            Tmdb.ExploreRow.POPULAR -> listOf("sort" to "-popularity")
        }
        return base + extra + listOf("has_poster" to "true")
    }

    private suspend fun fetch(query: List<Pair<String, String>>): List<TmdbMedia> =
        withContext(Dispatchers.IO) {
            val url = buildString {
                append(BASE).append("/titles?lang=en&")
                query.forEachIndexed { index, (key, value) ->
                    if (index > 0) append('&')
                    append(key).append('=').append(URLEncoder.encode(value, "UTF-8"))
                }
            }
            runCatching {
                val request = Request.Builder().url(url).header("X-API-Key", KEY).build()
                client.newCall(request).execute().use { response ->
                    if (response.isSuccessful) {
                        val body = response.body?.string().orEmpty()
                        json.decodeFromString<KinodataPage>(body).items.mapNotNull { it.toTmdbMedia() }
                    } else {
                        Logger.log("Kinodata request failed status=" + response.code)
                        emptyList()
                    }
                }
            }.getOrElse { ex ->
                Logger.log("Kinodata request exception=" + (ex.message ?: ex.javaClass.simpleName))
                emptyList()
            }
        }

    private fun KinodataItem.toTmdbMedia(): TmdbMedia? {
        val movieId = tmdbId?.toIntOrNull()
        val tvId = tmdbTvId?.toIntOrNull()
        val id = movieId ?: tvId ?: return null
        val poster = posterUrlEn ?: posterUrlRu ?: return null
        val name = titleEn ?: title ?: titleRu ?: return null
        val isTv = movieId == null && tvId != null
        return TmdbMedia(
            id = id,
            title = if (isTv) null else name,
            name = if (isTv) name else null,
            posterPath = poster,
            backdropPath = poster,
            voteAverage = ratingImdb ?: 0.0,
            voteCount = votesImdb ?: 0,
            releaseDate = year?.let { "$it-01-01" },
            overview = null,
            genreIds = genres.mapNotNull { genreIds[it.slug] },
            mediaType = if (isTv) "tv" else "movie",
            adult = true,
            imdbId = imdbId
        )
    }
}
