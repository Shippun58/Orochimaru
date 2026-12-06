package ani.sanin.together

import android.content.Context
import ani.sanin.cloudstream.CsInstalledSource
import ani.sanin.cloudstream.TmdbStreamResolver
import ani.sanin.connections.tmdb.TmdbDetail
import ani.sanin.media.anime.Episode
import ani.sanin.plugins.nuvio.NuvioSubtitleResult
import ani.sanin.snackString

object WatchRoomPlayerLauncher {
    suspend fun play(context: Context, stream: TogetherStream) {
        if (!TogetherStream.isValidShareUrl(stream.videoUrl)) {
            snackString("Invalid stream URL")
            return
        }
        if (stream.videoUrl.startsWith("magnet:", ignoreCase = true)) {
            snackString("Magnet links need the torrent relay, which is not enabled yet")
            return
        }

        WatchRoomManager.startWatching(stream)
        val mediaId = (stream.videoUrl.hashCode() % 1_000_000).let { if (it < 0) -it + 1 else it + 1 }
        val title = listOf(stream.mediaTitle, stream.episodeLabel)
            .filter { it.isNotBlank() }.joinToString(" - ")
            .ifBlank { "WatchRoom stream" }
        val detail = TmdbDetail(
            id = mediaId,
            title = title,
            name = title,
            overview = "WatchTogether stream shared by ${stream.sharedBy ?: "room"}",
        )
        val source = CsInstalledSource(
            id = "watchroom",
            name = "WatchRoom",
            version = 1,
            type = "movie",
            lang = "en",
            url = "",
            repoUrl = "",
        )
        val subtitleLinks = stream.subtitles.map {
            NuvioSubtitleResult(url = it.url, language = it.language, name = it.label)
        }
        val link = TmdbStreamResolver.StreamResult.PlayableLink(
            label = "Shared stream",
            url = stream.videoUrl,
            headers = stream.headers,
            subtitles = subtitleLinks,
        )
        val episodes = mapOf("1" to Episode(number = "1", title = title))
        TmdbStreamResolver.launchPlayer(
            context = context,
            mediaId = mediaId,
            mediaType = "movie",
            d = detail,
            source = source,
            season = null,
            epNumber = null,
            links = listOf(link),
            pickedLabel = "Shared stream",
            episodesOverride = episodes,
        )
    }
}
