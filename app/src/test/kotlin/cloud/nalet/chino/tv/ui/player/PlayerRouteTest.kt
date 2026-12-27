package cloud.nalet.chino.tv.ui.player

import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.compose.runtime.remember
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.media3.common.Player
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import androidx.tv.material3.Text
import cloud.nalet.chino.tv.KeyEventBus
import cloud.nalet.chino.tv.data.api.Segment
import cloud.nalet.chino.tv.ui.navigation.PlayerRoute
import cloud.nalet.chino.tv.ui.navigation.Routes
import kotlinx.coroutines.CompletableDeferred
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock
import java.io.IOException
import java.time.Duration

/**
 * The player's route: a player that was left stays on the screen while it
 * fades, and opens and builds nothing from then on. With the app's own route
 * in a NavHost, over a page to go back to.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w960dp-h540dp-xhdpi")
class PlayerRouteTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val screen by lazy { PlayerOnScreen(compose) }

    @Before
    fun decoders() = screen.decoders()

    @After
    fun stop() = screen.stop()

    private lateinit var nav: NavHostController
    private lateinit var vm: PlayerViewModel

    /** The titles a player was opened for, in turn. */
    private val opened = mutableListOf<String>()

    /** Opens a player over home, and over the pages [under] it. */
    private fun open(vararg under: String) {
        screen.show {
            nav = rememberNavController()
            NavHost(nav, startDestination = "home") {
                composable("home") { Text("home") }
                composable("title") { Text("title") }
                composable(Routes.LIBRARY) { Text("library") }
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
                    val model = remember(entry.id) {
                        screen.viewModel(id).also {
                            opened += id
                            vm = it
                        }
                    }
                    PlayerRoute(nav, entry, model)
                }
            }
        }
        compose.runOnIdle {
            under.forEach { nav.navigate(it) }
            nav.navigate(Routes.player("t1"))
        }
    }

    private val route get() = nav.currentBackStackEntry?.destination?.route

    /** The credits run, their countdown at its last second and 600 ms into
     *  it, and time stands still. */
    private fun lateInTheCountdown() {
        screen.segments = listOf(Segment(kind = "credits", startMs = 6_000_000, endMs = 7_100_000))
        open()
        val player = screen.player()
        compose.runOnIdle {
            // The title has played long enough to go on to another.
            vm.advanceGuard.firstFrame()
            vm.advanceGuard.playing(true)
            ShadowSystemClock.advanceBy(Duration.ofHours(1))
            player.seekTo(6_050_000)
        }
        compose.mainClock.autoAdvance = false
        screen.waitFor("the countdown") { shown("Up next in 3s") }
        compose.mainClock.advanceTimeBy(2_600)
        assertTrue(shown("Up next in 1s"))
    }

    private fun shown(text: String) = compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    /** An intro runs from 3000 s, its countdown at its last second and
     *  600 ms into it, 3050 s in, and time stands still. */
    private fun lateInTheIntro(): Player {
        screen.segments = listOf(Segment(kind = "intro", startMs = 3_000_000, endMs = 3_200_000))
        open()
        val player = screen.player()
        compose.runOnIdle { player.seekTo(3_050_000) }
        compose.mainClock.autoAdvance = false
        screen.waitFor("the countdown") { shown("Skipping intro in 3s") }
        compose.mainClock.advanceTimeBy(2_600)
        assertTrue(shown("Skipping intro in 1s"))
        return player
    }

    /** The countdown's end, while the player still fades, and then the
     *  player gone: it saved the place where it was left. */
    private fun assertLeftAt3050() {
        compose.mainClock.advanceTimeBy(450)
        assertTrue("still fading", screen.playerIsUp)
        compose.mainClock.autoAdvance = true
        screen.waitFor("the player gone") { !screen.playerIsUp }
        screen.waitFor("the place saved") { screen.saved.isNotEmpty() }
        assertEquals(3_050, screen.saved.last())
    }

    @Test
    fun `16_C4 the credits are never skipped by themselves`() {
        val own = cloud.nalet.chino.tv.data.SettingsStore(compose.activity)
        // Without up next taking their place: the setting the app no longer
        // has is kept as it was, on, and ignored.
        kotlinx.coroutines.runBlocking { own.setAutoPlayNext(false) }
        try {
            screen.segments = listOf(Segment(kind = "credits", startMs = 6_000_000, endMs = 7_100_000))
            open()
            val player = screen.player()
            compose.runOnIdle { player.seekTo(6_050_000) }
            compose.mainClock.autoAdvance = false
            repeat(20) {
                compose.mainClock.advanceTimeBy(500)
                Thread.sleep(20)
                org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
                assertEquals(0, compose.onAllNodesWithText("Skipping", substring = true).fetchSemanticsNodes().size)
            }
            compose.mainClock.autoAdvance = true
            assertEquals(6_050_000L, compose.runOnIdle { player.currentPosition })
        } finally {
            kotlinx.coroutines.runBlocking { own.setAutoPlayNext(true) }
        }
    }

    @Test
    fun `the countdown skips the intro`() {
        val player = lateInTheIntro()
        compose.mainClock.advanceTimeBy(450)
        assertEquals(3_200_000L, compose.runOnIdle { player.currentPosition })
    }

    @Test
    fun `Stop late in the intro's countdown skips nothing`() {
        lateInTheIntro()
        pressStop()
        assertLeftAt3050()
        assertEquals("home", route)
    }

    @Test
    fun `Home late in the intro's countdown skips nothing`() {
        lateInTheIntro()
        compose.onNodeWithContentDescription("Home").performSemanticsAction(SemanticsActions.OnClick)
        compose.runOnIdle { assertEquals(Routes.LIBRARY, route) }
        assertLeftAt3050()
        assertEquals(Routes.LIBRARY, route)
    }

    @Test
    fun `a second OK on the stop's back leaves one screen, not two`() {
        screen.tokenFails = IOException("timeout")
        open("title")
        screen.waitFor("the stop") { opened.isNotEmpty() && vm.state.value is PlayerUiState.Error && shown("back") }
        compose.mainClock.autoAdvance = false
        val back = compose.onNodeWithText("back")
        back.performSemanticsAction(SemanticsActions.OnClick)
        compose.mainClock.advanceTimeByFrame()
        back.performSemanticsAction(SemanticsActions.OnClick)
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertEquals("title", route)
    }

    private fun pressStop() = compose.runOnUiThread {
        assertTrue(KeyEventBus.dispatch(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_STOP)))
        assertEquals("home", route)
    }

    @Test
    fun `the countdown opens the next title`() {
        lateInTheCountdown()
        compose.mainClock.advanceTimeBy(450)
        screen.waitFor("the next title") { opened == listOf("t1", "t2") }
    }

    @Test
    fun `Stop late in the countdown leaves for good, and asks for no next title`() {
        lateInTheCountdown()
        val asked = screen.nextAsked
        pressStop()
        // The countdown's end, while the player still fades.
        compose.mainClock.advanceTimeBy(450)
        assertTrue("still fading", screen.playerIsUp)
        compose.mainClock.autoAdvance = true
        screen.waitFor("the player gone") { !screen.playerIsUp }
        assertEquals("home", route)
        assertEquals(listOf("t1"), opened)
        assertEquals(asked, screen.nextAsked)
    }

    @Test
    fun `a player left while the next title is looked up doesn't open it`() {
        lateInTheCountdown()
        val asked = screen.nextAsked
        screen.whenNextAsked = { nav.popBackStack() }
        compose.mainClock.advanceTimeBy(450)
        assertEquals(asked + 1, screen.nextAsked)
        compose.mainClock.autoAdvance = true
        screen.waitFor("the player gone") { !screen.playerIsUp }
        assertEquals("home", route)
        assertEquals(listOf("t1"), opened)
    }

    @Test
    fun `a title that is prepared only while its player fades builds none`() {
        val token = CompletableDeferred<Unit>()
        screen.tokenHeld = token
        open()
        compose.waitForIdle()
        assertEquals(PlayerUiState.Preparing, vm.state.value)
        compose.mainClock.autoAdvance = false
        pressStop()
        token.complete(Unit)
        screen.waitWithoutFrames("the title prepared") { vm.state.value is PlayerUiState.Ready }
        repeat(10) {
            compose.mainClock.advanceTimeByFrame()
            assertFalse(screen.playerIsUp)
        }
        assertTrue("still fading", shown("Preparing…"))
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertEquals("home", route)
        assertFalse(screen.playerIsUp)
    }
}
