package cloud.nalet.chino.tv.ui.player

import android.content.Context
import android.os.Looper
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.ViewModelStore
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.media3.exoplayer.mediacodec.MediaCodecDecoderException
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo
import androidx.test.core.app.ApplicationProvider
import cloud.nalet.chino.tv.data.PlayCaps
import cloud.nalet.chino.tv.data.ProgressSaves
import cloud.nalet.chino.tv.data.SettingsStore
import cloud.nalet.chino.tv.data.api.ChinoApi
import cloud.nalet.chino.tv.data.api.FeedbackReport
import cloud.nalet.chino.tv.data.api.FeedbackResponse
import cloud.nalet.chino.tv.data.api.PlayInfo
import cloud.nalet.chino.tv.data.api.ProgressResponse
import cloud.nalet.chino.tv.data.api.QualityRung
import cloud.nalet.chino.tv.data.api.StreamTokenResponse
import cloud.nalet.chino.tv.data.api.TelemetryBatch
import cloud.nalet.chino.tv.data.api.TelemetryEvent
import cloud.nalet.chino.tv.data.auth.ActiveChoice
import cloud.nalet.chino.tv.data.auth.StreamTokenManager
import cloud.nalet.chino.tv.data.model.Item
import cloud.nalet.chino.tv.data.telemetry.Telemetry
import cloud.nalet.chino.tv.feedback.BugReporter
import cloud.nalet.chino.tv.feedback.FilePendingReportStore
import java.util.concurrent.CountDownLatch
import kotlin.coroutines.Continuation
import kotlin.coroutines.intrinsics.startCoroutineUninterceptedOrReturn
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.RequestBody
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.time.Duration
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Issue 64: the automatic report of a player error says what the player did
 * about it and whether the film went on. The player's view model runs as the
 * player screen drives it, against a chino-api that answers in the test and
 * keeps the reports it is sent.
 */
