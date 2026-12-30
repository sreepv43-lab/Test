package io.github.sreepv43.streamhub.media

import io.github.sreepv43.streamhub.addon.Meta
import io.github.sreepv43.streamhub.download.CopyMatch
import java.util.Calendar
import kotlin.math.abs

/** What a video's name says it is: "Dune.Part.Two.2024.2160p.mkv" → Dune Part Two, 2024. */
data class MediaName(val title: String, val year: Int? = null, val season: Int? = null, val episode: Int? = null) {
    val isEpisode: Boolean get() = season != null && episode != null
    val type: String get() = if (isEpisode) "series" else "movie"

    /** Files with the same key are looked up once (all episodes of a series share it). */
    val lookupKey: String get() = "$type|${MediaNames.compact(title)}|${year ?: ""}"
}

/** Reads titles from file and folder names, and picks the catalogue entry that is meant. */
object MediaNames {
    /**
     * [folders] are the file's folders inside its drive, outermost first. They help when the file
     * name alone doesn't say enough: "Dune (2021)/movie.mkv" ([alone]: the only video in there) or
     * "Dark/Season 1/03.mkv".
     */
    fun parse(fileName: String, folders: List<String> = emptyList(), alone: Boolean = false): MediaName {
        val name = clean(fileName.substringBeforeLast('.'))
        val parent = folders.lastOrNull().orEmpty()
        val seasonFolder = SEASON_FOLDER.matchEntire(clean(parent))
        val show = if (seasonFolder != null) folders.dropLast(1).lastOrNull() else parent.ifEmpty { null }

        val match = EPISODE.firstNotNullOfOrNull { it.find(name) }
        val inSeason = if (match == null && seasonFolder != null) LEADING_NUMBER.find(name) else null
        if (match != null || inSeason != null) {
            val season = match?.groupValues?.get(1)?.toIntOrNull() ?: seasonFolder!!.groupValues[1].toInt()
            val episode = (match?.groupValues?.get(2) ?: inSeason!!.groupValues[1]).toInt()
            val own = match?.let { titleOf(name.substring(0, it.range.first)) }?.takeIf { it.title.isNotEmpty() }
            val fromFolder = show?.let { titleOf(clean(it)) }?.takeIf { it.title.isNotEmpty() }
            val chosen = own ?: fromFolder ?: MediaName(name)
            return MediaName(chosen.title, chosen.year, season, episode)
        }

        val own = titleOf(name)
        if (own.year == null && parent.isNotEmpty()) {
            val folder = titleOf(clean(parent))
            val words = { title: String -> CopyMatch.normalize(title).split(' ').filter { it.length > 2 }.toSet() }
            if (folder.year != null && folder.title.isNotEmpty() && (alone || words(folder.title).any { it in words(own.title) })) return folder
        }
        return if (own.title.isEmpty()) MediaName(name.ifEmpty { fileName }) else own
    }

    /** The search result [name] means, or null when none is convincing (better none than a wrong film). */
    fun choose(name: MediaName, results: List<Meta>): Meta? {
        val wanted = compact(name.title)
        if (wanted.isEmpty()) return null
        fun apart(meta: Meta): Int? = CopyMatch.yearOf(meta.releaseInfo)?.let { year -> name.year?.let { abs(it - year) } }
        val same = results.filter { compact(it.name) == wanted }
        if (name.year == null) return same.firstOrNull()
        same.filter { (apart(it) ?: 99) <= 1 }.minByOrNull { apart(it)!! }?.let { return it }
        // Episodes often carry their own year rather than the one the series started.
        if (name.isEpisode) return same.firstOrNull()
        // "Dune" for "Dune: Part One", only with the exact year.
        val words = CopyMatch.normalize(plain(name.title))
        return results.firstOrNull { meta ->
            val other = CopyMatch.normalize(plain(meta.name))
            apart(meta) == 0 && other.isNotEmpty() && words.isNotEmpty() && ("$other ".startsWith("$words ") || "$words ".startsWith("$other "))
        }
    }

    /** For comparing titles: no accents, punctuation, spaces or leading "The" ("Don't Look Up" = "Dont.Look.Up"). */
    fun compact(title: String): String = CopyMatch.normalize(plain(title)).replace(" ", "").ifEmpty { title.lowercase().filter { it.isLetterOrDigit() } }

    private fun plain(title: String) = title.replace(Regex("['’`]"), "")

    private fun clean(name: String): String =
        SITE.replace(name, "").replace('_', ' ').replace('.', ' ').replace(Regex("\\s+"), " ").trim()

    private fun titleOf(name: String): MediaName {
        // The year is the last plausible one: a title can contain one ("Blade Runner 2049 2017").
        val year = YEAR.findAll(name).lastOrNull { it.range.first > 0 && it.groupValues[1].toInt() <= Calendar.getInstance().get(Calendar.YEAR) + 1 }
        val end = listOfNotNull(year?.range?.first, DETAILS.find(name)?.range?.first).minOrNull() ?: name.length
        val title = name.substring(0, end)
            .replace(Regex("[\\[\\](){}]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim(' ', '-', '–', ':')
        return MediaName(title, year?.groupValues?.get(1)?.toIntOrNull())
    }

    private val SITE = Regex(
        "^\\s*(\\[[^\\]]*\\.[a-z]{2,4}[^\\]]*]\\s*[-–]?\\s*|(www\\.)?[\\w-]+\\.(com|net|org|to|in|xyz|pw|cc|me|ws|lol|se|tv|li|io|co|fi|nz|ac|st|mx|bz|ms|ma|ag|win|bid|sx|uk)\\s*[-–]\\s*)",
        RegexOption.IGNORE_CASE,
    )
    private val EPISODE = listOf(
        Regex("(?i)\\bS(\\d{1,2})\\s?[-.]?\\s?E(?:P)?\\s?(\\d{1,3})(?!\\d)"),
        Regex("(?i)\\bSeason\\s?(\\d{1,2})\\s?[-,]?\\s?Episode\\s?(\\d{1,3})\\b"),
        Regex("\\b(\\d{1,2})x(\\d{2,3})\\b"),
    )
    private val SEASON_FOLDER = Regex("(?i)(?:season|series|s)\\s?(\\d{1,2})\\b.*")
    private val LEADING_NUMBER = Regex("(?i)^(?:episode|ep|e)?\\s?(\\d{1,3})\\b")
    private val YEAR = Regex("[(\\[\\s]((?:19|20)\\d{2})(?=\\s|$|[)\\]])")
    private val DETAILS = Regex(
        "(?i)(?<=[\\s(\\[])(2160p|1080p|1080i|720p|576p|480p|4k|uhd|web-?dl|web-?rip|blu-?ray|bd-?rip|br-?rip|hd-?rip|hdtv|dvd-?rip|dvdscr|remux|x264|x265|h ?264|h ?265|hevc|10bit|hdr|hdr10|proper|repack|extended|unrated|remastered|imax|multi|dual audio)\\b",
    )
}
