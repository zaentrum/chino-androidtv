package cloud.nalet.chino.tv.ui.zap

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import cloud.nalet.chino.tv.data.LocalServer
import cloud.nalet.chino.tv.data.api.StreamTokenResponse
import cloud.nalet.chino.tv.data.auth.ActiveChoice
import cloud.nalet.chino.tv.data.auth.StreamTokenManager
import cloud.nalet.chino.tv.data.model.Item
import cloud.nalet.chino.tv.data.model.ItemsPage
import cloud.nalet.chino.tv.data.play.SessionApi
import cloud.nalet.chino.tv.data.telemetry.Telemetry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Instant
import java.util.concurrent.CountDownLatch
import kotlin.random.Random

/**
 * OK on a Zap card ends Zap's session before the player is opened; BACK, early
 * or late, leaves Zap with a session of its own again.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w960dp-h540dp-xhdpi")
class ZapQuickBackTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val held = CountDownLatch(1)
    private val server = LocalServer { _, path ->
        if ("/play/" in path) held.await()
        null
    }
    private val appScope = CoroutineScope(SupervisorJob())

    @After
    fun stop() {
        held.countDown()
        server.stop()
        appScope.cancel()
    }

    private val routes = SessionApi { method, _ ->
        when (method) {
            "listItems" -> ItemsPage(
                listOf("Harbour Light", "Paper Station", "Quiet Orchard").mapIndexed { i, title ->
                    Item(id = "z$i", title = title, kind = "movie", year = 2010 + i, durationMs = 5_400_000)
                },
            )
            "postTelemetry" -> Unit
            else -> throw IllegalStateException("not asked here")
        }
    }

    private fun waitFor(what: String, done: () -> Boolean) {
        val end = System.nanoTime() + 10_000_000_000
        while (!done()) {
            check(System.nanoTime() < end) { "not in 10 s: $what" }
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
    }

    private fun frames(ms: Long) {
        var left = ms
        while (left > 0) {
            compose.mainClock.advanceTimeBy(50)
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(2)
            left -= 50
        }
    }

    /** OK on the card, [back] after [beforeBackMs], then the next card: where
     *  it ends, how often a session was opened, and the pass fetched with. */
    private fun run(beforeBackMs: Long, back: (NavHostController) -> Unit): String {
        val viewModel = ZapViewModel(
            api = routes.api,
            streamTokens = StreamTokenManager({ ActiveChoice("viewer", 0) }) {
                StreamTokenResponse(token = "account-token", expiresAt = Instant.now().plusSeconds(21_600).toString())
            },
            telemetry = Telemetry(compose.activity) { null },
            baseUrl = server.origin,
            random = Random(468),
            sessions = routes.sessions(appScope),
        )
        lateinit var nav: NavHostController
        compose.setContent {
            nav = rememberNavController()
            NavHost(nav, startDestination = "home") {
                composable("home") { Box {} }
                composable("zap") {
                    ZapScreen(viewModel = viewModel, onExpand = { _, _ -> }, onHome = { nav.popBackStack("home", false) })
                }
                composable("player") { Box {} }
            }
        }
        compose.waitForIdle()
        compose.runOnUiThread { nav.navigate("zap") }
        waitFor("a card") { viewModel.state.value is ZapUiState.Active }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        // What the screen's CENTER key does.
        compose.runOnUiThread {
            viewModel.onExpand(3)
            nav.navigate("player")
        }
        frames(beforeBackMs)
        compose.runOnUiThread { back(nav) }
        frames(3_000)
        val on = nav.currentDestination?.route
        // Then DOWN, as a person would at a card that stands still.
        compose.runOnUiThread { viewModel.zapNext() }
        frames(3_000)
        val segment = "${server.origin}/v1/items/z0/play/seg.m4s?stream=x"
        return "on=$on opens=${routes.opens.size} ahead=${viewModel.signedAhead(segment)?.substringAfter("stream=")}"
    }

    private val backKey: (NavHostController) -> Unit = { compose.activity.onBackPressedDispatcher.onBackPressed() }

    /** What the player's own close does: the remote's Stop, a back button. */
    private val close: (NavHostController) -> Unit = { it.popBackStack() }

    @Test
    fun `BACK key while the screens fade`() {
        assertEquals("on=zap opens=2 ahead=pass-2", run(200, backKey))
    }

    @Test
    fun `the player closed after the screens have faded takes a session again`() {
        assertEquals("on=zap opens=2 ahead=pass-2", run(1_500, close))
    }

    @Test
    fun `the player closed while they fade takes a session again too`() {
        assertEquals("on=zap opens=2 ahead=pass-2", run(200, close))
    }
}
