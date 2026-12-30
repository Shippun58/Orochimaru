package ani.sanin.connections.sanincloud

import ani.sanin.cloudstream.TmdbStreamResolver
import ani.sanin.media.Media

fun Media.saninCloudTarget(): Pair<Int, Long>? {
    val malId = idMAL
    return when {
        id > 0 -> 0 to id.toLong()
        malId != null && malId > 0 -> {
            val tmdbType = TmdbStreamResolver.sessionFor(id)?.mediaType
            (if (tmdbType == "tv") 2 else 1) to malId.toLong()
        }
        else -> null
    }
}

fun saninCloudStatus(status: String?): Int = when (status) {
    "PLANNING" -> 1
    "CURRENT", "REPEATING" -> 2
    "COMPLETED" -> 3
    "PAUSED" -> 4
    "DROPPED" -> 5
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
        deleted = deleted
    )
}
