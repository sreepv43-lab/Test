package io.github.sreepv43.streamhub.media

import io.github.sreepv43.streamhub.addon.Meta
import kotlinx.serialization.Serializable

/** One film or episode that can be watched from storage: a file here, or one on the Home Server. */
data class MediaItem(
    val key: String,
    val fileName: String,
    val sizeBytes: Long,
    val addedAt: Long,
    val placeId: String,
    val where: String,
    val name: MediaName,
    /** file:// or content:// address; null on the Home Server. */
    val uri: String? = null,
    val serverId: String? = null,
    /** "4K · HEVC · Dolby Vision" as far as it is known. */
    val details: String? = null,
    /** Catalogue ids, when it was downloaded by StreamHub (nothing to look up then). */
    val metaId: String? = null,
    val type: String? = null,
    val videoId: String? = null,
    /** It is a StreamHub download on this device, listed in Downloads. */
    val download: Boolean = false,
    /** Parts of it are missing on the Home Server. */
    val incomplete: Boolean = false,
) {
    val lookupKey: String get() = if (metaId != null) "id|$type|$metaId" else name.lookupKey
}

/** What a name was found to be; [metaId] null: looked for, but nothing convincing. */
@Serializable
data class MediaMatch(val metaId: String? = null, val at: Long = 0, /** Chosen by the user. */ val manual: Boolean = false)

data class MediaTitle(val meta: Meta, val items: List<MediaItem>) {
    val addedAt: Long get() = items.maxOf { it.addedAt }
    val isSeries: Boolean get() = meta.type == "series"

    /** The catalogue's id of the film or episode [item] is. */
    fun videoId(item: MediaItem): String = MediaCatalog.videoId(meta, item)
}

data class MediaRow(val id: String, val title: String, val titles: List<MediaTitle>)

/** Turns files and what they were found to be into the titles and rows of the Media page. */
object MediaCatalog {
    fun videoId(meta: Meta, item: MediaItem): String = when {
        item.videoId != null && item.metaId == meta.id -> item.videoId
        meta.type == "series" && item.name.isEpisode -> "${meta.id}:${item.name.season}:${item.name.episode}"
        else -> meta.id
    }

    /** The same file seen twice (a drive of this computer that its Home Server also shares) counts once. */
    fun distinct(items: List<MediaItem>): List<MediaItem> =
        items.sortedBy { it.serverId != null }.distinctBy { it.fileName.lowercase() to it.sizeBytes }

    fun titles(items: List<MediaItem>, matches: Map<String, MediaMatch>, metas: Map<String, Meta>): List<MediaTitle> =
        items.mapNotNull { item -> metaOf(item, matches, metas)?.let { it to item } }
            .groupBy({ it.first.id }, { it })
            .map { (_, found) ->
                MediaTitle(
                    found.first().first,
                    found.map { it.second }.sortedWith(compareBy({ it.name.season ?: 0 }, { it.name.episode ?: 0 }, { -it.sizeBytes })),
                )
            }
            .sortedBy { sortName(it.meta.name) }

    fun metaOf(item: MediaItem, matches: Map<String, MediaMatch>, metas: Map<String, Meta>): Meta? =
        matches[item.lookupKey]?.metaId?.let(metas::get)

    /** Recently added, Movies, Series, then the genres there are enough films of. */
    fun rows(titles: List<MediaTitle>): List<MediaRow> {
        val genres = titles.flatMap { t -> t.meta.genres.map { it to t } }.groupBy({ it.first }, { it.second })
            .filter { it.value.size >= MIN_PER_GENRE }.entries
            .sortedWith(compareBy({ -it.value.size }, { it.key })).take(MAX_GENRES)
        return listOf(
            MediaRow("recent", "Recently added", titles.sortedByDescending { it.addedAt }.take(RECENT)),
            MediaRow("movies", "Movies", titles.filterNot { it.isSeries }),
            MediaRow("series", "Series", titles.filter { it.isSeries }),
        ).filter { it.titles.isNotEmpty() } + genres.map { (genre, list) -> MediaRow("genre-$genre", genre, list) }
    }

    private fun sortName(name: String) = name.lowercase().removePrefix("the ").removePrefix("a ").trim()

    private const val RECENT = 30
    private const val MIN_PER_GENRE = 4
    private const val MAX_GENRES = 10
}
