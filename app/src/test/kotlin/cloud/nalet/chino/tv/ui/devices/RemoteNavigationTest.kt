package cloud.nalet.chino.tv.ui.devices

import android.app.Application
import android.content.Context
import android.os.Looper
import android.view.KeyEvent as NativeKeyEvent
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.isNotEnabled
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performKeyPress
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
import androidx.test.core.app.ApplicationProvider
import cloud.nalet.chino.tv.ChinoTvApp
import cloud.nalet.chino.tv.data.AppContainer
import cloud.nalet.chino.tv.data.ServerConfig
import cloud.nalet.chino.tv.data.ServerConfigStore
import cloud.nalet.chino.tv.data.addons.HeaderServer
import cloud.nalet.chino.tv.data.addons.Reply
import cloud.nalet.chino.tv.data.auth.Account
import cloud.nalet.chino.tv.data.auth.AccountStore
import cloud.nalet.chino.tv.data.devices.DeviceAsk
import cloud.nalet.chino.tv.data.devices.DevicePlaying
import cloud.nalet.chino.tv.data.devices.OtherDevice
import cloud.nalet.chino.tv.ui.navigation.ChinoTvNavHost
import cloud.nalet.chino.tv.ui.navigation.Routes
import cloud.nalet.chino.tv.ui.theme.ChinoTvTheme
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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
 * The button in the frame and the full controls in the app's own navigation
 * (change 14.C22): from the first row of a page up to the button and back, the
 * button coming and going without taking the focus along, and the remote's
 * keys on the other device only while the controls are open.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w960dp-h540dp-xhdpi")
