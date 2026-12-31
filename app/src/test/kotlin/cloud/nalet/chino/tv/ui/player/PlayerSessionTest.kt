package cloud.nalet.chino.tv.ui.player

import android.content.Context
import android.net.Uri
import android.os.Looper
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.media3.common.PlaybackException
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.test.core.app.ApplicationProvider
import cloud.nalet.chino.tv.data.PlayCaps
import cloud.nalet.chino.tv.data.ProgressSaves
import cloud.nalet.chino.tv.data.SettingsStore
import cloud.nalet.chino.tv.data.api.PlayInfo
import cloud.nalet.chino.tv.data.api.ProgressResponse
import cloud.nalet.chino.tv.data.api.QualityRung
import cloud.nalet.chino.tv.data.api.StreamTokenResponse
import cloud.nalet.chino.tv.data.auth.ActiveChoice
import cloud.nalet.chino.tv.data.auth.StreamTokenManager
import cloud.nalet.chino.tv.data.model.Item
import cloud.nalet.chino.tv.data.play.PlayReport
import cloud.nalet.chino.tv.data.play.PlaySessions
import cloud.nalet.chino.tv.data.play.SessionApi
import cloud.nalet.chino.tv.data.play.refusal
import cloud.nalet.chino.tv.data.telemetry.Telemetry
import cloud.nalet.chino.tv.feedback.BugReporter
import cloud.nalet.chino.tv.feedback.FilePendingReportStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.io.File
import java.io.IOException
import java.time.Duration
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Issue 468 (zaentrum): a player opens a play session before it asks for a
 * stream, plays with its pass, and ends it on every way out. The player's view
 * model runs as the player screen drives it, against a chino-api that answers
 * in the test.
 */
