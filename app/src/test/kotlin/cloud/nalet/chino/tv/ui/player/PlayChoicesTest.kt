package cloud.nalet.chino.tv.ui.player

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.TrackGroup
import androidx.media3.common.Tracks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The audio track the viewer picked, found again among a rebuilt player's
 * (issue 68): another quality can list its tracks in another order, in other
 * formats, or without the one picked.
 */
@RunWith(RobolectricTestRunner::class)
class PlayChoicesTest {
    private val group = Tracks.Group(
        TrackGroup(Format.Builder().setSampleMimeType("audio/mp4a-latm").build()),
        false, intArrayOf(C.FORMAT_HANDLED), booleanArrayOf(false),
    )

    private fun track(id: String, label: String, language: String?) =
        AudioTrack(id = id, label = label, selected = false, group = group, trackIndex = 0, language = language)

    private fun found(pick: AudioTrack, vararg tracks: AudioTrack): String? {
        val choices = PlayChoices().apply { picksAudio(pick) }
        return pickedAudio(tracks.toList(), choices.audio!!)?.id
    }

    private val german = track("a:1", "German • AAC • Stereo", "de")

    @Test
    fun `the same track is found by its label, wherever the new stream lists it`() {
        assertEquals(
            "a:2",
            found(
                german,
                track("a:1", "German • E-AC-3 • 5.1", "de"),
                track("a:2", "German • AAC • Stereo", "de"),
            ),
        )
    }

    @Test
    fun `in another format it is found by its language, however the tag is written`() {
        assertEquals("a:0", found(german, track("a:9", "English • AAC • Stereo", "en"), track("a:0", "German • E-AC-3 • 5.1", "deu")))
    }

    @Test
    fun `of two that read the same it is the one with its id`() {
        assertEquals(
            "a:1",
            found(german, track("a:0", "German • AAC • Stereo", "de"), track("a:1", "German • AAC • Stereo", "de")),
        )
    }

    @Test
    fun `a stream without its language leaves the player's own choice`() {
        assertNull(found(german, track("a:1", "English • AAC • Stereo", "en")))
    }

    @Test
    fun `a track without a language is not taken for another without one`() {
        val commentary = track("a:3", "Commentary • AAC • Stereo", null)
        assertNull(found(commentary, track("a:4", "Unknown • AAC • Stereo", null)))
        assertEquals("a:3", found(commentary, track("a:4", "Unknown", null), track("a:3", "Unknown • AAC", null)))
    }
}
