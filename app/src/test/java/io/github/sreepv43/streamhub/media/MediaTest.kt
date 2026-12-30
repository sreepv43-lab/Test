package io.github.sreepv43.streamhub.media

import io.github.sreepv43.streamhub.addon.Meta
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.RandomAccessFile

class MediaTest {
    @get:Rule val temp = TemporaryFolder()

    private fun parse(path: String, alone: Boolean = false) =
        path.split('/').let { MediaNames.parse(it.last(), it.dropLast(1), alone) }

    @Test fun `film names`() {
        assertEquals(MediaName("Dune Part Two", 2024), parse("Dune.Part.Two.2024.2160p.WEB-DL.DDP5.1.mkv"))
        assertEquals(MediaName("Blade Runner 2049", 2017), parse("Blade Runner 2049 (2017) [1080p].mp4"))
        assertEquals(MediaName("1917", 2019), parse("1917 (2019).mkv"))
        assertEquals(MediaName("Heat"), parse("Heat.1080p.BluRay.x264.mkv"))
        assertEquals(MediaName("Leo", 2023), parse("www.Example.org - Leo (2023) Tamil HDRip.mkv"))
        assertEquals(MediaName("Extended Stay"), parse("Extended Stay.mkv"))
        assertEquals(MediaName("My holiday"), parse("My holiday.mp4"))
    }

    @Test fun `the folder helps when the file name says too little`() {
        assertEquals(MediaName("Dune", 2021), parse("Films/Dune (2021)/movie.mkv", alone = true))
        assertEquals(MediaName("Dune", 2021), parse("Dune (2021)/dune-hd.mkv"))
        assertEquals(MediaName("Heat"), parse("Films 2021/Heat.mkv"))
    }

    @Test fun `episode names`() {
        assertEquals(MediaName("Breaking Bad", null, 1, 2), parse("Breaking.Bad.S01E02.720p.mkv"))
        assertEquals(MediaName("Dark", null, 1, 3), parse("Dark/Season 1/03 - Past and Present.mkv"))
        assertEquals(MediaName("Dark", 2017, 1, 3), parse("Dark (2017)/Season 01/S01E03.mkv"))
        assertEquals(MediaName("The Office", null, 2, 10), parse("The Office 2x10.avi"))
        assertEquals(parse("Dark.S01E01.mkv").lookupKey, parse("dark s02e05.mkv").lookupKey)
    }

    @Test fun `only a convincing result is taken`() {
        val dune84 = Meta("tt1", name = "Dune", releaseInfo = "1984")
        val dune21 = Meta("tt2", name = "Dune: Part One", releaseInfo = "2021")
        val other = Meta("tt3", name = "Dune Drifter", releaseInfo = "2020")
        val all = listOf(dune21, dune84, other)
        assertEquals(dune21, MediaNames.choose(MediaName("Dune", 2021), all))
        assertEquals(dune84, MediaNames.choose(MediaName("Dune", 1984), all))
        assertEquals(dune84, MediaNames.choose(MediaName("Dune", 1985), all))
        assertNull(MediaNames.choose(MediaName("Dune", 2005), all))
        assertNull(MediaNames.choose(MediaName("My holiday"), all))
        val look = Meta("tt4", name = "Don't Look Up", releaseInfo = "2021")
        assertEquals(look, MediaNames.choose(MediaName("Dont Look Up", 2021), listOf(look)))
        val dark = Meta("tt5", "series", "Dark", releaseInfo = "2017–2020")
        assertEquals(dark, MediaNames.choose(MediaName("Dark", 2019, 2, 1), listOf(dark)))
        // Titles without Latin letters are compared as they are, never "all the same".
        assertNull(MediaNames.choose(MediaName("千と千尋"), listOf(Meta("tt6", name = "七人の侍"))))
    }

    private fun video(path: String, bytes: Long = MediaScan.MIN_BYTES, age: Long = 3_600_000) = File(temp.root, path).apply {
        parentFile!!.mkdirs()
        RandomAccessFile(this, "rw").use { it.setLength(bytes) }
        setLastModified(System.currentTimeMillis() - age)
    }

    @Test fun `scan finds films in folders and leaves the rest`() {
        video("Dune (2021)/movie.mkv")
        video("Shows/Dark/Season 1/01.mkv")
        video("Shows/Dark/Season 1/02.mkv")
        video("clip.mp4", 1_000_000)
        video("Dune (2021)/sample.mkv")
        video("copying.mkv", age = 1_000)
        video("\$RECYCLE.BIN/old.mkv")
        video(".torrent-cache/part.mkv")
        video("Windows/system.mkv")
        video("notes.txt")
        val found = MediaScan(MediaPlace("a", "Drive", temp.root)).run()!!
        assertEquals(setOf("Dune (2021)/movie.mkv", "Shows/Dark/Season 1/01.mkv", "Shows/Dark/Season 1/02.mkv"), found.map { it.folder + "/" + it.name }.toSet())
        assertEquals(listOf("movie.mkv"), found.filter { it.alone }.map { it.name })
        // A folder the user added by hand also takes shorter videos.
        video("own/short.mp4", 6_000_000)
        assertEquals(1, MediaScan(MediaPlace("b", "Own", File(temp.root, "own"), added = true)).run()!!.size)
        assertNull(MediaScan(MediaPlace("c", "Gone", File(temp.root, "missing"))).run())
    }

    private fun item(name: MediaName, file: String, size: Long = 1, added: Long = 0, server: Boolean = false) = MediaItem(
        key = file + server, fileName = file, sizeBytes = size, addedAt = added, placeId = "p", where = "Drive", name = name,
        uri = if (server) null else "file:///$file", serverId = if (server) "id" else null,
    )

    @Test fun `files become titles and rows`() {
        val e1 = item(MediaName("Dark", null, 1, 1), "d1.mkv", added = 5)
        val e2 = item(MediaName("Dark", null, 1, 2), "d2.mkv", added = 9)
        val heat = item(MediaName("Heat"), "heat.mkv", added = 7)
        val unknown = item(MediaName("My holiday"), "holiday.mp4")
        val items = MediaCatalog.distinct(listOf(item(MediaName("Heat"), "Heat.mkv", server = true), e2, e1, heat, unknown))
        assertEquals(4, items.size)
        assertTrue(items.none { it.serverId != null })
        val matches = mapOf(e1.lookupKey to MediaMatch("tt1"), heat.lookupKey to MediaMatch("tt2"), unknown.lookupKey to MediaMatch())
        val titles = MediaCatalog.titles(items, matches, mapOf("tt1" to Meta("tt1", "series", "Dark"), "tt2" to Meta("tt2", name = "Heat")))
        assertEquals(listOf("Dark", "Heat"), titles.map { it.meta.name })
        assertEquals(listOf("tt1:1:1", "tt1:1:2"), titles[0].items.map { titles[0].videoId(it) })
        val rows = MediaCatalog.rows(titles)
        assertEquals(listOf("Recently added", "Movies", "Series"), rows.map { it.title })
        assertEquals(listOf("Dark", "Heat"), rows[0].titles.map { it.meta.name })
    }
}
