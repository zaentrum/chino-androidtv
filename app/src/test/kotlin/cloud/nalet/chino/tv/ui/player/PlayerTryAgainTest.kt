package cloud.nalet.chino.tv.ui.player

import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import cloud.nalet.chino.tv.data.PlayCaps
import cloud.nalet.chino.tv.data.ProgressSaves
import cloud.nalet.chino.tv.data.SettingsStore
import cloud.nalet.chino.tv.data.api.PlayInfo
import cloud.nalet.chino.tv.data.api.ProgressResponse
import cloud.nalet.chino.tv.data.api.StreamTokenResponse
import cloud.nalet.chino.tv.data.auth.ActiveChoice
import cloud.nalet.chino.tv.data.auth.StreamTokenManager
import cloud.nalet.chino.tv.data.model.Item
import cloud.nalet.chino.tv.data.play.PlayReport
import cloud.nalet.chino.tv.data.play.SessionApi
import cloud.nalet.chino.tv.data.telemetry.Telemetry
import cloud.nalet.chino.tv.feedback.BugReporter
import cloud.nalet.chino.tv.feedback.FilePendingReportStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.io.File
import java.io.IOException
import java.time.Instant

/** "try again" on the error screen works after the app was hidden under it. */
@RunWith(RobolectricTestRunner::class)
class PlayerTryAgainTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val appScope = CoroutineScope(SupervisorJob())

    private val server = SessionApi { method, args ->
        when (method) {
            "getItem" -> Item(id = args[0] as String, title = "A title", kind = "movie", durationMs = 7_200_000)
            "getProgress" -> ProgressResponse(positionSec = 0)
            "playInfo" -> PlayInfo(durationMs = 7_200_000, mode = "transcode")
            "postTelemetry" -> Unit
            else -> throw IllegalStateException("not answered: $method")
        }
    }
    private val sessions = server.sessions(appScope)

    @After
    fun stop() {
        appScope.cancel()
    }

    private val vm by lazy {
        PlayerViewModel(
            api = server.api,
            streamTokens = StreamTokenManager({ ActiveChoice("viewer", 0) }) {
                StreamTokenResponse(token = "account-token", expiresAt = Instant.now().plusSeconds(21_600).toString())
            },
            settingsStore = SettingsStore(ctx),
            telemetry = Telemetry(ctx) { null },
            bugReporter = BugReporter(server.api, emptyMap(), FilePendingReportStore(File(ctx.cacheDir, "try-again-reports"))),
            mode = PlayMode.Title("t1"),
            appScope = appScope,
            progressSaves = ProgressSaves(),
            streamHttpClient = OkHttpClient(),
            baseUrl = "http://127.0.0.1:9",
            playCaps = { PlayCaps(query = "", surround = false) },
            playsFor = { "viewer" },
            clock = { System.nanoTime() / 1_000_000 },
            sessions = sessions,
        )
    }

    private fun waitFor(what: String, done: () -> Boolean) {
        val end = System.nanoTime() + 20_000_000_000
        while (!done()) {
            check(System.nanoTime() < end) { "not in 20 s: $what" }
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
    }

    private fun ready() = waitFor("ready, not ${vm.state.value}") { vm.state.value is PlayerUiState.Ready }

    private fun pass() = (vm.state.value as PlayerUiState.Ready).streamToken

    /** The player is up and its stream then fails until it gives up. */
    private fun untilTheErrorScreen() {
        ready()
        var tries = 0
        while (vm.state.value !is PlayerUiState.Error) {
            check(tries++ < 40) { "no error screen after 40 errors: ${vm.state.value}" }
            vm.onPlayerError(playerError(502), positionMs = 600_000, playWhenReady = true)
            repeat(20) {
                shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(5)
            }
            if (vm.state.value !is PlayerUiState.Error) ready()
        }
    }

    @Test
    fun `no session at the error, the network back while hidden`() {
        server.everyOpen = { IOException("no network") }
        untilTheErrorScreen()
        vm.onLeft()
        server.everyOpen = null
        vm.onShown()
        vm.tryAgain()
        ready()
        vm.reportPlay(PlayReport(paused = false, positionSec = 600, height = 720))
        waitFor("a session in the end") { vm.passNow("") == "pass-1" }
    }

    @Test
    fun `the network still down at the return`() {
        server.everyOpen = { IOException("no network") }
        untilTheErrorScreen()
        vm.onLeft()
        vm.onShown()
        server.everyOpen = null
        vm.tryAgain()
        ready()
        assertEquals("account-token", pass())
    }

    @Test
    fun `a session open at the error`() {
        untilTheErrorScreen()
        vm.onLeft()
        waitFor("the end") { server.ends.isNotEmpty() }
        vm.onShown()
        vm.tryAgain()
        ready()
        assertEquals("pass-2", pass())
    }
}
