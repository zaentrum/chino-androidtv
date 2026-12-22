package cloud.nalet.chino.tv.ui.player

import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import cloud.nalet.chino.tv.data.PlayCaps
import cloud.nalet.chino.tv.data.ProgressSaves
import cloud.nalet.chino.tv.data.SettingsStore
import cloud.nalet.chino.tv.data.api.ChinoApi
import cloud.nalet.chino.tv.data.api.PlayInfo
import cloud.nalet.chino.tv.data.api.ProgressResponse
import cloud.nalet.chino.tv.data.api.QualityRung
import cloud.nalet.chino.tv.data.api.StreamTokenResponse
import cloud.nalet.chino.tv.data.auth.ActiveChoice
import cloud.nalet.chino.tv.data.auth.StreamTokenManager
import cloud.nalet.chino.tv.data.model.Item
import cloud.nalet.chino.tv.data.telemetry.Telemetry
import cloud.nalet.chino.tv.feedback.BugReporter
import cloud.nalet.chino.tv.feedback.FilePendingReportStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.time.Instant

/**
 * Issue 63: a play's links carry a stream token, built once as the play
 * starts. The play asks for a token that outlasts what is left to play; a 401
 * on the media signs a new one and rebuilds the player where it stood, at its
 * quality, with no notice and without asking for the refused link again; a
 * 401 on a token just signed anew stops with the sentence for a sign-in the
 * server did not accept. The player's view model runs as the player screen
 * drives it, against a chino-api that answers in the test, under a clock of
 * the test's.
 */
