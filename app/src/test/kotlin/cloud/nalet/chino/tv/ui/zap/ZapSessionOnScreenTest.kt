package cloud.nalet.chino.tv.ui.zap

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.Lifecycle
import cloud.nalet.chino.tv.data.LocalServer
import cloud.nalet.chino.tv.data.auth.ActiveChoice
import cloud.nalet.chino.tv.data.auth.StreamTokenManager
import cloud.nalet.chino.tv.data.api.StreamTokenResponse
import cloud.nalet.chino.tv.data.model.Item
import cloud.nalet.chino.tv.data.model.ItemsPage
import cloud.nalet.chino.tv.data.play.SessionApi
import cloud.nalet.chino.tv.data.telemetry.Telemetry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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
 * Zap's own screen and ExoPlayer in a play session (issue 468, zaentrum): a
 * card's master is asked with the visit's pass, and the remote's Home ends the
 * session.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w960dp-h540dp-xhdpi")
class ZapSessionOnScreenTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val held = CountDownLatch(1)

    /** Holds every stream request: no channel ends or fails by itself. The
     *  server answers one at a time, so artwork is refused at once. */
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

    @Test
    fun `a card is fetched with the visit's pass, and Home ends the session`() {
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
        compose.setContent { ZapScreen(viewModel = viewModel, onExpand = { _, _ -> }, onHome = {}) }
        waitFor("a card") { viewModel.state.value is ZapUiState.Active }
        compose.waitForIdle()
        // Artwork is no stream: it keeps the account's token. The playlists carry the pass.
        fun playlists() = server.seen.filter { "/play/" in it }
        waitFor("its master") { playlists().isNotEmpty() }
        assertTrue(playlists().toString(), playlists().all { "stream=pass-1" in it })
        assertEquals(1, routes.opens.size)

        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        compose.waitForIdle()
        waitFor("the end") { routes.ends == listOf("s1") }
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        compose.waitForIdle()
        assertEquals("paused, it takes nothing", 1, routes.opens.size)
    }
}
