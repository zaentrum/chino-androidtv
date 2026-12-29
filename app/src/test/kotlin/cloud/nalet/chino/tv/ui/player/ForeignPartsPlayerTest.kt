package cloud.nalet.chino.tv.ui.player

import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.media3.common.C
import androidx.media3.common.Player
import cloud.nalet.chino.tv.KeyEventBus
import cloud.nalet.chino.tv.data.api.SidecarSubtitle
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The foreign-language parts in the player itself (change 12.C4): which
 *  subtitle its ExoPlayer plays, and what the menu and the control bar show. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w960dp-h540dp-xhdpi")
class ForeignPartsPlayerTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private lateinit var screen: PlayerOnScreen

    @Before
    fun open() {
        screen = PlayerOnScreen(compose)
        screen.decoders()
    }

    @After
    fun close() = screen.stop()

    private fun sidecar(id: String, lang: String, forced: Boolean = false) =
        SidecarSubtitle(id = id, lang = lang, url = "/api/v1/play/subs/$id.vtt", format = "webvtt", forced = forced)

    private val both = listOf(
        sidecar("en-parts", "eng", forced = true),
        sidecar("en", "eng"),
        sidecar("de-parts", "ger", forced = true),
        sidecar("de", "ger"),
    )

    private fun play(): Player {
        val vm = screen.viewModel()
        screen.show { PlayerScreen(viewModel = vm) }
        return screen.player()
    }

    /** The side-loaded subtitle [this] plays; null for none. */
    private fun Player.subtitle(): String? = currentTracks.groups
        .filter { it.type == C.TRACK_TYPE_TEXT && it.isSelected }
        .map { sideLoadedId(it.getTrackFormat(0).id) }
        .singleOrNull()

    private fun Player.waitForSubtitle(id: String?) = screen.waitFor("subtitle $id") { subtitle() == id }

    private fun count(text: String) = compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().size

    private fun buttons(name: String) = compose.onAllNodesWithContentDescription(name).fetchSemanticsNodes().size

    private fun openMenu() = screen.ok("Subtitles")

    @Test
    fun `under off the parts of the audio that plays are on, and follow it`() {
        screen.sidecars = both
        val player = play()
        player.waitForSubtitle("side:en-parts")
        screen.ok("Audio track")
        screen.ok("German")
        player.waitForSubtitle("side:de-parts")
        // Still under the viewer's own Off.
        openMenu()
        screen.ok("off")
        player.waitForSubtitle("side:de-parts")
        screen.ok("Audio track")
        screen.ok("English")
        player.waitForSubtitle("side:en-parts")
    }

    @Test
    fun `the menu lists no parts and marks off, and picking a subtitle and off again brings them back`() {
        screen.sidecars = both
        val player = play()
        player.waitForSubtitle("side:en-parts")
        openMenu()
        assertEquals(0, count("foreign"))
        assertEquals(1, count("English"))
        compose.onNode(hasText("off")).assertIsSelected()
        screen.ok("English")
        player.waitForSubtitle("side:en")
        openMenu()
        screen.ok("off")
        player.waitForSubtitle("side:en-parts")
        assertEquals(1, count("Subtitles off"))
    }

    @Test
    fun `a title whose only subtitles are parts, with two audio tracks, has a menu of off alone`() {
        screen.sidecars = listOf(sidecar("en-parts", "eng", forced = true))
        val player = play()
        player.waitForSubtitle("side:en-parts")
        openMenu()
        compose.onNode(hasText("off")).assertIsSelected()
        assertEquals(0, count("English"))
        assertEquals(0, count("No subtitles available"))
        // No parts in the new language: nothing is on.
        screen.ok("off")
        screen.ok("Audio track")
        screen.ok("German")
        player.waitForSubtitle(null)
    }

    @Test
    fun `a title whose only subtitles are parts, with one audio track, has no subtitles button`() {
        screen.sidecars = listOf(sidecar("en-parts", "eng", forced = true))
        screen.master = screen.master.lines().filterNot { "LANGUAGE=\"de\"" in it }.joinToString("\n")
        val player = play()
        player.waitForSubtitle("side:en-parts")
        compose.waitForIdle()
        assertEquals(1, buttons("Playback speed"))
        assertEquals(0, buttons("Subtitles"))
        // The remote's own key opens no menu either.
        compose.runOnIdle { KeyEventBus.dispatch(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_CAPTIONS)) }
        compose.waitForIdle()
        assertEquals(0, count("off"))
    }

    @Test
    fun `a title with a listed subtitle and one audio track keeps its button and the remote's key`() {
        screen.sidecars = listOf(sidecar("en", "eng"))
        screen.master = screen.master.lines().filterNot { "LANGUAGE=\"de\"" in it }.joinToString("\n")
        play()
        screen.waitFor("the subtitles button") { buttons("Subtitles") == 1 }
        compose.runOnIdle { KeyEventBus.dispatch(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_CAPTIONS)) }
        compose.waitForIdle()
        assertEquals(1, count("English"))
    }
}
