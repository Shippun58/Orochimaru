package ani.sanin.together

import android.content.Context
import android.content.Intent
import ani.sanin.cloudstream.TmdbPlayerActivity
import ani.sanin.snackString

object WatchRoomPlayerLauncher {
    fun play(context: Context, stream: TogetherStream) {
        if (!TogetherStream.isValidShareUrl(stream.videoUrl)) {
            snackString("Invalid stream URL", null)
            return
        }
        if (stream.videoUrl.startsWith("magnet:", ignoreCase = true)) {
            snackString("Magnet links need the torrent relay, which is not enabled yet", null)
            return
        }
        val headers = HashMap(stream.headers)
        val intent = Intent(context, TmdbPlayerActivity::class.java).apply {
            putExtra(TmdbPlayerActivity.EXTRA_URL, stream.videoUrl)
            putExtra(
                TmdbPlayerActivity.EXTRA_TITLE,
                listOf(stream.mediaTitle, stream.episodeLabel).filter { it.isNotBlank() }.joinToString(" - "),
            )
            putExtra(TmdbPlayerActivity.EXTRA_HEADERS, headers)
        }
        context.startActivity(intent)
    }
}
