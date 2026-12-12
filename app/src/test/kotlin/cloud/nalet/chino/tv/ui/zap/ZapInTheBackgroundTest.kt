package cloud.nalet.chino.tv.ui.zap

import android.os.Looper
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.lifecycle.Lifecycle
import androidx.media3.common.Player
import androidx.media3.ui.PlayerView
import cloud.nalet.chino.tv.data.LocalServer
import cloud.nalet.chino.tv.data.api.ChinoApi
import cloud.nalet.chino.tv.data.auth.ActiveChoice
import cloud.nalet.chino.tv.data.auth.StreamTokenManager
import cloud.nalet.chino.tv.data.model.Item
import cloud.nalet.chino.tv.data.model.ItemsPage
import cloud.nalet.chino.tv.data.telemetry.Telemetry
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import kotlin.random.Random

/**
 * The remote's Home key while Zap plays (issue 28): Zap's player pauses as
 * the activity stops, as a title's player does, and is still paused when
 * the person comes back; a Zap, or a channel, that comes while the app is in
 * the background does not start; and back in front, the channel the person
 * turns to plays, as it always has. Zap is the app's own screen with its own
 * ExoPlayer, the activity the test's, driven through its stop and its start
 * again; the server holds every request, so nothing a channel asks for is
 * answered while the test runs and no channel ends or fails by itself.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w960dp-h540dp-xhdpi")
@OptIn(ExperimentalTestApi::class)
class ZapInTheBackgroundTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val held = CountDownLatch(1)
    private val server = LocalServer { _, _ -> held.await(); null }

    @After
    fun stop() {
        held.countDown()
        server.stop()
    }

    /** chino-api with three titles to zap through, and nothing else. */
    private val api = java.lang.reflect.Proxy.newProxyInstance(
        ChinoApi::class.java.classLoader, arrayOf(ChinoApi::class.java),
    ) { _, method, _ ->
        when (method.name) {
            "listItems" -> ItemsPage(
                listOf("Harbour Light", "Paper Station", "Quiet Orchard").mapIndexed { i, title ->
                    Item(id = "z$i", title = title, kind = "movie", year = 2010 + i, durationMs = 5_400_000)
                },
            )
            "hashCode" -> 0
            "equals" -> false
            "toString" -> "the server"
            else -> throw IllegalStateException("not asked here")
        }
    } as ChinoApi

    private lateinit var viewModel: ZapViewModel

    /** Zap opened, up to its first channel. */
    private fun zap() {
        viewModel = ZapViewModel(
            api = api,
            streamTokens = StreamTokenManager({ ActiveChoice("viewer", 0) }) { error("no token here") },
            telemetry = Telemetry(compose.activity) { null },
            baseUrl = server.origin,
            random = Random(28),
        )
        compose.setContent { ZapScreen(viewModel = viewModel, onExpand = { _, _ -> }, onHome = {}) }
        // Zap reads off the main thread and is handed back to it: under
        // Robolectric what comes back runs only when the main thread is
        // idled, and waiting alone doesn't.
        compose.waitUntil(5_000) {
            shadowOf(Looper.getMainLooper()).idle()
            viewModel.state.value is ZapUiState.Active
        }
        compose.waitForIdle()
    }

    /** The player Zap plays its channels in. */
    private fun zapPlayer(): Player {
        fun find(view: View): Player? = (view as? PlayerView)?.player
            ?: (view as? ViewGroup)?.let { group -> (0 until group.childCount).firstNotNullOfOrNull { find(group.getChildAt(it)) } }
        return compose.runOnIdle { checkNotNull(find(compose.activity.window.decorView)) { "no channel up" } }
    }

    /** The channel the player is on: the title its master is of. */
    private fun Player.channel(): String =
        compose.runOnIdle { checkNotNull(currentMediaItem?.localConfiguration?.uri?.path) { "no channel" } }

    /** The remote's Home key: the launcher comes over the app, whose activity stops. */
    private fun home() {
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        compose.waitForIdle()
    }

    /** The app opened again: its activity in front once more. */
    private fun openedAgain() {
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        compose.waitForIdle()
    }

    private fun press(key: Key) {
        compose.onRoot().performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    @Test
    fun `issue 28 the Home key while Zap plays leaves its player paused, and still paused when the person comes back`() {
        zap()
        val player = zapPlayer()
        assertTrue("plays", compose.runOnIdle { player.playWhenReady })

        home()
        assertFalse("paused", compose.runOnIdle { player.playWhenReady })

        openedAgain()
        assertFalse("still paused", compose.runOnIdle { player.playWhenReady })
    }

    @Test
    fun `issue 28 a Zap opened while the app is in the background does not start, nor does its first channel`() {
        home()
        zap()
        val player = zapPlayer()
        assertTrue("its first channel is up", player.channel().endsWith("/play/master.m3u8"))
        assertFalse("paused as it comes", compose.runOnIdle { player.playWhenReady })

        openedAgain()
        assertFalse("still paused", compose.runOnIdle { player.playWhenReady })
    }

    @Test
    fun `issue 28 a channel that comes by itself while the app is in the background does not start`() {
        zap()
        val player = zapPlayer()
        val first = player.channel()
        home()

        // A dead channel skipped, as the player's error does it.
        compose.runOnIdle { viewModel.zapNext() }
        compose.waitForIdle()

        assertNotEquals("the next channel is up", first, player.channel())
        assertFalse("and paused", compose.runOnIdle { player.playWhenReady })
        openedAgain()
        assertFalse("still paused", compose.runOnIdle { player.playWhenReady })
    }

    @Test
    fun `issue 28 back from the background, the channel the person turns to plays`() {
        zap()
        val player = zapPlayer()
        val first = player.channel()
        home()
        openedAgain()

        press(Key.DirectionDown)

        val next = player.channel()
        assertNotEquals("the next channel is up", first, next)
        assertTrue("and plays", compose.runOnIdle { player.playWhenReady })

        // Paused again, CH- goes back a channel, and that one plays too.
        home()
        openedAgain()
        press(Key.ChannelDown)
        assertTrue("back on the first channel", player.channel() == first)
        assertTrue("and it plays", compose.runOnIdle { player.playWhenReady })
    }
}