@OptIn(ExperimentalTestApi::class)
class RemoteNavigationTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val ctx = ApplicationProvider.getApplicationContext<Context>()

    /** The state the other device answers an ask with. */
    @Volatile
    private var answersWith = "playing"

    /** Nothing of a title can be read. */
    @Volatile
    private var broken = false

    private val episodes = (1..6).joinToString(",") {
        """{"id":"e$it","title":"Part $it","season_number":1,"episode_number":$it,"parent_id":"p1"}"""
    }

    /** The server starts titles on devices and moves them there. */
    private var moves = false

    /** What a start waits for; null while it doesn't. */
    @Volatile
    private var startHeld: CountDownLatch? = null

    /** What the movie's player waits for; null while it doesn't. */
    @Volatile
    private var movieHeld: CountDownLatch? = null

    private val server = HeaderServer { seen ->
        val path = seen.path.substringBefore('?')
        if (path.endsWith("/ask") && "\"do\":\"start\"" in seen.body) startHeld?.await(20, TimeUnit.SECONDS)
        if (path == "/api/v1/items/m1/play/info") movieHeld?.await(20, TimeUnit.SECONDS)
        when {
            path == "/api/config" ->
                Reply(200, if (moves) """{"features":{"devices":true,"device_moves":true}}""" else """{"features":{}}""")
            path == "/api/v1/items/m1" -> Reply(200, """{"id":"m1","title":"Quiet Orchard","type":"movie","year":2021,"duration_ms":5400000}""")
            path == "/api/v1/items/m1/progress" -> Reply(200, """{"position_sec":600}""")
            path == "/api/v1/items" -> Reply(200, """{"items":[{"id":"m1","title":"Quiet Orchard","type":"movie","year":2021}]}""")
            path == "/api/v1/me/stream-token" -> Reply(200, """{"stream_token":"t"}""")
            path.endsWith("/ask") -> Reply(200, """{"state":"$answersWith","positionSec":100}""")
            broken -> Reply(503)
            path == "/api/v1/series/p1/episodes" -> Reply(200, """{"seasons":[{"season":1,"episodes":[$episodes]}]}""")
            path.matches(Regex("/api/v1/items/e\\d")) -> Reply(
                200,
                """{"id":"${path.takeLast(2)}","title":"Part ${path.takeLast(1)}","type":"episode","parent_id":"p1"}""",
            )
            path.matches(Regex("/api/v1/items/(x1|e\\d)/play/info")) -> Reply(
                200,
                """{"audio_tracks":[{"language":"en","channels":2,"rendition":"a0"},{"language":"de","channels":2,"rendition":"a1"}]}""",
            )
            path == "/api/v1/items/x1/subtitles" -> Reply(200, """{"subtitles":[{"id":"s1","lang":"de","url":"u"}]}""")
            else -> Reply(404)
        }
    }

    private val accounts = AccountStore(
        ctx.getSharedPreferences("remote-navigation", Context.MODE_PRIVATE).also { it.edit().clear().commit() },
    )

    private lateinit var container: AppContainer
    private lateinit var nav: NavHostController

    @After
    fun stop() = server.stop()

    private fun asks() = server.seen.filter { it.path.endsWith("/ask") }.map { it.body }

    private val playing = DevicePlaying(
        session = "s", itemId = "x1", title = "Show", code = "S01E03", state = "playing", positionSec = 100.0,
        durationSec = 1_000.0, volume = 40.0, muted = false, startedAt = "2026-11-15T18:00:00Z",
    )

    private val bedroom = OtherDevice(
        ref = "d_bed", name = "Bedroom", kind = "tv", playing = playing,
        can = listOf("play", "pause", "seek", "back", "forward", "stop", "volume"),
    )

    private fun heard() = container.remoteDevices.heardFor("anna")

    private fun says(vararg devices: OtherDevice) {
        compose.runOnUiThread { heard().hello("d_own", devices.toList()) }
        settle()
    }

    private fun device(device: OtherDevice) {
        compose.runOnUiThread { heard().device(device) }
        settle()
    }

    private fun settle() {
        repeat(12) {
            compose.mainClock.advanceTimeByFrame()
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    private fun waitFor(what: String, done: () -> Boolean) {
        val end = System.nanoTime() + 20_000_000_000
        while (!done()) {
            check(System.nanoTime() < end) { "$what: not in 20 s; the focus is on " + focusedNow() }
            settle()
            Thread.sleep(10)
        }
    }

    /** What has the focus, by its name, its words or its state. */
    private fun focusedNow(): List<String> = compose.onAllNodes(isFocused()).fetchSemanticsNodes().map { node ->
        node.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString()
            ?: node.config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }
            ?: "unnamed ${node.id}"
    }

    private val clickable = SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick)

    private fun count(matcher: SemanticsMatcher) = compose.onAllNodes(matcher).fetchSemanticsNodes().size

    private val button = hasText("on Bedroom", substring = true) and clickable
    private val pause = hasContentDescription("pause") and clickable
    private val play = hasContentDescription("play") and clickable
    private val close = hasContentDescription("close") and clickable

    private fun focused(what: String, matcher: SemanticsMatcher) = waitFor("the focus on $what") {
        runCatching { compose.onNode(matcher).assertIsFocused() }.isSuccess
    }

    private fun press(key: Key) {
        compose.onRoot().performKeyInput { pressKey(key) }
        settle()
    }

    private fun native(code: Int, action: Int = NativeKeyEvent.ACTION_DOWN, repeat: Int = 0) {
        compose.onRoot().performKeyPress(KeyEvent(NativeKeyEvent(0L, 0L, action, code, repeat)))
        settle()
    }

    private fun tap(code: Int) {
        native(code)
        native(code, NativeKeyEvent.ACTION_UP)
    }

    private fun back() {
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        settle()
    }

    private fun click(what: String, matcher: SemanticsMatcher) {
        waitFor(what) { count(matcher and clickable) == 1 }
        compose.onNode(matcher and clickable).performSemanticsAction(SemanticsActions.OnClick)
        settle()
    }

    private fun start() {
        runBlocking {
            ServerConfigStore(ctx).save(
                ServerConfig(baseUrl = "${server.origin}/api/", issuer = "${server.origin}/realms/test", clientId = "chino-tv"),
            )
            accounts.addOrUpdate(
                Account(
                    id = "anna", displayName = "anna", email = "", accessToken = "anna-token",
                    refreshToken = "refresh", expiresAtEpochMillis = Long.MAX_VALUE, lastUsedAt = 0,
                ),
                setActive = true,
            )
        }
        container = AppContainer(ctx, accounts)
        if (moves) runBlocking { container.serverFeatures.devices() }
        compose.mainClock.autoAdvance = false
        compose.setContent {
            ChinoTvTheme {
                Keyboard()
                nav = rememberNavController()
                ChinoTvNavHost(container, nav)
            }
        }
        compose.runOnUiThread { container.remoteDevices.account("anna") }
        waitFor("home") { count(hasText("play") and clickable) == 1 }
        focused("the hero's play", hasText("play") and clickable)
    }

    /** From what has the focus one UP to the button, the controls opened and
     *  closed again, and DOWN back into the page. */
    private fun upAndBack(page: String, first: SemanticsMatcher) {
        says(bedroom)
        focused("$page's first row", first)
        press(Key.DirectionUp)
        focused("$page: the button", button)
        press(Key.DirectionCenter)
        focused("$page: pause in the controls", pause)
        back()
        focused("$page: the button again", button)
        // Gone while it has the focus: on to the bell or the account.
        says()
        waitFor("$page: no button") { count(button) == 0 }
        assertEquals("$page: the focus is not lost", 1, focusedNow().size)
        // Back while the focus is elsewhere: it stays where it is.
        val there = focusedNow()
        says(bedroom)
        waitFor("$page: the button") { count(button) == 1 }
        assertEquals("$page: the focus stays", there, focusedNow())
    }

    @Test
    fun `up from the hero reaches the button, and ten times open and close`() {
        start()
        // Nothing plays elsewhere: no button, and UP goes where it goes.
        assertEquals(0, count(button))
        upAndBack("home", hasText("play") and clickable)
    }

    @Test
    fun `ten times open and close`() {
        start()
        says(bedroom)
        press(Key.DirectionUp)
        focused("the button", button)
        repeat(10) {
            press(Key.DirectionCenter)
            focused("pause", pause)
            back()
            focused("the button", button)
        }
        press(Key.DirectionDown)
        focused("the hero's play", hasText("play") and clickable)
    }

    @Test
    fun `the button comes and goes without moving the focus`() {
        start()
        val there = focusedNow()
        says(bedroom)
        assertEquals(1, count(button))
        assertEquals(there, focusedNow())
        device(bedroom.copy(playing = playing.copy(state = "paused")))
        assertEquals(1, count(hasText("paused on Bedroom") and clickable))
        assertEquals(there, focusedNow())
        device(bedroom.copy(connected = false))
        assertEquals(1, count(hasText("no connection to Bedroom") and clickable))
        device(bedroom.copy(playing = null))
        assertEquals(0, count(button))
        assertEquals(there, focusedNow())
    }

    @Test
    fun `the focus in the top bar stays while the button comes and goes`() {
        start()
        press(Key.DirectionUp)
        var steps = 0
        // Along the bar: the search field, then what stands right of it.
        repeat(3) {
            val there = focusedNow()
            says(bedroom)
            assertEquals(1, count(button))
            assertEquals("the focus on $there stays", there, focusedNow())
            says()
            waitFor("no button") { count(button) == 0 }
            assertEquals("the focus on $there stays", there, focusedNow())
            press(Key.DirectionRight)
            if (focusedNow() != there) steps++
        }
        assertTrue("the focus moved along the bar", steps > 0)
    }

    @Test
    fun `without a title told the button has its line alone`() {
        start()
        says(bedroom.copy(playing = DevicePlaying(session = "s", state = "playing")))
        assertEquals(1, count(hasText("playing on Bedroom") and clickable))
        assertEquals(0, count(hasText("Show", substring = true)))
    }

    @Test
    fun `back without the button puts the focus where the page had it`() {
        start()
        says(bedroom)
        press(Key.DirectionUp)
        press(Key.DirectionCenter)
        focused("pause", pause)
        // Gone while the controls are open: they close, and no button is left.
        device(bedroom.copy(playing = null))
        assertEquals(0, count(pause))
        waitFor("a focus") { focusedNow().size == 1 }
    }

    @Test
    fun `the controls close without a word of the title when it is gone while away`() {
        start()
        says(bedroom)
        click("the button", hasText("on Bedroom", substring = true))
        compose.runOnUiThread { container.remoteDevices.putAway() }
        settle()
        // Still open, and nothing of the title is drawn.
        assertEquals(1, count(close))
        assertEquals(0, count(hasText("Show")))
        compose.runOnUiThread { container.remoteDevices.inFront() }
        says(bedroom.copy(playing = null))
        assertEquals(0, count(close))
        assertEquals(0, count(button))
    }

    @Test
    fun `the remote's keys reach the other device only while the controls are open`() {
        answersWith = "paused"
        start()
        says(bedroom)
        tap(NativeKeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
        tap(NativeKeyEvent.KEYCODE_MEDIA_FAST_FORWARD)
        assertEquals(emptyList<String>(), asks())

        click("the button", hasText("on Bedroom", substring = true))
        focused("pause", pause)
        // The TV's own stay the TV's; next where the title has none is nothing.
        tap(NativeKeyEvent.KEYCODE_MEDIA_NEXT)
        tap(NativeKeyEvent.KEYCODE_MEDIA_PLAY)
        assertEquals(emptyList<String>(), asks())
        tap(NativeKeyEvent.KEYCODE_MEDIA_PAUSE)
        waitFor("the ask") { asks().size == 1 }
        assertEquals("""{"by":"d_own","do":"pause"}""", asks().single())
        // Its answer shows: paused, so the button says play.
        focused("play", play)
        tap(NativeKeyEvent.KEYCODE_MEDIA_FAST_FORWARD)
        waitFor("forward") { asks().size == 2 }
        tap(NativeKeyEvent.KEYCODE_MEDIA_REWIND)
        waitFor("back") { asks().size == 3 }
        assertEquals(listOf("forward", "back"), asks().drop(1).map { it.substringAfter("\"do\":\"").substringBefore('"') })
    }

    @Test
    fun `a key held down presses once`() {
        start()
        says(bedroom)
        click("the button", hasText("on Bedroom", substring = true))
        focused("pause", pause)
        native(NativeKeyEvent.KEYCODE_DPAD_CENTER)
        native(NativeKeyEvent.KEYCODE_DPAD_CENTER, repeat = 1)
        native(NativeKeyEvent.KEYCODE_DPAD_CENTER, repeat = 2)
        native(NativeKeyEvent.KEYCODE_DPAD_CENTER, NativeKeyEvent.ACTION_UP)
        waitFor("the ask") { asks().isNotEmpty() }
        Thread.sleep(200)
        settle()
        assertEquals(1, asks().size)
    }

    /** The focus on the named element of the controls. */
    private fun take(name: String) {
        compose.onAllNodes(hasContentDescription(name) and SemanticsMatcher.keyIsDefined(SemanticsActions.RequestFocus))
            .onLast()
            .performSemanticsAction(SemanticsActions.RequestFocus)
        settle()
    }

    /** Every element the four directions lead to from where the controls
     *  open, one step at a time: all of [expected], and nothing outside. */
    private fun reaches(device: OtherDevice, expected: Set<String>) {
        start()
        says(device)
        click("the button", hasText("on Bedroom", substring = true))
        focused("pause", pause)
        val ways = mutableMapOf<String, List<String>>()
        val open = ArrayDeque(listOf("pause"))
        val seen = mutableSetOf("pause")
        while (open.isNotEmpty()) {
            val from = open.removeFirst()
            ways[from] = listOf(Key.DirectionUp, Key.DirectionDown, Key.DirectionLeft, Key.DirectionRight).map { key ->
                take(from)
                assertEquals(listOf(from), focusedNow().map { if (it in expected) it else "?$it" })
                press(key)
                val to = focusedNow().single()
                if (seen.add(to)) open.add(to)
                to
            }
        }
        assertEquals("up, down, left, right: $ways", expected, seen)
    }

    @Test
    fun `every button of the controls is reached, and the focus stays in them`() {
        reaches(bedroom, setOf("close", "devices", "seek", "back 10 seconds", "pause", "forward 10 seconds", "mute", "volume", "stop"))
    }

    @Test
    fun `reached without back and forward too`() {
        reaches(bedroom.copy(can = listOf("play", "pause", "stop", "volume")), setOf("close", "devices", "pause", "mute", "volume", "stop"))
    }

    @Test
    fun `reached without volume`() {
        reaches(
            bedroom.copy(can = listOf("play", "pause", "back", "forward", "stop"), playing = playing.copy(volume = null)),
            setOf("close", "devices", "seek", "back 10 seconds", "pause", "forward 10 seconds", "stop"),
        )
    }

    @Test
    fun `skip is reached`() {
        reaches(
            bedroom.copy(can = listOf("play", "pause", "skip", "stop"), playing = playing.copy(part = "intro", volume = null)),
            setOf("close", "devices", "skip intro", "pause", "stop"),
        )
    }

    /** The focus on a page's [first] row, as the rail leaves it there. */
    private fun intoThePage(what: String, first: SemanticsMatcher) {
        waitFor(what) { count(first) == 1 }
        compose.onNode(first).performSemanticsAction(SemanticsActions.RequestFocus)
        focused(what, first)
    }

    @Test
    fun `up from settings' first row reaches the button, and back`() {
        start()
        click("the rail's settings", hasContentDescription("Settings"))
        intoThePage("the account row", hasText("anna") and clickable)
        upAndBack("settings", hasText("anna") and clickable)
    }

    @Test
    fun `up from the movies' first row reaches the button, and back`() {
        start()
        click("the rail's movies", hasContentDescription("Movies"))
        // The first row is the topmost of the filters above the cards.
        waitFor("movies") { count(hasText("play") and clickable) == 0 }
        val first = hasText("all genres") and clickable
        intoThePage("the first row", first)
        upAndBack("movies", first)
    }

    private fun opened(device: OtherDevice = bedroom, vararg others: OtherDevice) {
        start()
        says(device, *others)
        press(Key.DirectionUp)
        focused("the button", button)
        press(Key.DirectionCenter)
        focused("pause", pause)
    }

    private val kitchen = OtherDevice(
        ref = "d_kit", name = "Kitchen", kind = "tablet",
        playing = playing.copy(itemId = "y1", title = "Station", code = null, startedAt = "2026-11-15T17:00:00Z"),
        can = listOf("play", "pause"),
    )

    /** The controls' own, which unlike the frame's has no words on it. */
    private val devicesButton =
        hasContentDescription("devices") and SemanticsMatcher.keyNotDefined(SemanticsProperties.Text)

    @Test
    fun `the list turns the controls to another device, and BACK closes it`() {
        opened(bedroom, kitchen, OtherDevice(ref = "d_idle", name = "Attic"))
        take("devices")
        press(Key.DirectionCenter)
        // The first row that does something; the controls' own is to read.
        focused("the other", hasText("Kitchen") and clickable)
        assertEquals(1, count(hasText("this TV")))
        assertEquals("this TV has nothing to do", 0, count(hasText("this TV") and clickable))
        assertEquals("a row to read", 0, count(hasText("Attic") and clickable))
        assertEquals("the controls' own, said so", 1, count(hasText("Bedroom") and isSelected() and !clickable))
        back()
        focused("devices", devicesButton)

        press(Key.DirectionCenter)
        focused("the other", hasText("Kitchen") and clickable)
        press(Key.DirectionCenter)
        focused("pause", pause)
        assertEquals(1, count(hasText("playing on Kitchen") and !clickable))
        // The button is about the chosen one from now on.
        back()
        assertEquals(1, count(hasText("playing on Kitchen") and clickable))
    }

    @Test
    fun `a list with nothing to choose keeps the focus, and BACK closes it`() {
        opened()
        take("devices")
        press(Key.DirectionCenter)
        assertEquals(1, count(hasText("this TV")))
        assertEquals(0, count((hasText("this TV") or hasText("Bedroom")) and isSelected() and clickable))
        for (key in listOf(Key.DirectionUp, Key.DirectionDown, Key.DirectionLeft, Key.DirectionRight, Key.DirectionCenter)) {
            press(key)
            assertEquals("$key: the list stays", 1, count(hasText("this TV")))
            assertEquals("$key: nothing under it has the focus", 0, count(pause and isFocused()))
        }
        back()
        assertEquals(0, count(hasText("this TV")))
        focused("devices", devicesButton)
    }

    @Test
    fun `a list longer than the screen is seen to its end and back to its start`() {
        val many = (10..30).map { OtherDevice(ref = "d_$it", name = "Room $it") }.toTypedArray()
        opened(bedroom, *many)
        take("devices")
        press(Key.DirectionCenter)
        compose.onNode(hasText("Room 30")).assertIsNotDisplayed()
        repeat(30) { press(Key.DirectionDown) }
        compose.onNode(hasText("Room 30")).assertIsDisplayed()
        repeat(30) { press(Key.DirectionUp) }
        compose.onNode(hasText("this TV")).assertIsDisplayed()
    }

    private val tracks = bedroom.copy(can = listOf("play", "pause", "audio", "subtitles", "stop"))

    @Test
    fun `the menus ask for the row picked, and close back onto their button`() {
        opened(tracks.copy(playing = playing.copy(audio = "a0")))
        val captions = hasContentDescription("audio and subtitles")
        waitFor("the button of the menus") { count(captions) == 1 }
        take("audio and subtitles")
        press(Key.DirectionCenter)
        focused("the mark", hasText("English"))
        back()
        focused("audio and subtitles", captions)
        press(Key.DirectionCenter)
        focused("the mark", hasText("English"))
        press(Key.DirectionDown)
        press(Key.DirectionCenter)
        waitFor("the ask") { asks().size == 1 }
        assertEquals("""{"by":"d_own","do":"audio","track":"a1"}""", asks().single())
        focused("audio and subtitles", captions)
        assertEquals("never the master", 0, server.seen.count { it.path.contains("/x1/play/master.m3u8") })
    }

    @Test
    fun `left and right on the level ask it, muted or not`() {
        opened()
        take("volume")
        press(Key.DirectionRight)
        waitFor("the ask") { asks().size == 1 }
        assertEquals("""{"by":"d_own","do":"volume","level":50}""", asks().single())
    }

    @Test
    fun `back held down with OK goes on only as each is answered`() {
        opened()
        take("back 10 seconds")
        native(NativeKeyEvent.KEYCODE_DPAD_CENTER)
        waitFor("the first") { asks().size == 1 }
        // Answered by now: the next repeat is the next step.
        repeat(20) {
            settle()
            Thread.sleep(10)
        }
        native(NativeKeyEvent.KEYCODE_DPAD_CENTER, repeat = 1)
        waitFor("the second") { asks().size == 2 }
        native(NativeKeyEvent.KEYCODE_DPAD_CENTER, NativeKeyEvent.ACTION_UP)
        assertEquals(listOf("back", "back"), asks().map { it.substringAfter("\"do\":\"").substringBefore('"') })
    }

    /** The bedroom at the second of six episodes, asked for everything. */
    private val atEpisode = bedroom.copy(
        playing = playing.copy(itemId = "e2", code = "S01E02"),
        can = bedroom.can + listOf("next", "previous", "audio", "subtitles"),
    )

    private val byNames = listOf("previous episode", "next episode", "audio and subtitles")

    private fun openedAtEpisode() {
        opened(atEpisode)
        waitFor("the title") { byNames.all { count(hasContentDescription(it)) == 1 } }
    }

    @Test
    fun `14_C22 next episode keeps the focus while the next title is read`() {
        openedAtEpisode()
        take("next episode")
        // The next one can't be read yet.
        broken = true
        device(atEpisode.copy(playing = atEpisode.playing!!.copy(itemId = "e3", code = "S01E03", positionSec = 0.0)))
        waitFor("the reads") { server.seen.any { it.path.startsWith("/api/v1/items/e3") } }
        settle()
        assertEquals(listOf("next episode"), focusedNow())
        press(Key.DirectionCenter)
        waitFor("the ask") { asks().size == 1 }
        assertEquals("""{"by":"d_own","do":"next"}""", asks().single())
    }

    @Test
    fun `14_C22 a server that is away takes no button from the controls`() {
        openedAtEpisode()
        take("next episode")
        broken = true
        compose.runOnUiThread { heard().down() }
        settle()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(11))
        settle()
        assertEquals(listOf(1, 1, 1), byNames.map { count(hasContentDescription(it)) })
        assertEquals(1, count(hasContentDescription("next episode") and isNotEnabled()))
        assertEquals(listOf("next episode"), focusedNow())
    }

    @Test
    fun `14_C22 the focus goes to pause as the button that has it goes`() {
        val skipping = bedroom.copy(can = bedroom.can + "skip", playing = playing.copy(part = "intro"))
        opened(skipping)
        take("skip intro")
        device(skipping.copy(playing = playing.copy(part = null)))
        assertEquals(listOf("pause"), focusedNow())
    }

    @Test
    fun `14_C22 back without the button goes where the page had the focus`() {
        start()
        click("the rail's movies", hasContentDescription("Movies"))
        waitFor("movies") { count(hasText("play") and clickable) == 0 }
        val first = hasText("all genres") and clickable
        intoThePage("the first row", first)
        says(bedroom)
        press(Key.DirectionUp)
        focused("the button", button)
        press(Key.DirectionCenter)
        focused("pause", pause)
        device(bedroom.copy(playing = null))
        focused("the first row", first)
    }

    @Test
    fun `14_C22 back goes to the card that had the focus as the controls opened`() {
        start()
        click("the rail's movies", hasContentDescription("Movies"))
        val card = hasText("Quiet Orchard") and clickable
        intoThePage("the card", card)
        says(bedroom)
        click("the button", hasText("on Bedroom", substring = true))
        focused("pause", pause)
        back()
        focused("the card, not the button", card)
        click("the button", hasText("on Bedroom", substring = true))
        focused("pause", pause)
        device(bedroom.copy(playing = null))
        focused("the card, the button gone", card)
    }

    @Test
    fun `14_C22 the button gone while it has the focus leaves the focus on the account`() {
        start()
        says(bedroom)
        press(Key.DirectionUp)
        focused("the button", button)
        says()
        waitFor("no button") { count(button) == 0 }
        assertEquals(listOf("Avatar for anna"), focusedNow())
    }

    @Test
    @Config(application = ChinoTvApp::class)
    fun `14_C22 the controls close as a player of this app opens`() {
        opened()
        // The player screen reads the app's container.
        ChinoTvApp::class.java.getDeclaredField("container").apply { isAccessible = true }
            .set(ctx as ChinoTvApp, container)
        compose.runOnUiThread { nav.navigate(Routes.player("x1")) }
        settle()
        assertNull(container.remoteDevices.state.value.controls)
        assertEquals(0, count(close))
    }

    @Test
    fun `14_C22 the seek bar has a name and says its place`() {
        opened()
        compose.onNode(hasContentDescription("seek"))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "1:40 of 16:40"))
    }

    @Test
    fun `14_C22 the tracks are asked for with eac3 among this TV's caps`() {
        opened(bedroom.copy(can = bedroom.can + "audio"))
        fun infos() = server.seen.filter { it.path.substringBefore('?') == "/api/v1/items/x1/play/info" }
        waitFor("play info") { infos().isNotEmpty() }
        assertTrue(infos().all { "eac3" in it.path })
    }

    @Test
    fun `a list that changes keeps the focus on the same device, else on the next row`() {
        val hall = kitchen.copy(ref = "d_hal", name = "Loft")
        opened(bedroom, kitchen, hall)
        take("devices")
        press(Key.DirectionCenter)
        focused("the kitchen", hasText("Kitchen") and clickable)
        // Another row goes, or changes: the focus stays.
        says(bedroom, kitchen.copy(playing = kitchen.playing!!.copy(state = "paused")), hall)
        focused("the kitchen still", hasText("Kitchen") and clickable)
        says(bedroom, hall)
        focused("the next row", hasText("Loft") and clickable)
        // Only to read by now: nothing is left to take the focus, and BACK
        // still closes the list.
        says(bedroom, hall.copy(playing = null))
        back()
        assertEquals(0, count(hasText("this TV")))
    }

    private val attic = OtherDevice(ref = "d_att", name = "Attic", kind = "tv", can = listOf("play", "pause", "stop", "start"))

    /** Attic chosen: the button says "ready on Attic". */
    private fun chosen() {
        moves = true
        start()
        says(attic)
        compose.runOnUiThread { container.remoteDevices.choose(attic.ref) }
        says(attic)
    }

    private val readyOn = hasText("ready on Attic")

    @Test
    fun `the button says ready on the chosen device and opens the list, whose own row ends it`() {
        chosen()
        click("the button", readyOn)
        waitFor("the list") { count(hasText("this TV") and clickable) == 1 }
        assertEquals("the controls of a device that plays nothing", 0, count(pause))
        assertEquals("the chosen one again is nothing", 0, count(hasText("Attic") and isSelected() and clickable))
        focused("this TV", hasText("this TV") and clickable)
        press(Key.DirectionCenter)
        waitFor("no choice") { count(readyOn) == 0 }
        assertNull(container.remoteDevices.state.value.chosen)
        assertEquals(emptyList<String>(), asks())
    }

    @Test
    fun `a title's page starts on the chosen device, and says so under its buttons`() {
        chosen()
        click("the rail's movies", hasContentDescription("Movies"))
        click("the card", hasText("Quiet Orchard"))
        waitFor("the page") { count(hasText("start over") and clickable) == 1 }
        val line = readyOn and !clickable
        waitFor("the line") { count(line) == 1 }

        startHeld = CountDownLatch(1)
        click("start over", hasText("start over"))
        waitFor("the ask") { asks().size == 1 }
        for (part in listOf("\"do\":\"start\"", "\"itemId\":\"m1\"", "\"positionSec\":0")) {
            assertTrue("$part in ${asks().single()}", part in asks().single())
        }
        waitFor("loading") { count(hasText("loading on Attic") and !clickable) >= 1 }
        // A second press does nothing until the first is answered.
        click("resume", hasText("resume", substring = true))
        assertEquals(1, asks().size)

        startHeld!!.countDown()
        waitFor("answered") { count(hasText("loading on Attic")) == 0 }
        assertEquals("still the page", Routes.DETAIL, nav.currentBackStackEntry?.destination?.route)
        assertEquals(attic.ref, container.remoteDevices.state.value.chosen)
        assertEquals(1, count(line))
    }

    /** This TV's app as the player's screen finds it. */
    private fun asTheApp() {
        ChinoTvApp::class.java.getDeclaredField("container").apply { isAccessible = true }
            .set(ctx as ChinoTvApp, container)
    }

    private val resume = hasText("resume", substring = true) and clickable

    private fun route() = nav.currentBackStackEntry?.destination?.route

    /** Attic chosen, the movie's page open, the focus on resume - and the app
     *  just back, the list not told anew yet. */
    private fun backOnThePage() {
        chosen()
        click("the rail's movies", hasContentDescription("Movies"))
        click("the card", hasText("Quiet Orchard"))
        waitFor("the page") { count(hasText("start over") and clickable) == 1 }
        intoThePage("resume", resume)
        compose.runOnUiThread {
            container.remoteDevices.putAway()
            container.remoteDevices.inFront()
        }
        settle()
    }

    private fun awaiting() = container.remoteDevices.state.value.awaitingList

    @Test
    fun `just after the app is back play waits for the list, and back or another press ends that`() {
        backOnThePage()
        press(Key.DirectionCenter)
        waitFor("waiting") { awaiting() }
        back()
        assertEquals("back ends the waiting and no more", Routes.DETAIL, route())
        assertEquals(false, awaiting())
        assertNull(container.remoteDevices.state.value.waiting)

        press(Key.DirectionCenter)
        waitFor("waiting again") { awaiting() }
        press(Key.DirectionRight)
        assertEquals("another press ends it", false, awaiting())

        intoThePage("resume", resume)
        press(Key.DirectionCenter)
        waitFor("waiting a third time") { awaiting() }
        says(attic)
        waitFor("the ask") { asks().size == 1 }
        assertEquals(Routes.DETAIL, route())
    }

    @Test
    @Config(application = ChinoTvApp::class)
    fun `without a list in two seconds the title starts here`() {
        backOnThePage()
        asTheApp()
        press(Key.DirectionCenter)
        waitFor("waiting") { awaiting() }
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(1_500))
        settle()
        assertEquals(Routes.DETAIL, route())
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(600))
        waitFor("the player") { route() == Routes.PLAYER }
        assertEquals(emptyList<String>(), asks())
    }

    @Test
    @Config(application = ChinoTvApp::class)
    fun `after a start from another device, back is on the button the list was opened from`() {
        chosen()
        asTheApp()
        press(Key.DirectionUp)
        focused("the button", readyOn and clickable)
        press(Key.DirectionCenter)
        waitFor("the list") { count(hasText("this TV") and clickable) == 1 }
        compose.onNode(hasText("this TV") and clickable)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))

        container.front.resumed = true
        container.front.focused = true
        val ask = DeviceAsk(
            id = "a1", from = "Attic", what = "start", itemId = "m1",
            endsAtMs = android.os.SystemClock.elapsedRealtime() + 20_000,
        )
        // The start takes its time: the page has left the screen under it.
        val movie = CountDownLatch(1).also { movieHeld = it }
        compose.runOnUiThread { MainScope().launch { container.askedPlayers.obey(ask, "anna") { false } } }
        waitFor("the player") { route() == Routes.PLAYER && count(hasContentDescription("Movies")) == 0 }
        compose.runOnUiThread { container.askedPlayers.takesKey(NativeKeyEvent.KEYCODE_BACK, down = true, repeat = 0) }
        movie.countDown()
        waitFor("the page again") { route() == Routes.LIBRARY }
        focused("the button", readyOn and clickable)
    }

    @Test
    fun `no button and no controls without a list`() {
        start()
        assertEquals(0, count(button))
        press(Key.DirectionUp)
        assertEquals(0, count(close))
        assertEquals(emptyList<String>(), asks())
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Composable
    private fun Keyboard() {
        val inputMode = LocalInputModeManager.current
        LaunchedEffect(Unit) { inputMode.requestInputMode(InputMode.Keyboard) }
    }
}
