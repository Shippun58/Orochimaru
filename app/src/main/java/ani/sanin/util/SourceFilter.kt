package ani.sanin.util

import ani.sanin.settings.saving.PrefManager
import ani.sanin.settings.saving.PrefName

object SourceFilter {
    const val ALL = "all"
    const val ANIYOMI = "aniyomi"
    const val INBUILT = "inbuilt"
    const val BRIDGED = "bridged"
    const val CLOUDSTREAM = "cloudstream"
    const val NUVIO = "nuvio"
    const val STREMIO = "stremio"

    private val animeCategories = listOf(ANIYOMI, INBUILT, BRIDGED)
    private val tmdbCategories = listOf(CLOUDSTREAM, NUVIO, STREMIO)

    private fun categories(anime: Boolean): List<String> =
        if (anime) animeCategories else tmdbCategories

    private fun pref(anime: Boolean) =
        if (anime) PrefName.AnimeSourceFilter else PrefName.TmdbSourceFilter

    fun enabled(anime: Boolean): Set<String> {
        val stored = PrefManager.getVal<Set<String>>(pref(anime))
        val valid = categories(anime).toSet() + ALL
        return stored.filter { it in valid }.toSet().ifEmpty { setOf(ALL) }
    }

    fun isAllowed(anime: Boolean, category: String): Boolean {
        val current = enabled(anime)
        return ALL in current || category in current
    }

    fun isAnimeAllowed(category: String): Boolean = isAllowed(true, category)
    fun isTmdbAllowed(category: String): Boolean = isAllowed(false, category)

    fun save(anime: Boolean, values: Set<String>) {
        val valid = categories(anime).toSet()
        val normalized = if (ALL in values || valid.all { it in values }) {
            setOf(ALL)
        } else {
            values.intersect(valid)
        }
        PrefManager.setVal(pref(anime), normalized.ifEmpty { setOf(ALL) })
    }

    fun options(anime: Boolean): List<Pair<String, String>> =
        listOf(ALL to "All") + if (anime) {
            listOf(
                ANIYOMI to "Aniyomi",
                INBUILT to "Inbuilt",
                BRIDGED to "Bridged",
            )
        } else {
            listOf(
                CLOUDSTREAM to "CloudStream",
                NUVIO to "Nuvio",
                STREMIO to "Stremio",
            )
        }
}
