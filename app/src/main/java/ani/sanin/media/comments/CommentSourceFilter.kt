package ani.sanin.media.comments

import ani.sanin.settings.saving.PrefManager
import ani.sanin.settings.saving.PrefName

object CommentSourceFilter {
    const val ANIKOTO = "anikoto"
    const val DANTOTSU = "dantotsu"

    val available: List<Pair<String, String>> = listOf(
        ANIKOTO to "Anikoto",
        DANTOTSU to "Dantotsu",
    )

    fun enabled(): Set<String> {
        val stored = PrefManager.getVal<Set<String>>(PrefName.CommentSources)
        val valid = available.map { it.first }.toSet()
        val result = stored.intersect(valid)
        return if (result.isEmpty()) valid else result
    }

    fun isEnabled(key: String): Boolean = key in enabled()

    fun save(values: Set<String>) {
        val valid = available.map { it.first }.toSet()
        val result = values.intersect(valid)
        PrefManager.setVal(
            PrefName.CommentSources,
            if (result.isEmpty()) valid else result,
        )
    }

    fun label(): String {
        val current = enabled()
        return when {
            current.size == available.size -> "All sources"
            current.size == 1 -> available.first { it.first in current }.second
            else -> "${current.size} sources"
        }
    }
}
