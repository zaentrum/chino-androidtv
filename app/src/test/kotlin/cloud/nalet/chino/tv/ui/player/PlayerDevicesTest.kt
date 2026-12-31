package cloud.nalet.chino.tv.ui.player

import android.content.Context
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.test.core.app.ApplicationProvider
import cloud.nalet.chino.tv.ChinoTvApp
import cloud.nalet.chino.tv.data.AppContainer
import cloud.nalet.chino.tv.data.ServerConfig
import cloud.nalet.chino.tv.data.ServerConfigStore
import cloud.nalet.chino.tv.data.addons.HeaderServer
import cloud.nalet.chino.tv.data.addons.Reply
import cloud.nalet.chino.tv.data.auth.Account
import cloud.nalet.chino.tv.data.auth.AccountStore
import cloud.nalet.chino.tv.data.devices.OtherDevice
import cloud.nalet.chino.tv.data.devices.Trouble
import cloud.nalet.chino.tv.data.play.SessionApi
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The player's button **devices** (casting.md 14.7.7), on the player's own
 * screen: there only while another device can start a title, the list it
 * opens, and a row that takes this title away - what the other device is
 * asked, and what the player does with each answer.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w960dp-h540dp-xhdpi")
class PlayerDevicesTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val screen by lazy { PlayerOnScreen(compose) }
    private val appScope = CoroutineScope(SupervisorJob())
    private val routes = SessionApi { method, _ -> throw IllegalStateException("not a session route: $method") }
    private val ctx = ApplicationProvider.getApplicationContext<Context>()

    /** What an ask is answered with, and what it waits for. */
    @Volatile private var answer = Reply(200, """{"state":"playing"}""")
    @Volatile private var held: CountDownLatch? = null

    private val server = HeaderServer { seen ->
        val path = seen.path.substringBefore('?')
        when {
            path == "/api/config" -> Reply(200, """{"features":{"devices":true,"device_moves":true}}""")
            path.endsWith("/ask") -> {
                held?.await(20, TimeUnit.SECONDS)
                answer
            }
            else -> Reply(404)
        }
    }

    private lateinit var container: AppContainer
    private var closed = 0

    @Before
    fun setUp() {
        screen.decoders()
        val accounts = AccountStore(ctx.getSharedPreferences("player-devices", Context.MODE_PRIVATE).also { it.edit().clear().commit() })
        runBlocking {
            ServerConfigStore(ctx).save(
                ServerConfig(baseUrl = "${server.origin}/api/", issuer = "${server.origin}/realms/test", clientId = "chino-tv"),
            )
            accounts.addOrUpdate(
                Account(
                    id = "viewer", displayName = "viewer", email = "", accessToken = "token",
                    refreshToken = "refresh", expiresAtEpochMillis = Long.MAX_VALUE, lastUsedAt = 0,
                ),
                setActive = true,
            )
        }
        container = AppContainer(ctx, accounts)
        ChinoTvApp::class.java.getDeclaredField("container").apply { isAccessible = true }.set(ctx as ChinoTvApp, container)
        runBlocking { container.serverFeatures.devices() }
    }

    @After
    fun stop() {
        held?.countDown()
        screen.stop()
        appScope.cancel()
        server.stop()
    }

    private val kitchen = OtherDevice(ref = "d_kit", name = "Kitchen", kind = "tv", can = listOf("play", "pause", "start"))

    private fun says(vararg devices: OtherDevice) {
        compose.runOnIdle { container.remoteDevices.heardFor("viewer").hello("d_own", devices.toList()) }
        compose.waitForIdle()
    }

    /** The player of "t1", playing; closed, it leaves the screen. */
    private fun open() {
        val sessions = routes.sessions(appScope)
        val viewModel = screen.viewModel(sessions = sessions)
        var shown by mutableStateOf(true)
        screen.show {
            if (shown) {
                PlayerScreen(
                    viewModel = viewModel,
                    onClose = {
                        closed++
                        shown = false
                    },
                )
            }
        }
        screen.player()
        compose.runOnIdle { container.remoteDevices.account("viewer") }
    }

    private fun count(text: String) = compose.onAllNodes(hasText(text)).fetchSemanticsNodes().size

    private val button get() = compose.onAllNodes(hasContentDescription("devices")).fetchSemanticsNodes().size

    private fun asks() = server.seen.filter { it.path.endsWith("/ask") }.map { it.body }

    /** Runs the main thread and its delayed work until [done]. */
    private fun until(what: String, done: () -> Boolean) = screen.waitFor(what) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(20))
        done()
    }

    @Test
    fun `the button is there only while another device can start a title`() {
        open()
        assertEquals("nobody else", 0, button)
        says(kitchen.copy(can = listOf("play", "pause")))
        assertEquals("one that can't", 0, button)
        says(kitchen)
        assertEquals(1, button)
        says(kitchen.copy(connected = false))
        assertEquals("away", 0, button)
    }

    @Test
    fun `the list opens over the player, BACK closes it back onto its button`() {
        open()
        says(kitchen)
        screen.ok("devices")
        assertEquals(1, count("Kitchen"))
        assertEquals("this TV is where it plays", 1, count("this TV"))
        compose.onNode(hasText("Kitchen")).assertIsFocused()
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        until("closed") { count("this TV") == 0 }
        compose.onNodeWithContentDescription("devices").assertIsFocused()
        assertEquals(emptyList<String>(), asks())
        assertEquals(0, closed)
    }

    @Test
    fun `a row takes the title there, and the player is done once it plays there`() {
        open()
        says(kitchen)
        held = CountDownLatch(1)
        screen.ok("devices")
        screen.press(Key.DirectionCenter)
        until("asked") { asks().size == 1 }
        val asked = asks().single()
        // The title as it stands here, to be taken over out of its session.
        for (part in listOf(
            "\"do\":\"start\"", "\"itemId\":\"t1\"", "\"session\":\"s1\"", "\"positionSec\":", "\"paused\":false",
            // No subtitle is on: said as none.
            "\"subtitle\":null",
        )) {
            assertTrue("$part in $asked", part in asked)
        }
        until("on its way") { count("loading on Kitchen") == 1 }
        assertEquals("it plays on meanwhile", 0, closed)
        held!!.countDown()
        until("left") { closed == 1 && !screen.playerIsUp }
        assertEquals("d_kit", container.remoteDevices.state.value.chosen)
        repeat(20) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50))
            Thread.sleep(10)
        }
        // Given up: going, it saves no place over the other device's and ends
        // nothing.
        assertEquals("the place is the other device's to save", emptyList<Int>(), screen.saved.toList())
        assertEquals(emptyList<String>(), routes.ends.toList())
    }

    @Test
    fun `a subtitle no other device would know by name is not said to be none`() {
        // Its playlist lies beside the master: it has no rendition's name.
        screen.master = screen.master
            .replace(
                "#EXT-X-STREAM-INF:",
                "#EXT-X-MEDIA:TYPE=SUBTITLES,GROUP-ID=\"s\",NAME=\"German\",LANGUAGE=\"de\",DEFAULT=NO," +
                    "AUTOSELECT=YES,URI=\"subs.m3u8\"\n#EXT-X-STREAM-INF:",
            )
            .replace("AUDIO=\"a\"", "AUDIO=\"a\",SUBTITLES=\"s\"")
        // One of the menu's first languages.
        screen.subtitleLanguages = listOf("de")
        open()
        says(kitchen)
        screen.ok("Subtitles")
        screen.ok("German")
        screen.ok("devices")
        screen.press(Key.DirectionCenter)
        until("asked") { asks().size == 1 }
        // Left out, the other device takes the person's own choice; null would
        // be none.
        assertTrue(asks().single(), "\"subtitle\"" !in asks().single())
    }

    @Test
    fun `where it doesn't start there the player stays, and says why`() {
        open()
        says(kitchen)
        answer = Reply(409, """{"reason":"cannot_play"}""")
        screen.ok("devices")
        screen.press(Key.DirectionCenter)
        // Said by the frame over the player (RemoteHost).
        until("said") { container.remoteDevices.state.value.said != null }
        assertEquals(Trouble.CannotPlay, container.remoteDevices.state.value.said?.trouble)
        until("the line gone") { count("loading on Kitchen") == 0 }
        assertEquals(0, closed)
        assertEquals(null, container.remoteDevices.state.value.chosen)
    }

    @Test
    fun `the last device gone, the list and the button go and the focus is on play`() {
        open()
        says(kitchen)
        screen.ok("devices")
        says()
        until("gone") { button == 0 && count("this TV") == 0 }
        compose.onNode(hasContentDescription("Play") or hasContentDescription("Pause")).assertIsFocused()

        says(kitchen)
        screen.focus("devices")
        says()
        until("the button gone") { button == 0 }
        compose.onNode(hasContentDescription("Play") or hasContentDescription("Pause")).assertIsFocused()
    }
}
