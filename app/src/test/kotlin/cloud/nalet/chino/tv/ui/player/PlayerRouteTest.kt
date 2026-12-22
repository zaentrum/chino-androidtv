package cloud.nalet.chino.tv.ui.player

import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.compose.runtime.remember
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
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

    private fun open() {
        screen.show {
            nav = rememberNavController()
            NavHost(nav, startDestination = "home") {
                composable("home") { Text("home") }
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
        compose.runOnIdle { nav.navigate(Routes.player("t1")) }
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
        screen.waitFor("the countdown's last second") { shown("Up next in 1s") }
        compose.mainClock.advanceTimeBy(600)
        assertTrue(shown("Up next in 1s"))
    }

    private fun shown(text: String) = compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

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