@RunWith(RobolectricTestRunner::class)
class StreamTokenRefusedTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val appScope = CoroutineScope(SupervisorJob())

    @After
    fun stop() = appScope.cancel()

    /** The wall clock the tokens live by, and the clock the player counts by. */
    private var wall = Instant.parse("2026-01-10T20:00:00Z").toEpochMilli()
    private var elapsed = 1_000_000L

    private var minted = 0

    /** How long the next token minted lives. */
    private var lifeMs = 6L * 60 * 60 * 1000

    private val tokens = StreamTokenManager(
        activeChoice = { ActiveChoice("viewer", 0) },
        mint = {
            minted += 1
            StreamTokenResponse(token = "token-$minted", expiresAt = Instant.ofEpochMilli(wall + lifeMs).toString())
        },
        now = { wall },
    )

    /** How the server serves the title: on the fly with a ladder, or packaged. */
    private var servedMode = "transcode"

    /** A two-hour title. */
    private val durationMs = 2L * 60 * 60 * 1000

    private val api = java.lang.reflect.Proxy.newProxyInstance(
        ChinoApi::class.java.classLoader, arrayOf(ChinoApi::class.java),
    ) { _, method, _ ->
        when (method.name) {
            "getItem" -> Item(id = "t1", title = "A title", kind = "movie", durationMs = durationMs)
            "getProgress" -> ProgressResponse(positionSec = 0)
            "playInfo" -> PlayInfo(
                durationMs = durationMs,
                mode = servedMode,
                qualities = listOf(
                    QualityRung(name = "high", label = "High (1080p)", height = 1080),
                    QualityRung(name = "medium", label = "Medium (720p)", height = 720),
                    QualityRung(name = "low", label = "Low (480p)", height = 480),
                ),
                defaultQuality = "high",
            )
            "postTelemetry" -> Unit
            "hashCode" -> 0
            "toString" -> "api"
            else -> throw IllegalStateException("not answered: ${method.name}")
        }
    } as ChinoApi

    private fun player(mode: PlayMode = PlayMode.Title("t1")) = PlayerViewModel(
        api = api,
        streamTokens = tokens,
        settingsStore = SettingsStore(ctx),
        telemetry = Telemetry(ctx) { null },
        bugReporter = BugReporter(api, emptyMap(), FilePendingReportStore(ctx.cacheDir)),
        mode = mode,
        appScope = appScope,
        progressSaves = ProgressSaves(),
        streamHttpClient = OkHttpClient(),
        baseUrl = "http://127.0.0.1:9",
        playCaps = { PlayCaps(query = "", surround = false) },
        playsFor = { "viewer" },
        clock = { elapsed },
    )

    /** Runs the main thread until [done]: the view model's work comes back
     *  to it. */
    private fun waitFor(done: () -> Boolean) {
        val end = System.nanoTime() + 10_000_000_000
        while (!done()) {
            check(System.nanoTime() < end) { "not done in 10 s" }
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
    }

    private fun ready(vm: PlayerViewModel, after: PlayerUiState.Ready? = null): PlayerUiState.Ready {
        waitFor { (vm.state.value as? PlayerUiState.Ready)?.let { it !== after } == true || vm.state.value is PlayerUiState.Error }
        return vm.state.value as PlayerUiState.Ready
    }

    private val PlayerUiState.Ready.masterToken: String
        get() = masterUrl.substringAfter("stream=").substringBefore('&')

    @Test
    fun `a play does not start with a token that ends before the title does`() {
        // A token minted earlier, with an hour of its six left.
        assertEquals("token-1", tokens.valid())
        wall += 5L * 60 * 60 * 1000
        val first = ready(player())
        // The title runs two hours: the play is signed with a new token.
        assertEquals("token-2", first.masterToken)
        assertEquals("token-2", first.streamToken)
    }

    @Test
    fun `a play starts with the kept token where it outlasts the title`() {
        assertEquals("token-1", tokens.valid())
        wall += 60L * 60 * 1000
        assertEquals("token-1", ready(player()).masterToken)
        assertEquals(1, minted)
    }

    @Test
    fun `a 401 on the media signs a new token and rebuilds where the playhead stands, at its quality, with no notice`() {
        val vm = player()
        val first = ready(vm)
        assertEquals("token-1", first.masterToken)
        // The server refuses the token while its expiry still says it lives
        // (its signing key changed, the clock runs behind): it is not used again.
        val recovery = vm.recoverFromError(positionMs = 3_331_000, httpStatus = 401, playing = true)
        assertEquals(Recovery.SignAnew, recovery)
        val rebuilt = ready(vm, after = first)
        assertEquals("token-2", rebuilt.masterToken)
        assertEquals("token-2", rebuilt.streamToken)
        assertEquals(3_331, rebuilt.resumePositionSec)
        // On the fly, no rung down: the refused token says nothing of the quality.
        assertEquals("high", rebuilt.currentQuality)
        assertTrue(rebuilt.masterUrl.endsWith("&q=high"))
        assertNull(vm.qualityNotice.value)
        assertFalse(rebuilt.startPaused)
    }

    @Test
    fun `a 401 on a packaged title is never tried again in place with the refused token`() {
        servedMode = "packaged"
        val vm = player()
        val first = ready(vm)
        assertEquals(Recovery.SignAnew, vm.recoverFromError(positionMs = 600_000, httpStatus = 401, playing = true))
        val rebuilt = ready(vm, after = first)
        assertNotEquals(first.masterToken, rebuilt.masterToken)
        assertEquals(600, rebuilt.resumePositionSec)
    }

    @Test
    fun `a 401 on a token just signed anew stops with the sentence for a sign-in the server did not accept`() {
        val vm = player()
        val first = ready(vm)
        assertEquals(Recovery.SignAnew, vm.recoverFromError(positionMs = 60_000, httpStatus = 401, playing = true))
        ready(vm, after = first)
        elapsed += 30_000
        // The new token is refused as well: the play stops, as the player
        // screen ends it.
        assertEquals(Recovery.GiveUp, vm.recoverFromError(positionMs = 61_000, httpStatus = 401, playing = true))
        vm.reportPlaybackError(code = "ERROR_CODE_IO_BAD_HTTP_STATUS", message = "Response code: 401", httpStatus = 401)
        assertEquals(PlayerUiState.Error(StopCause.SignInRefused, details = "HTTP 401"), vm.state.value)
    }

    @Test
    fun `a 401 long after the last new token signs anew again`() {
        val vm = player()
        val first = ready(vm)
        assertEquals(Recovery.SignAnew, vm.recoverFromError(positionMs = 60_000, httpStatus = 401, playing = true))
        val second = ready(vm, after = first)
        elapsed += SIGN_ANEW_WINDOW_MS
        assertEquals(Recovery.SignAnew, vm.recoverFromError(positionMs = 70_000, httpStatus = 401, playing = true))
        assertEquals("token-3", ready(vm, after = second).masterToken)
    }

    @Test
    fun `a paused play that outlives its token goes on when the person presses play`() {
        val vm = player()
        val first = ready(vm)
        // Paused at 40 minutes for seven hours: the token ran out meanwhile.
        wall += 7L * 60 * 60 * 1000
        elapsed += 7L * 60 * 60 * 1000
        // Play is pressed; the next segment is refused.
        assertEquals(Recovery.SignAnew, vm.recoverFromError(positionMs = 2_400_000, httpStatus = 401, playing = true))
        val rebuilt = ready(vm, after = first)
        assertEquals("token-2", rebuilt.masterToken)
        assertEquals(2_400, rebuilt.resumePositionSec)
        assertFalse(rebuilt.startPaused)
    }

    @Test
    fun `a play refused while paused is rebuilt paused, where it stood`() {
        val vm = player()
        val first = ready(vm)
        assertEquals(Recovery.SignAnew, vm.recoverFromError(positionMs = 2_400_000, httpStatus = 401, playing = false))
        val rebuilt = ready(vm, after = first)
        assertEquals("token-2", rebuilt.masterToken)
        assertTrue(rebuilt.startPaused)
        assertEquals(2_400, rebuilt.resumePositionSec)
    }

    @Test
    fun `another failure on the fly still steps down a rung`() {
        val vm = player()
        ready(vm)
        assertEquals(Recovery.StepDown("medium"), vm.recoverFromError(positionMs = 60_000, httpStatus = 502, playing = true))
    }

    @Test
    fun `a paused play stays paused across a step down after an error`() {
        val vm = player()
        val first = ready(vm)
        assertEquals(Recovery.StepDown("medium"), vm.recoverFromError(positionMs = 60_000, httpStatus = 502, playing = false))
        assertTrue(ready(vm, after = first).startPaused)
    }

    @Test
    fun `a paused play stays paused across a packaged title's reload`() {
        servedMode = "packaged"
        val vm = player()
        val first = ready(vm)
        repeat(IN_PLACE_TRIES) { vm.recoverFromError(positionMs = 60_000, httpStatus = 502, playing = false) }
        assertTrue(vm.recoverFromError(positionMs = 60_000, httpStatus = 502, playing = false) is Recovery.Reload)
        assertTrue(ready(vm, after = first).startPaused)
    }

    @Test
    fun `a paused play stays paused across a step down after a stall`() {
        val vm = player()
        val first = ready(vm)
        val recovery = vm.recoverFromStall(positionMs = 60_000, loading = true, bufferedAheadMs = 0, playing = false)
        assertEquals(Recovery.StepDown("medium"), recovery)
        assertTrue(ready(vm, after = first).startPaused)
    }

    @Test
    fun `a play resumed late in the title keeps a token that outlasts what is left of it`() {
        // Kept token: one hour left. Resumed at 1 h 40 of 2 h: 20 minutes and
        // the half hour's margin to go.
        assertEquals("token-1", tokens.valid())
        wall += 5L * 60 * 60 * 1000
        assertEquals("token-1", ready(player(PlayMode.Title("t1", resumeSec = 6_000))).masterToken)
    }

    @Test
    fun `a play resumed late signs anew where the kept token would not cover the margin`() {
        // Kept token: 40 minutes left; 20 minutes to play and the half hour.
        assertEquals("token-1", tokens.valid())
        wall += (5L * 60 + 20) * 60 * 1000
        assertEquals("token-2", ready(player(PlayMode.Title("t1", resumeSec = 6_000))).masterToken)
    }

    @Test
    fun `a 401 rebuilds at the quality the viewer picked, not the server's default`() {
        val vm = player()
        val first = ready(vm)
        vm.switchQuality("medium", atSec = 0)
        val medium = ready(vm, after = first)
        assertEquals("medium", medium.currentQuality)
        assertEquals(Recovery.SignAnew, vm.recoverFromError(positionMs = 900_000, httpStatus = 401, playing = true))
        val rebuilt = ready(vm, after = medium)
        assertEquals("medium", rebuilt.currentQuality)
        assertTrue(rebuilt.masterUrl.endsWith("&q=medium"))
        assertEquals(900, rebuilt.resumePositionSec)
    }

    @Test
    fun `a token refused right after signing anew is forgotten as the play stops`() {
        val vm = player()
        val first = ready(vm)
        vm.recoverFromError(positionMs = 60_000, httpStatus = 401, playing = true)
        assertEquals("token-2", ready(vm, after = first).masterToken)
        assertEquals(Recovery.GiveUp, vm.recoverFromError(positionMs = 61_000, httpStatus = 401, playing = true))
        // The next play, or picture, asks for another.
        waitFor { tokens.valid() != "token-2" }
        assertEquals("token-3", tokens.valid())
    }

    @Test
    fun `a player error with a 401 as the screen hands it on signs anew, at the position, playing`() {
        val vm = player()
        val first = ready(vm)
        assertFalse(vm.onPlayerError(playerError(401), positionMs = 3_331_000, playWhenReady = true))
        val rebuilt = ready(vm, after = first)
        assertEquals("token-2", rebuilt.masterToken)
        assertEquals("high", rebuilt.currentQuality)
        assertEquals(3_331, rebuilt.resumePositionSec)
        assertFalse(rebuilt.startPaused)
    }

    @Test
    fun `a player error with a 401 while paused rebuilds the player paused`() {
        val vm = player()
        val first = ready(vm)
        vm.onPlayerError(playerError(401), positionMs = 2_400_000, playWhenReady = false)
        assertTrue(ready(vm, after = first).startPaused)
    }

    @Test
    fun `a second player error with a 401 right after signing anew ends on the sentence`() {
        val vm = player()
        val first = ready(vm)
        vm.onPlayerError(playerError(401), positionMs = 60_000, playWhenReady = true)
        ready(vm, after = first)
        elapsed += 30_000
        assertFalse(vm.onPlayerError(playerError(401), positionMs = 61_000, playWhenReady = true))
        assertEquals(PlayerUiState.Error(StopCause.SignInRefused, details = "HTTP 401"), vm.state.value)
    }

    @Test
    fun `a player error with a 502 on the fly still steps down`() {
        val vm = player()
        val first = ready(vm)
        assertFalse(vm.onPlayerError(playerError(502), positionMs = 60_000, playWhenReady = true))
        assertEquals("medium", ready(vm, after = first).currentQuality)
    }
}