@RunWith(RobolectricTestRunner::class)
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class PlayerErrorReportTest {
    @get:Rule val folder = TemporaryFolder()

    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val appScope = CoroutineScope(SupervisorJob())

    @After
    fun stop() = appScope.cancel()

    private var servedMode = "transcode"

    /** The server answers no request for a title. */
    @Volatile private var unanswered = false

    /** What a prepare waits for; null while it doesn't. */
    @Volatile private var preparation: CountDownLatch? = null

    private val reports = CopyOnWriteArrayList<FeedbackReport>()
    private val events = CopyOnWriteArrayList<TelemetryEvent>()

    private val api = java.lang.reflect.Proxy.newProxyInstance(
        ChinoApi::class.java.classLoader, arrayOf(ChinoApi::class.java),
    ) { _, method, args ->
        if (unanswered && method.name == "getItem") {
            val never: suspend () -> Any? = { awaitCancellation() }
            @Suppress("UNCHECKED_CAST")
            never.startCoroutineUninterceptedOrReturn(args.last() as Continuation<Any?>)
        } else when (method.name) {
            "getItem" -> Item(id = "t1", title = "A title", kind = "movie", durationMs = 7_200_000)
            "getProgress" -> ProgressResponse(positionSec = 0)
            "playInfo" -> PlayInfo(
                durationMs = 7_200_000,
                mode = servedMode,
                qualities = listOf(
                    QualityRung(name = "high", label = "High (1080p)", height = 1080),
                    QualityRung(name = "medium", label = "Medium (720p)", height = 720),
                    QualityRung(name = "low", label = "Low (480p)", height = 480),
                ),
                defaultQuality = "high",
            )
            "postTelemetry" -> {
                events += (args[0] as TelemetryBatch).events
                Unit
            }
            "submitFeedbackParts" -> {
                val body = Buffer().also { (args[0] as RequestBody).writeTo(it) }.readUtf8()
                reports += Json.decodeFromString(FeedbackReport.serializer(), body)
                FeedbackResponse(id = 1)
            }
            "hashCode" -> 0
            "toString" -> "api"
            else -> throw IllegalStateException("not answered: ${method.name}")
        }
    } as ChinoApi

    private val reporter by lazy { BugReporter(api, mapOf("client" to "test"), FilePendingReportStore(folder.root)) }

    private val store = ViewModelStore()

    private fun player(): PlayerViewModel {
        val vm = PlayerViewModel(
            api = api,
            streamTokens = StreamTokenManager(
                activeChoice = { ActiveChoice("viewer", 0) },
                mint = { StreamTokenResponse(token = "secret-token", expiresAt = Instant.now().plusSeconds(36_000).toString()) },
            ),
            settingsStore = SettingsStore(ctx),
            telemetry = Telemetry(ctx) { api },
            bugReporter = reporter,
            mode = PlayMode.Title("t1"),
            appScope = appScope,
            progressSaves = ProgressSaves(),
            streamHttpClient = OkHttpClient(),
            baseUrl = "http://127.0.0.1:9",
            playCaps = {
                preparation?.await()
                PlayCaps(query = "", surround = false)
            },
            playsFor = { "viewer" },
        )
        store.put("player", vm)
        ready(vm)
        return vm
    }

    private fun waitFor(done: () -> Boolean) {
        val end = System.nanoTime() + 10_000_000_000
        while (!done()) {
            check(System.nanoTime() < end) { "not done in 10 s" }
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
    }

    private fun ready(vm: PlayerViewModel) = waitFor { vm.state.value is PlayerUiState.Ready }

    /** What was sent, once [count] are; a moment for one too many to show. */
    private fun sent(count: Int): List<FeedbackReport> {
        waitFor { reports.size >= count && folder.root.list().orEmpty().isEmpty() }
        Thread.sleep(100)
        assertEquals(count, reports.size)
        return reports
    }

    /** Nothing goes out, also given the time a send takes. */
    private fun nothingSent() {
        Thread.sleep(300)
        assertTrue("sent before the outcome was known", reports.isEmpty())
    }

    /** The screen's looks at a player that plays, one a second. */
    private fun plays(vm: PlayerViewModel, fromMs: Long, seconds: Int) =
        (0..seconds).forEach { vm.lookAtPlayer(fromMs + it * 1_000L, ready = true, playWhenReady = true) }

    private fun PlayerViewModel.fails(error: PlaybackException, atMs: Long = 60_000, playing: Boolean = true) {
        onPlayerError(error, positionMs = atMs, playWhenReady = playing)
        ready(this)
    }

    @Test
    fun `an error the film plays on after is reported once, when it has`() {
        val vm = player()
        vm.fails(playerError(502))
        plays(vm, 60_000, seconds = 4)
        nothingSent()
        plays(vm, 64_000, seconds = 1)
        val report = sent(1).single()
        assertEquals("went_on", report.context["outcome"])
        assertEquals("step_down medium", report.context["recovery"])
        assertEquals("1", report.context["errors"])
        assertEquals("high", report.context["quality"])
        assertEquals("transcode", report.context["mode"])
        assertEquals("60", report.context["positionSec"])
        assertEquals("test", report.context["client"])
        assertEquals("ERROR_CODE_IO_BAD_HTTP_STATUS, went_on", report.title)
        assertFalse(report.context.values.any { "secret-token" in it || "127.0.0.1" in it })
        // Nothing more of it, whatever comes after.
        vm.reportPlaybackError(code = "ERROR_CODE_DECODING_FAILED", message = "later")
        store.clear()
        sent(1)
    }

    @Test
    fun `the tries at a spot and the stop are one report, gave up`() {
        servedMode = "packaged"
        val vm = player()
        repeat(IN_PLACE_TRIES + RELOADS_PER_SPOT) { vm.fails(playerError(502)) }
        vm.onPlayerError(playerError(502), positionMs = 60_000, playWhenReady = true)
        val report = sent(1).single()
        assertEquals("gave_up", report.context["outcome"])
        assertEquals("in_place 1, in_place 2, in_place 3, reload 1, give_up", report.context["recovery"])
        assertEquals("5", report.context["errors"])
        assertEquals("packaged", report.context["mode"])
    }

    @Test
    fun `the telemetry of a stop names the failed address without its token`() {
        val vm = player()
        val address = "https://media.example.org/api/v1/items/t1/play/master.m3u8"
        vm.reportPlaybackError(
            code = "ERROR_CODE_IO_BAD_HTTP_STATUS",
            message = "Response code: 502",
            httpStatus = 502,
            failedUrl = "$address?stream=secret-token&q=high",
        )
        waitFor { events.any { it.kind == "playback_error" } }
        val payload = events.single { it.kind == "playback_error" }.payload.orEmpty()
        assertEquals(address, payload["url"]?.substringBefore('?'))
        assertFalse(payload.values.any { "secret-token" in it })
    }

    @Test
    fun `an error that is played past and one the player gives up on are filed apart`() {
        servedMode = "packaged"
        val vm = player()
        vm.fails(playerError(502))
        plays(vm, 60_000, seconds = 5)
        sent(1)
        repeat(IN_PLACE_TRIES + RELOADS_PER_SPOT) { vm.fails(playerError(502), atMs = 600_000) }
        vm.onPlayerError(playerError(502), positionMs = 600_000, playWhenReady = true)
        val both = sent(2)
        assertNotEquals(both[0].fingerprint, both[1].fingerprint)
    }

    @Test
    fun `a viewer who leaves first ends the report`() {
        val vm = player()
        vm.fails(playerError(502))
        vm.lookAtPlayer(60_000, ready = false, playWhenReady = true)
        store.clear()
        val report = sent(1).single()
        assertEquals("left", report.context["outcome"])
        assertEquals("false", report.context["ready"])
    }

    @Test
    fun `a paused play is reported at the time limit, ready and paused`() {
        val vm = player()
        vm.fails(playerError(502), playing = false)
        vm.lookAtPlayer(60_000, ready = true, playWhenReady = false)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(REPORT_LIMIT_MS - 1_000))
        nothingSent()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
        val report = sent(1).single()
        assertEquals("not_yet", report.context["outcome"])
        assertEquals("true", report.context["ready"])
        assertEquals("true", report.context["paused"])
    }

    @Test
    fun `a seek, a wait and the play before another error are not the film going on`() {
        servedMode = "packaged"
        val vm = player()
        vm.fails(playerError(502))
        // Seeks, and buffering.
        vm.lookAtPlayer(60_000, ready = true, playWhenReady = true)
        vm.lookAtPlayer(90_000, ready = true, playWhenReady = true)
        vm.lookAtPlayer(91_000, ready = false, playWhenReady = true)
        plays(vm, 91_000, seconds = 3)
        vm.fails(playerError(502), atMs = 94_000)
        plays(vm, 94_000, seconds = 4)
        // Still open: both errors are in the one report the leaving ends.
        store.clear()
        val report = sent(1).single()
        assertEquals("left", report.context["outcome"])
        assertEquals("2", report.context["errors"])
    }

    @Test
    fun `a report is on disk until it is sent, for a process that dies first`() = runBlocking {
        val vm = player()
        vm.fails(playerError(502))
        // This process sends its own.
        reporter.flushPending()
        assertTrue(reports.isEmpty())
        // The next one, after this one died.
        BugReporter(api, emptyMap(), FilePendingReportStore(folder.root)).flushPending()
        val report = reports.single()
        assertEquals("unknown", report.context["outcome"])
        assertEquals("step_down medium", report.context["recovery"])
        assertEquals("test", report.context["client"])
    }

    private fun decoderFailure(decoder: String, position: String) = ExoPlaybackException.createForRenderer(
        MediaCodecDecoderException(
            IllegalStateException(position),
            MediaCodecInfo.newInstance(decoder, MimeTypes.VIDEO_H265, MimeTypes.VIDEO_H265, null, false, false, false, false, false),
        ),
        "video",
        0,
        Format.Builder().setSampleMimeType(MimeTypes.VIDEO_H265).setCodecs("hvc1.2.4.L150")
            .setWidth(2560).setHeight(1066).setFrameRate(25f).build(),
        androidx.media3.common.C.FORMAT_HANDLED,
        false,
        PlaybackException.ERROR_CODE_DECODING_FAILED,
    )

    @Test
    fun `a decoder failure names its decoder and the format it was fed`() {
        val vm = player()
        vm.fails(decoderFailure("OMX.test.HEVC", "one"))
        store.clear()
        val report = sent(1).single()
        assertEquals("OMX.test.HEVC", report.context["decoder"])
        assertEquals("video/hevc", report.context["format_mime"])
        assertEquals("hvc1.2.4.L150", report.context["format_codecs"])
        assertEquals("2560x1066", report.context["format_size"])
        assertEquals("25.0", report.context["format_frame_rate"])
        assertEquals("ERROR_CODE_DECODING_FAILED, unsettled, OMX.test.HEVC", report.title)
    }

    @Test
    fun `a later error's decoder and code are in the report, its title and its fingerprint`() {
        val vm = player()
        vm.fails(playerError(502))
        vm.fails(decoderFailure("OMX.test.HEVC", "one"), atMs = 61_000)
        store.clear()
        val report = sent(1).single()
        assertEquals("OMX.test.HEVC", report.context["decoder"])
        assertEquals("2560x1066", report.context["format_size"])
        assertEquals("ERROR_CODE_DECODING_FAILED", report.context["last_code"])
        assertEquals(
            "ERROR_CODE_IO_BAD_HTTP_STATUS, unsettled, ERROR_CODE_DECODING_FAILED, OMX.test.HEVC",
            report.title,
        )
    }

    @Test
    fun `one ticket for all the ways a fault stays unsettled, whatever was tried`() {
        fun one(end: (PlayerErrorReports) -> Unit): Pair<String, String> {
            val reports = PlayerErrorReports(
                BugReporter(api, emptyMap(), FilePendingReportStore(folder.root)),
                CoroutineScope(SupervisorJob() + Dispatchers.Main),
            )
            val before = this.reports.size
            reports.error("ERROR_CODE_IO_BAD_HTTP_STATUS", "stack", emptyMap(), emptyMap(), "in_place 1", true)
            end(reports)
            waitFor { this.reports.size > before }
            return this.reports.last().let { it.title!! to it.fingerprint!! }
        }
        val unsettled = listOf(
            one { it.left() },
            one {
                it.look(1_000, ready = true, playWhenReady = true)
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(REPORT_LIMIT_MS))
            },
            one { it.step("stall_in_place 2", true); it.left() },
            one { it.step("sign_anew", true); it.left() },
        )
        assertEquals(1, unsettled.distinct().size)
        assertEquals("ERROR_CODE_IO_BAD_HTTP_STATUS, unsettled", unsettled.first().first)
        assertNotEquals(unsettled.first().second, one { it.gaveUp() }.second)
    }

    @Test
    fun `a play paused as it failed and left at once says paused`() {
        val vm = player()
        vm.fails(playerError(502), playing = false)
        store.clear()
        assertEquals("true", sent(1).single().context["paused"])
    }

    @Test
    fun `the time limit does not run while the title is prepared`() {
        val vm = player()
        val held = CountDownLatch(1)
        preparation = held
        vm.onPlayerError(playerError(502), positionMs = 60_000, playWhenReady = true)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(REPORT_LIMIT_MS * 2))
        nothingSent()
        held.countDown()
        ready(vm)
        vm.lookAtPlayer(60_000, ready = true, playWhenReady = true)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(REPORT_LIMIT_MS))
        assertEquals("not_yet", sent(1).single().context["outcome"])
    }

    @Test
    fun `a player still on its way at the limit is waited for, one trouble one report`() {
        servedMode = "packaged"
        val vm = player()
        // Tried in place, and neither ready nor paused since.
        vm.fails(playerError(502))
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(REPORT_LIMIT_MS * 3))
        nothingSent()
        vm.fails(playerError(502))
        vm.lookAtPlayer(60_000, ready = true, playWhenReady = true)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(REPORT_LIMIT_MS))
        val report = sent(1).single()
        assertEquals("not_yet", report.context["outcome"])
        assertEquals("2", report.context["errors"])
    }

    @Test
    fun `a viewer who leaves while the title is prepared anew did not see it give up`() {
        val vm = player()
        // The request is under way, and ends with the player that asked.
        unanswered = true
        vm.onPlayerError(playerError(502), positionMs = 60_000, playWhenReady = true)
        shadowOf(Looper.getMainLooper()).idle()
        store.clear()
        assertEquals("left", sent(1).single().context["outcome"])
    }

    @Test
    fun `play in pieces between waits is not the film going on`() {
        val vm = player()
        vm.fails(playerError(502))
        repeat(5) { piece ->
            val at = 60_000L + piece * 1_000
            vm.lookAtPlayer(at, ready = true, playWhenReady = true)
            vm.lookAtPlayer(at + 1_000, ready = true, playWhenReady = true)
            vm.lookAtPlayer(at + 1_000, ready = false, playWhenReady = true)
        }
        nothingSent()
    }

    @Test
    fun `the end of the title says it went on`() {
        val vm = player()
        vm.fails(playerError(502))
        vm.playedToEnd()
        assertEquals("went_on", sent(1).single().context["outcome"])
    }

    @Test
    fun `failures of one decoder share a ticket, another decoder's do not`() {
        fun fingerprintOf(decoder: String): String {
            val vm = PlayerErrorReports(BugReporter(api, emptyMap(), FilePendingReportStore(folder.root)), appScope)
            val error = decoderFailure(decoder, "x")
            val before = reports.size
            vm.error("ERROR_CODE_DECODING_FAILED", "stack", emptyMap(), decoderFacts(error), "reload 1", true)
            vm.gaveUp()
            waitFor { reports.size > before }
            return reports.last().fingerprint!!
        }
        val first = fingerprintOf("OMX.test.HEVC")
        assertEquals(first, fingerprintOf("OMX.test.HEVC"))
        assertNotEquals(first, fingerprintOf("OMX.test.AVC"))
    }
}

/** The screen's watch: it looks at the player once a second. */
@RunWith(RobolectricTestRunner::class)
class WatchErrorOutcomeTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun `looks at the player once a second`() {
        var position = 0L
        val player = java.lang.reflect.Proxy.newProxyInstance(
            Player::class.java.classLoader, arrayOf(Player::class.java),
        ) { _, method, _ ->
            when (method.name) {
                "getCurrentPosition" -> position.also { position += 1_000 }
                "getPlaybackState" -> Player.STATE_READY
                "getPlayWhenReady" -> true
                "hashCode" -> 0
                "equals" -> false
                else -> null
            }
        } as Player
        val looks = mutableListOf<Triple<Long, Boolean, Boolean>>()
        compose.mainClock.autoAdvance = false
        compose.setContent {
            WatchErrorOutcome(player) { at, ready, playing -> looks += Triple(at, ready, playing) }
        }
        compose.mainClock.advanceTimeBy(3_100)
        assertEquals(listOf(0L, 1_000L, 2_000L), looks.map { it.first })
        assertTrue(looks.all { it.second && it.third })
    }
}
