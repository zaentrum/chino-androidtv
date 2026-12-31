package cloud.nalet.chino.tv.ui.player

import android.os.Looper
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import androidx.tv.material3.Text
import cloud.nalet.chino.tv.data.devices.AskAnswer
import cloud.nalet.chino.tv.data.devices.AskedPlayers
import cloud.nalet.chino.tv.data.devices.DeviceAsk
import cloud.nalet.chino.tv.data.play.SessionApi
import cloud.nalet.chino.tv.ui.navigation.NavStartPages
import cloud.nalet.chino.tv.ui.navigation.OpenedPlayerRoute
import cloud.nalet.chino.tv.ui.navigation.Routes
import cloud.nalet.chino.tv.ui.navigation.StartOpenings
import cloud.nalet.chino.tv.ui.theme.ChinoButton
import cloud.nalet.chino.tv.ui.theme.LocalShownReturns
import cloud.nalet.chino.tv.ui.theme.ShownReturns
import cloud.nalet.chino.tv.ui.theme.rememberReturnFocus
import cloud.nalet.chino.tv.ui.theme.requestSoon
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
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

/**
 * A title another device starts while a page or a player is up: the started
 * player comes over it, or takes its place, held and silent; whatever ends the
 * start leads back, to the page with its focus where it was. With the app's
 * own route and pages in a NavHost, the real screen and ExoPlayer, and a
 * server that answers in the test - whose title never gets as far as playing:
 * what comes after that is [DeviceStartTest]'s.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w960dp-h540dp-xhdpi")
class DeviceStartScreenTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val screen by lazy { PlayerOnScreen(compose) }
    private val appScope = CoroutineScope(SupervisorJob())
    private val mainScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val routes = SessionApi { method, _ -> throw IllegalStateException("not a session route: $method") }
    private val players = AskedPlayers(now = SystemClock::elapsedRealtime, mayStart = { true })
    private val openings = StartOpenings()
    private lateinit var nav: NavHostController

    @Before
    fun decoders() = screen.decoders()

    @After
    fun stop() {
        mainScope.cancel()
        screen.stop()
        appScope.cancel()
    }

    /** A home of two controls, and the player's route as the app has it. */
    private fun open() {
        val sessions = routes.sessions(appScope)
        screen.show {
            nav = rememberNavController()
            val shown = remember { ShownReturns() }
            DisposableEffect(nav) {
                players.pages = NavStartPages(nav, openings, shown)
                onDispose { players.pages = null }
            }
            CompositionLocalProvider(LocalShownReturns provides shown) {
                NavHost(nav, startDestination = "home") {
                    composable("home") {
                        val back = rememberReturnFocus()
                        LaunchedEffect(Unit) { if (!back.restore()) requestSoon(back.requester("first")) }
                        Row {
                            ChinoButton(onClick = {}, modifier = back.target("first")) { Text("first") }
                            // It opens a title's player, as a card would.
                            ChinoButton(
                                onClick = { back.opens("second"); nav.navigate(Routes.player("t2")) },
                                modifier = back.target("second"),
                            ) { Text("second") }
                        }
                    }
                    composable(
                        Routes.PLAYER,
                        arguments = listOf(
                            navArgument("itemId") { type = NavType.StringType },
                            navArgument("fromStart") { type = NavType.BoolType; defaultValue = false },
                            navArgument("fromBinge") { type = NavType.BoolType; defaultValue = false },
                            navArgument("resume") { type = NavType.IntType; defaultValue = 0 },
                        ),
                    ) { entry ->
                        val id = entry.arguments?.getString("itemId").orEmpty()
                        OpenedPlayerRoute(nav, entry, openings) { opening ->
                            // Kept by the screen's own store, as the app's is:
                            // cleared as it leaves the stack.
                            viewModel(
                                factory = viewModelFactory {
                                    initializer {
                                        screen.viewModel(id, sessions = sessions, order = opening?.order, again = opening?.again)
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
        screen.focus("second")
    }

    /** A start of another device's, to take over its session "old". */
    private fun start(): Deferred<AskAnswer?> {
        val until = SystemClock.elapsedRealtime() + 20_000
        val ask = DeviceAsk(id = "a1", from = "Alex's phone", what = "start", itemId = "t1", session = "old", endsAtMs = until)
        val started = mainScope.async { players.obey(ask, "viewer") { false } }
        screen.waitFor("the started player") { route == Routes.PLAYER }
        return started
    }

    private val route get() = nav.currentBackStackEntry?.destination?.route

    private val loading get() = compose.onAllNodesWithContentDescription("loading").fetchSemanticsNodes().isNotEmpty()

    /** Runs the main thread and its delayed work until [done]. */
    private fun until(what: String, done: () -> Boolean) {
        screen.waitFor(what) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(20))
            done()
        }
    }

    @Test
    fun `while the title loads nothing of it shows or is saved, and a key leads back to the focus`() {
        open()
        val started = start()
        screen.waitFor("the session opened to take over") { routes.opens.size == 1 }
        compose.waitForIdle()
        assertEquals("old", routes.opens.single().from)
        assertTrue("the loader", loading)

        compose.runOnIdle { players.takesKey(android.view.KeyEvent.KEYCODE_DPAD_CENTER, down = true, repeat = 0) }
        until("the answer") { started.isCompleted && route == "home" }
        compose.waitForIdle()

        assertEquals(AskAnswer.NOT_NOW, started.getCompleted())
        compose.onNodeWithText("second").assertIsFocused()
        assertEquals("nothing is taken", emptyList<Pair<String, String>>(), routes.takes)
        assertEquals("nothing is saved", emptyList<Int>(), screen.saved.toList())
        screen.waitFor("its session ended") { routes.ends == listOf("s1") }
    }

    private val title get() = nav.currentBackStackEntry?.arguments?.getString("itemId")

    @Test
    fun `in the place of a player, that one is opened again where nothing comes of it`() {
        open()
        screen.ok("second")
        screen.player()
        val started = start()
        screen.waitFor("the started title") { title == "t1" }

        compose.runOnIdle { players.takesKey(android.view.KeyEvent.KEYCODE_BACK, down = true, repeat = 0) }
        until("the answer") { started.isCompleted && title == "t2" }
        compose.waitForIdle()

        assertTrue("an ordinary player", !loading)
        screen.player()
        // One player was taken, none added: under it is the page.
        compose.runOnIdle { nav.popBackStack() }
        compose.waitForIdle()
        assertEquals("home", route)
        compose.onNodeWithText("second").assertIsFocused()
    }

    @Test
    fun `after a stop the player that was there stays closed`() {
        open()
        screen.ok("second")
        screen.player()
        val started = start()
        screen.waitFor("the started title") { title == "t1" }

        val stopped = mainScope.async { players.obey(DeviceAsk(id = "a2", what = "stop"), "viewer") { false } }
        until("both answers") { started.isCompleted && stopped.isCompleted && route == "home" }

        assertEquals(AskAnswer.done(), stopped.getCompleted())
        assertEquals(AskAnswer.NOT_NOW, started.getCompleted())
    }

    @Test
    fun `given up in time, the page is back`() {
        open()
        // Four seconds before its end are left for a take: this ask has one
        // second of loading.
        val until = SystemClock.elapsedRealtime() + 5_000
        val ask = DeviceAsk(id = "a1", what = "start", itemId = "t1", session = "old", endsAtMs = until)
        val started = mainScope.async { players.obey(ask, "viewer") { false } }
        screen.waitFor("the started player") { route == Routes.PLAYER }
        until("the answer") { started.isCompleted && route == "home" }
        compose.waitForIdle()

        assertEquals(AskAnswer.NOT_NOW, started.getCompleted())
        assertEquals(emptyList<Pair<String, String>>(), routes.takes)
        compose.onNodeWithText("second").assertIsFocused()
    }
}
