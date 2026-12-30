package cloud.nalet.chino.tv.ui.devices

import cloud.nalet.chino.tv.data.api.Episode
import cloud.nalet.chino.tv.data.api.InfoAudio
import cloud.nalet.chino.tv.data.api.InfoTrack
import cloud.nalet.chino.tv.data.api.PlayInfo
import cloud.nalet.chino.tv.data.api.SidecarSubtitle
import cloud.nalet.chino.tv.data.capsQueryWithEac3
import cloud.nalet.chino.tv.data.devices.DevicePlaying
import cloud.nalet.chino.tv.data.model.Item
import cloud.nalet.chino.tv.data.model.fileEntries
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The tracks a device can be asked for (change 14.C22). */
class RemoteTitleTest {
    private fun audio(rendition: String?, channels: Int = 2, group: String? = null, language: String = "en") =
        InfoAudio(language = language, codec = "aac", channels = channels, group = group, rendition = rendition)

    private val languages = MenuLanguages(subtitle = "de", audio = "en", server = listOf("en", "de"), tv = "en")

    @Test
    fun `a track without a name to ask for is no row`() {
        val rows = audioRows(listOf(audio("a0"), audio(null), audio("a2", language = "de"), audio("not a name!")))
        assertEquals(listOf("a0", "a2"), rows.map { it.name })
    }

    @Test
    fun `audio only where there is a choice`() {
        assertTrue(audioRows(listOf(audio("a0"))).isEmpty())
        assertTrue(audioRows(listOf(audio("a0"), audio(null))).isEmpty())
        assertEquals(2, audioRows(listOf(audio("a0"), audio("a1", language = "de"))).size)
    }

    @Test
    fun `a 5_1 track's twin is the entry right after it, of the same group`() {
        val rows = audioRows(
            listOf(audio("a0", channels = 6, group = "g1"), audio("a1", group = "g1"), audio("a2", language = "de")),
        )
        assertEquals(listOf("a1", null, null), rows.map { it.twin })
    }

    @Test
    fun `no twin without a group, of another group, or where the next is 5_1 too`() {
        fun twin(vararg tracks: InfoAudio) = audioRows(tracks.toList()).first().twin
        assertNull(twin(audio("a0", channels = 6), audio("a1")))
        assertNull(twin(audio("a0", channels = 6, group = "g1"), audio("a1", group = "g2")))
        assertNull(twin(audio("a0", channels = 6, group = "g1"), audio("a1")))
        assertNull(twin(audio("a0", channels = 6, group = "g1"), audio("a1", channels = 6, group = "g1")))
        assertNull(twin(audio("a0", group = "g1"), audio("a1", group = "g1")))
        // Not one further on.
        assertNull(twin(audio("a0", channels = 6, group = "g1"), audio("a1", group = "g2"), audio("a2", group = "g1")))
    }

    @Test
    fun `a subtitle is asked for by its sidecar's id or its stream's index`() {
        assertEquals("abc", subtitleName("side:abc"))
        assertEquals("emb:4", subtitleName("emb:4"))
        assertNull(subtitleName("3#0"))
        assertNull(subtitleName("side:a b"))
    }

    @Test
    fun `the player's menu of sidecars and embedded streams`() {
        val menu = remoteSubtitles(
            sidecars = listOf(SidecarSubtitle(id = "s1", lang = "de", url = "u"), SidecarSubtitle(id = "s 2", lang = "fr", url = "u")),
            embedded = listOf(InfoTrack(index = 3, codec = "subrip", language = "en"), InfoTrack(codec = "subrip", language = "it")),
            languages = languages,
        )!!
        assertEquals(setOf("side:s1", "emb:3"), menu.all.map { it.id }.toSet())
        assertNull(remoteSubtitles(emptyList(), emptyList(), languages))
    }

    private val can = setOf("previous", "next", "audio", "subtitles")

    private fun parts(episode: Int, vararg tracks: InfoAudio) = TitleParts(
        item = Item(id = "e$episode", title = "Part $episode", kind = "episode", parentId = "s1"),
        entries = fileEntries((1..3).map { Episode(id = "e$it", title = "Part $it", parentId = "s1") }),
        info = PlayInfo(audioTracks = tracks.toList()),
    )

    @Test
    fun `14_C22 until the next title is read, previous, next and the menus' button stay where they were`() {
        val second = readInto(null, "d", "e2", can, parts(2, audio("a0"), audio("a1", language = "de")))
        val third = DevicePlaying(itemId = "e3", state = "playing")
        val unread = heldTitle(second, "d", third, can)
        assertTrue(unread.hasPrevious && unread.hasNext && unread.hasTracks)
        assertNull(unread.episodeName)
        assertTrue(unread.audio.isEmpty())

        val read = heldTitle(readInto(second, "d", "e3", can, parts(3, audio("a0"))), "d", third, can)
        assertTrue(read.hasPrevious)
        assertFalse(read.hasNext || read.hasTracks)
    }

    @Test
    fun `14_C22 what was read of a title stays where reading it again fails`() {
        val playing = DevicePlaying(itemId = "e2", state = "playing")
        val held = readInto(null, "d", "e2", can, parts(2, audio("a0"), audio("a1", language = "de")))
        val read = heldTitle(held, "d", playing, can)
        assertEquals("Part 2", read.episodeName)
        assertEquals(read, heldTitle(readInto(held, "d", "e2", can, TitleParts()), "d", playing, can))
    }

    @Test
    fun `14_C22 eac3 is among the caps the tracks are asked with`() {
        assertEquals("avc:2160,eac3", capsQueryWithEac3("avc:2160"))
        assertEquals("eac3,avc:2160", capsQueryWithEac3("eac3,avc:2160"))
        assertEquals("eac3", capsQueryWithEac3(""))
    }

    @Test
    fun `the mark is what the device says`() {
        val menu = remoteSubtitles(
            sidecars = listOf(SidecarSubtitle(id = "s1", lang = "de", url = "u")),
            embedded = listOf(InfoTrack(index = 3, codec = "subrip", language = "en", forced = true)),
            languages = languages,
        )!!
        assertNull(markedSubtitle(menu, null))
        assertEquals("side:s1", markedSubtitle(menu, "s1"))
        // The foreign-language parts are no row: off.
        assertNull(markedSubtitle(menu, "emb:3"))
        assertEquals(NOTHING_MARKED, markedSubtitle(menu, "other"))
    }
}
