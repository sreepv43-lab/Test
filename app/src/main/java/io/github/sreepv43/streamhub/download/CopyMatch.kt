package io.github.sreepv43.streamhub.download

import java.text.Normalizer

/** A movie or one episode, as a title page or poster knows it. */
data class TitleRef(
    val metaId: String,
    /** The movie's id, or the episode's ("tt0903747:1:2"). */
    val videoId: String,
    val title: String,
    val year: Int? = null,
    val season: Int? = null,
    val episode: Int? = null,
)

/** A file that may be a copy of a title: a download (it knows its ids) or a file found by name. */
data class CopyFile(
    val metaId: String? = null,
    val videoId: String? = null,
    val parsedTitle: String? = null,
    val year: Int? = null,
    val season: Int? = null,
    val episode: Int? = null,
)

/**
 * Decides whether a downloaded or found file is a copy of a title. Files that know their catalogue
 * ids match by id only. Files known just by name need the same title and, to be sure of it, the same
 * year for movies (a "Dune" file without a year is not taken for Dune (2021)) or the same season and
 * episode for series.
 */
object CopyMatch {
    fun matches(ref: TitleRef, file: CopyFile): Boolean {
        if (file.metaId != null) {
            if (file.metaId != ref.metaId) return false
            return file.videoId == null || file.videoId == ref.videoId || ref.videoId == ref.metaId && file.videoId == file.metaId
        }
        val title = file.parsedTitle ?: return false
        if (normalize(title) != normalize(ref.title)) return false
        return if (ref.season != null) {
            file.season == ref.season && file.episode == ref.episode
        } else {
            file.season == null && file.year != null && file.year == ref.year
        }
    }

    /** "The Lord of the Rings: The Return of the King" → "lord of the rings the return of the king". */
    fun normalize(title: String): String =
        Normalizer.normalize(title, Normalizer.Form.NFD)
            .replace(MARKS, "")
            .lowercase()
            .replace("&", " and ")
            .replace(OTHERS, " ")
            .trim()
            .removePrefix("the ")

    /** The first year in a catalogue's "2021" or "2008–2013". */
    fun yearOf(releaseInfo: String?): Int? =
        releaseInfo?.let { YEAR.find(it)?.value?.toIntOrNull() }

    /** Season and episode from a Stremio episode id ("tt0903747:1:2" → 1 to 2). */
    fun episodeOf(videoId: String): Pair<Int, Int>? {
        val parts = videoId.split(':')
        if (parts.size < 3) return null
        val season = parts[parts.size - 2].toIntOrNull() ?: return null
        val episode = parts.last().toIntOrNull() ?: return null
        return season to episode
    }

    private val MARKS = Regex("\\p{M}+")
    private val OTHERS = Regex("[^a-z0-9]+")
    private val YEAR = Regex("(?<!\\d)(19|20)\\d\\d(?!\\d)")
}

/**
 * What posters show for downloaded titles ([DONE], or the percentage of a download in progress),
 * prepared once per change of the copies, off the UI thread. Asking for one poster is then a lookup:
 * posters are built while the page moves, so they must not compare themselves with every file.
 * Same rules as [CopyMatch.matches], but any episode of a series counts.
 */
data class BadgeIndex(
    private val byId: Map<String, Int> = emptyMap(),
    /** Files known by name only: by normalized title and year; year null: any (series). */
    private val byName: Map<Pair<String, Int?>, Int> = emptyMap(),
) {
    /** [name] is the poster's title, normalized (asked for only when there are files known by name). */
    fun badge(metaId: String, year: Int?, name: () -> String): Int? {
        val known = byId[metaId]
        if (known == DONE || byName.isEmpty()) return known
        val title = name()
        return listOfNotNull(known, byName[title to null], year?.let { byName[title to it] }).maxOrNull()
    }

    companion object {
        /** Above every percentage. */
        const val DONE = 101

        /** From every copy's file and its state ([DONE], a percentage, or null: not worth a badge). */
        fun of(files: List<Pair<CopyFile, Int?>>): BadgeIndex {
            val byId = HashMap<String, Int>()
            val byName = HashMap<Pair<String, Int?>, Int>()
            for ((file, state) in files) {
                if (state == null) continue
                if (file.metaId != null) {
                    byId[file.metaId] = maxOf(state, byId[file.metaId] ?: 0)
                } else if (file.parsedTitle != null && (file.season != null || file.year != null)) {
                    val key = CopyMatch.normalize(file.parsedTitle) to file.year.takeIf { file.season == null }
                    byName[key] = maxOf(state, byName[key] ?: 0)
                }
            }
            return BadgeIndex(byId, byName)
        }
    }
}