@RunWith(RobolectricTestRunner::class)
class PlayerSessionTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val appScope = CoroutineScope(SupervisorJob())
    private var elapsed = 1_000_000L

    /** What was asked of the server but its session routes, in order, the
     *  session openings with them. */
    private val asked = CopyOnWriteArrayList<String>()

    private val server = SessionApi { method, args ->
        asked += method
        when (method) {
            "getItem" -> Item(id = args[0] as String, title = "A title", kind = "movie", durationMs = 7_200_000)
            "getProgress" -> ProgressResponse(positionSec = 0)
            "playInfo" -> {
                playInfoPass = args.getOrNull(3) as? String
                PlayInfo(
                    durationMs = 7_200_000,
                    mode = "transcode",
                    qualities = listOf(
                        QualityRung(name = "high", label = "High (1080p)", height = 1080),
                        QualityRung(name = "medium", label = "Medium (720p)", height = 720),
                    ),
                    defaultQuality = "high",
                )
            }
            "postTelemetry" -> sent.add(args[0].toString()).let { }
            "postProgress" -> {
                savedPlaces += args[1] as cloud.nalet.chino.tv.data.api.ProgressBody
                saveFails?.let { throw it }
                Unit
            }
            else -> throw IllegalStateException("not answered: $method")
        }
    }

    /** The places saved, and what a save is refused with. */
    private val savedPlaces = CopyOnWriteArrayList<cloud.nalet.chino.tv.data.api.ProgressBody>()

    @Volatile private var saveFails: Exception? = null

    /** The telemetry sent, where a player has somewhere to send it. */
    private val sent = CopyOnWriteArrayList<String>()

    private var playInfoPass: String? = null
    private val sessions = server.sessions(appScope)
    private val store = ViewModelStore()

    @After
    fun stop() {
        store.clear()
        appScope.cancel()
    }

    private val tokens = StreamTokenManager(
        activeChoice = { ActiveChoice("viewer", 0) },
        mint = { StreamTokenResponse(token = "account-token", expiresAt = Instant.now().plusSeconds(21_600).toString()) },
    )

    private fun player(
        itemId: String = "t1",
        mode: PlayMode = PlayMode.Title(itemId),
        key: String = "one",
        sessions: PlaySessions = this.sessions,
        telemetry: Telemetry = Telemetry(ctx) { null },
    ): PlayerViewModel = ViewModelProvider(
        store,
        viewModelFactory {
            initializer {
                PlayerViewModel(
                    api = server.api,
                    streamTokens = tokens,
                    settingsStore = SettingsStore(ctx),
                    telemetry = telemetry,
                    bugReporter = BugReporter(server.api, emptyMap(), reports),
                    mode = mode,
                    appScope = appScope,
                    progressSaves = ProgressSaves(),
                    streamHttpClient = OkHttpClient(),
                    baseUrl = "http://127.0.0.1:9",
                    playCaps = { PlayCaps(query = "", surround = false) },
                    playsFor = { "viewer" },
                    clock = { elapsed },
                    sessions = sessions,
                )
            }
        },
    )[key, PlayerViewModel::class.java]

    private fun waitFor(what: String, done: () -> Boolean) {
        val end = System.nanoTime() + 10_000_000_000
        while (!done()) {
            check(System.nanoTime() < end) { "not in 10 s: $what" }
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
    }

    /** What would have happened by now has happened. */
    private fun settle() {
        repeat(20) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
    }

    private fun ready(vm: PlayerViewModel): PlayerUiState.Ready {
        waitFor("a player that is ready, not ${vm.state.value}") { vm.state.value is PlayerUiState.Ready }
        return vm.state.value as PlayerUiState.Ready
    }

    private val PlayerUiState.Ready.masterPass: String
        get() = masterUrl.substringAfter("stream=").substringBefore('&')

    @Test
    fun `a title is played in a session opened before anything is asked of its stream`() {
        val play = ready(player())
        val body = server.opens.single()
        assertEquals("play", body.kind)
        assertEquals("t1", body.itemId)
        assertEquals("tv", body.device.kind)
        assertEquals("pass-1", play.masterPass)
        assertEquals("pass-1", play.streamToken)
        assertEquals("pass-1", playInfoPass)
    }

    @Test
    fun `a saved place names its session, and one refused as moved ends the player without a word`() {
        val vm = player()
        ready(vm)
        vm.reportProgress(100, 7_200)
        waitFor("the save") { savedPlaces.size == 1 }
        assertEquals("s1", savedPlaces.single().session)
        assertFalse(vm.moved.value)

        saveFails = cloud.nalet.chino.tv.data.play.refusal(410, """{"error":"session_ended","by":"self","moved":true}""")
        vm.reportProgress(110, 7_200)
        waitFor("moved") { vm.moved.value }
        settle()
        // Nothing of the title after that.
        assertNull(vm.reportProgress(120, 7_200))
        store.clear()
        settle()
        assertEquals("the server ends it, not this TV", emptyList<String>(), server.ends.toList())
    }

    @Test
    fun `the session ends as the player is closed`() {
        ready(player())
        store.clear()
        waitFor("the end") { server.ends == listOf("s1") }
    }

    @Test
    fun `the session ends as the screen is left, the remote's Home too, and nothing takes it back meanwhile`() {
        val vm = player()
        ready(vm)
        vm.onLeft()
        waitFor("the end") { server.ends == listOf("s1") }
        // The player behind may still say it plays for a moment.
        vm.reportPlay(PlayReport(paused = false, positionSec = 10, height = 1080))
        settle()
        assertEquals(1, server.opens.size)

        // Back, paused: its picture stays, and nothing is taken until play.
        vm.onShown()
        vm.reportPlay(PlayReport(paused = true, positionSec = 10, height = 1080))
        settle()
        assertEquals(1, server.opens.size)
        vm.reportPlay(PlayReport(paused = false, positionSec = 10, height = 1080))
        waitFor("a session again") { server.opens.size == 2 }
        waitFor("its pass") { vm.signed("http://s/x?stream=pass-1") == "http://s/x?stream=pass-2" }
    }

    @Test
    fun `the session ends as the person cancels`() {
        val vm = player()
        ready(vm)
        vm.leaveSession()
        waitFor("the end") { server.ends == listOf("s1") }
    }

    @Test
    fun `an extra that isn't there holds no stream`() {
        val vm = player(mode = PlayMode.Extra("t1", "x1"))
        waitFor("not available, not ${vm.state.value}") { vm.state.value is PlayerUiState.NotAvailable }
        assertEquals("x1", server.opens.single().extraId)
        waitFor("the end") { server.ends == listOf("s1") }
    }

    @Test
    fun `a server without the routes plays as before, with the account's token`() {
        server.everyOpen = { refusal(404, "404 page not found") }
        val vm = player()
        val play = ready(vm)
        assertEquals("account-token", play.masterPass)
        assertNull(playInfoPass)
        assertEquals(play.masterUrl, vm.signed(play.masterUrl))
        store.clear()
        settle()
        assertEquals(emptyList<Any>(), server.beats + server.ends)
    }

    @Test
    fun `an opening that fails plays as before`() {
        server.everyOpen = { IOException("unreachable") }
        assertEquals("account-token", ready(player()).masterPass)
    }

    @Test
    fun `a 401 on the pass opens another session and keeps the player`() {
        val vm = player()
        val play = ready(vm)
        assertEquals(Recovery.SignAnew, vm.recoverFromError(positionMs = 600_000, httpStatus = 401, playing = true))
        waitFor("the reload") { vm.reloads.value == 1 }
        assertSame("the same player, not one built anew", play, vm.state.value)
        assertEquals(2, server.opens.size)
        // What it asks from here is asked with the new session's pass.
        assertEquals("http://s/seg.m4s?stream=pass-2&q=high", vm.signed("http://s/seg.m4s?stream=pass-1&q=high"))
    }

    private val reports by lazy { FilePendingReportStore(File(ctx.cacheDir, "session-reports")) }

    /** The error reports opened: one is kept on disk from its first error. */
    private fun openReports() = runBlocking { reports.list() }

    private fun sessionEnded() = ExoPlaybackException.createForSource(
        HttpDataSource.InvalidResponseCodeException(
            410, "gone", null, emptyMap(), DataSpec(Uri.parse("http://s/seg.m4s")),
            """{"error":"session_ended","by":"admin","name":"Ada"}""".toByteArray(),
        ),
        PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
    )

    @Test
    fun `a stream stopped by an admin opens no error report`() {
        val vm = player()
        ready(vm)
        server.beatRefusals += refusal(410, """{"error":"session_ended","by":"admin","name":"Ada"}""")
        vm.onPlayerError(sessionEnded(), positionMs = 600_000, playWhenReady = true)
        waitFor("stopped, not ${vm.state.value}") { vm.state.value is PlayerUiState.StreamStopped }
        store.clear()
        settle()
        assertEquals(emptyList<Any>(), openReports())
    }

    @Test
    fun `the limit and a wait for a new session open no error report`() {
        server.openRefusals += refusal(
            409,
            """{"error":"too_many_streams","maxStreams":1,"sessions":[{"id":"o1","device":{"name":"Phone"}}]}""",
        )
        val vm = player()
        waitFor("the streams in the way") { vm.playingElsewhere.value != null }
        assertEquals(Recovery.Wait, vm.recoverFromStall(positionMs = 0, loading = true, bufferedAheadMs = 0))
        vm.stopOther("o1")
        ready(vm)

        // The pass is refused: another session is opened, and the player waits
        // for it - at the limit too, while the title plays.
        server.openRefusals += refusal(409, """{"error":"too_many_streams","maxStreams":1,"sessions":[]}""")
        vm.onPlayerError(playerError(401), positionMs = 600_000, playWhenReady = true)
        waitFor("the reload") { vm.reloads.value == 1 }
        // A request held while the server cannot check the session.
        vm.onLinkHeld(true)
        assertEquals(Recovery.Wait, vm.recoverFromStall(positionMs = 600_000, loading = true, bufferedAheadMs = 0))
        vm.onLinkHeld(false)
        settle()
        assertEquals(emptyList<Any>(), openReports())

        // What is an error of the stream's own still opens one.
        vm.onPlayerError(playerError(500), positionMs = 600_000, playWhenReady = true)
        assertEquals(1, openReports().size)
    }

    @Test
    fun `what telemetry says of a failed play carries no pass and no session id`() {
        val vm = player(telemetry = Telemetry(ctx) { server.api })
        ready(vm)
        vm.reportPlaybackError(
            code = "ERROR_CODE_IO_BAD_HTTP_STATUS",
            message = "asked /api/v1/play/sessions/5e55/beat and /seg.m4s?stream=the-pass",
            failedUrl = "http://media.example.org/api/v1/items/t1/play/seg.m4s?stream=the-pass",
        )
        waitFor("the event") { sent.any { "playback_error" in it } }
        val event = sent.single { "playback_error" in it }
        assertTrue(event, "stream=…" in event && "sessions/…/beat" in event)
        assertFalse(event, "the-pass" in event || "5e55" in event)
    }

    @Test
    fun `a title loaded anew while the app is hidden opens nothing until it is back`() {
        val vm = player()
        ready(vm)
        vm.onLeft()
        waitFor("the end") { server.ends == listOf("s1") }
        // A reload the hidden player asks for.
        vm.prepare(quality = null)
        settle()
        assertEquals(1, server.opens.size)

        vm.onShown()
        assertEquals("pass-2", ready(vm).masterPass)
    }

    @Test
    fun `while the session is lost, what the screen builds itself carries the account's token`() {
        val vm = player()
        ready(vm)
        assertEquals("pass-1", vm.passNow("pass-1"))
        server.everyOpen = { IOException("unreachable") }
        vm.recoverFromError(positionMs = 600_000, httpStatus = 401, playing = true)
        waitFor("the account's token") { vm.passNow("pass-1") == "account-token" }
    }

    @Test
    fun `beats that get no answer never stop the title`() {
        server.everyBeat = { IOException("no route") }
        val vm = player()
        val play = ready(vm)
        vm.onLinkRefused()
        waitFor("a beat") { server.beats.size == 1 }
        waitFor("the reload") { vm.reloads.value == 1 }
        assertSame(play, vm.state.value)
        assertEquals("pass-1", vm.passNow(""))
        assertNull(vm.playingElsewhere.value)
    }

    @Test
    fun `a link refused while the session lives loads the player again, and then 5 seconds apart`() {
        val vm = player()
        ready(vm)
        vm.onLinkRefused()
        vm.onLinkRefused()
        waitFor("the first reload") { vm.reloads.value == 1 }
        settle()
        assertEquals("links refused together load it once", 1, vm.reloads.value)

        elapsed += 1_000
        vm.onLinkRefused()
        settle()
        assertEquals(1, vm.reloads.value)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(3_900))
        assertEquals(1, vm.reloads.value)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
        waitFor("the second reload") { vm.reloads.value == 2 }
    }

    @Test
    fun `a stream an admin stopped is not played again`() {
        val vm = player()
        ready(vm)
        server.beatRefusals += refusal(410, """{"error":"session_ended","by":"admin","name":"Ada"}""")
        vm.onLinkRefused()
        val stopped = PlayerUiState.StreamStopped("admin", "Ada")
        waitFor("stopped, not ${vm.state.value}") { vm.state.value == stopped }

        vm.onLeft()
        vm.onShown()
        vm.reportPlay(PlayReport(paused = false, positionSec = 1, height = null))
        assertEquals(Recovery.GiveUp, vm.recoverFromError(positionMs = 1_000, httpStatus = 401))
        vm.prepare(quality = null)
        settle()
        assertEquals(stopped, vm.state.value)
        assertEquals(1, server.opens.size)
        assertEquals(0, vm.reloads.value)
    }

    @Test
    fun `while a request waits for the server to check the session, no quality is given up`() {
        val vm = player()
        ready(vm)
        vm.onLinkHeld(true)
        assertEquals(Recovery.Wait, vm.recoverFromStall(positionMs = 1_000, loading = true, bufferedAheadMs = 0))
        vm.onLinkHeld(false)
        assertEquals(Recovery.StepDown("medium"), vm.recoverFromStall(positionMs = 1_000, loading = true, bufferedAheadMs = 0))
    }

    @Test
    fun `at the limit nothing is prepared until a stream in the way is stopped`() {
        server.openRefusals += refusal(
            409,
            """{"error":"too_many_streams","maxStreams":1,"sessions":[{"id":"o1","device":{"name":"Phone"}}]}""",
        )
        val vm = player()
        waitFor("the streams in the way") { vm.playingElsewhere.value != null }
        assertEquals(PlayerUiState.Preparing, vm.state.value)
        assertTrue("nothing is asked of the stream", "playInfo" !in asked)

        vm.stopOther("o1")
        ready(vm)
        assertNull(vm.playingElsewhere.value)
        assertEquals(listOf("o1"), server.ends.toList())
    }

    @Test
    fun `a next title opened while the session is lost plays, and its opening is tried again`() {
        server.openRefusals += IOException("unreachable")
        server.openRefusals += IOException("unreachable")
        val first = player("t1", key = "first")
        ready(first)
        first.handOn()
        val second = player("t2", key = "second")
        assertEquals("account-token", ready(second).masterPass)
        first.onLeft()
        first.leaveSession()

        waitFor("another try") { server.opens.size == 3 }
        assertEquals("t2", server.opens.last().itemId)
        waitFor("its pass") { second.passNow("") == "pass-1" }
        assertNull(second.playingElsewhere.value)
    }

    @Test
    fun `the next title plays on in the session, and is named at once`() {
        val first = player("t1", key = "first")
        ready(first)
        first.handOn()
        val second = player("t2", key = "second")
        ready(second)
        // The one before goes: it ends nothing.
        first.onLeft()
        first.leaveSession()
        settle()
        assertEquals("one session", 1, server.opens.size)
        waitFor("the beat that names it") { server.beats.any { it.second.itemId == "t2" } }
        assertEquals(emptyList<String>(), server.ends.toList())
        assertEquals("pass-1", ready(second).masterPass)
    }
}
