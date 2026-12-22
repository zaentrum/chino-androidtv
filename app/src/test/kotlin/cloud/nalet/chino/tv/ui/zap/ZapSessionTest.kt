package cloud.nalet.chino.tv.ui.zap

import android.os.Looper
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.test.core.app.ApplicationProvider
import cloud.nalet.chino.tv.data.auth.ActiveChoice
import cloud.nalet.chino.tv.data.auth.StreamTokenManager
import cloud.nalet.chino.tv.data.api.StreamTokenResponse
import cloud.nalet.chino.tv.data.model.Item
import cloud.nalet.chino.tv.data.model.ItemsPage
import cloud.nalet.chino.tv.data.play.SessionApi
import cloud.nalet.chino.tv.data.play.refusal
import cloud.nalet.chino.tv.data.telemetry.Telemetry
import cloud.nalet.chino.tv.ui.player.playerError
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.random.Random

/**
 * Issue 468 (zaentrum): one visit to Zap is one play session, of kind "zap" -
 * opened before a card is shown, naming the card up, ended as Zap is left.
 */
@RunWith(RobolectricTestRunner::class)
class ZapSessionTest {
    private val appScope = CoroutineScope(SupervisorJob())
    private val store = ViewModelStore()

    private val server = SessionApi { method, _ ->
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

    @After
    fun stop() {
        store.clear()
        appScope.cancel()
    }

    private fun until(what: String, done: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 10_000
        while (!done()) {
            shadowOf(Looper.getMainLooper()).idle()
            check(System.currentTimeMillis() < deadline) { "waited for $what" }
            Thread.sleep(5)
        }
    }

    private val sessions by lazy { server.sessions(appScope) }

    /** What would have happened by now has happened. */
    private fun settle() {
        repeat(20) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
    }

    private fun zap(): ZapViewModel = ViewModelProvider(
        store,
        viewModelFactory {
            initializer {
                ZapViewModel(
                    api = server.api,
                    streamTokens = StreamTokenManager({ ActiveChoice("viewer", 0) }) {
                        StreamTokenResponse(token = "account-token", expiresAt = Instant.now().plusSeconds(21_600).toString())
                    },
                    telemetry = Telemetry(ApplicationProvider.getApplicationContext()) { null },
                    baseUrl = "https://media.example.org/api",
                    random = Random(468),
                    sessions = sessions,
                )
            }
        },
    )[ZapViewModel::class.java]

    private fun ZapViewModel.card(): ZapUiState.Active {
        until("a card, not ${state.value}") { state.value is ZapUiState.Active }
        return state.value as ZapUiState.Active
    }

    private val SEGMENT = "https://media.example.org/api/v1/items/z0/play/seg_1.m4s?stream=account-token"

    @Test
    fun `a visit is one session, opened before its first card, which the card up is named to`() {
        val zap = zap()
        val first = zap.card()
        val body = server.opens.single()
        assertEquals("zap", body.kind)
        assertEquals(first.item.id, body.itemId)
        assertEquals(SEGMENT.replace("account-token", "pass-1"), zap.signed(SEGMENT))
        assertEquals(SEGMENT.replace("account-token", "pass-1"), zap.signedAhead(SEGMENT))

        zap.zapNext()
        zap.zapNext()
        zap.zapPrev()
        assertEquals("cards open none of their own", 1, server.opens.size)
    }

    @Test
    fun `leaving Zap ends the session, and it is taken again as a card plays`() {
        val zap = zap()
        zap.card()
        zap.onLeft()
        until("the end") { server.ends == listOf("s1") }
        assertNull("nothing is fetched ahead", zap.signedAhead(SEGMENT))
        // The player behind may still say it plays for a moment.
        zap.reportPlay(paused = false, positionSec = 3, height = 720)
        assertEquals(1, server.opens.size)

        zap.onShown()
        zap.reportPlay(paused = false, positionSec = 3, height = 720)
        until("a session again") { server.opens.size == 2 }
    }

    @Test
    fun `OK on a card ends Zap's session before the player is opened`() {
        val zap = zap()
        zap.card()
        zap.onExpand(3)
        until("the end") { server.ends == listOf("s1") }
        assertNull(zap.signedAhead(SEGMENT))
        // The card behind may still say it plays for a moment.
        zap.reportPlay(paused = false, positionSec = 4, height = 720)
        settle()
        assertEquals(1, server.opens.size)
    }

    @Test
    fun `back on a visit the app's own next opening closed, a new one is opened`() {
        val zap = zap()
        zap.card()
        // A title's player opens while Zap is still up, and takes its place.
        val player = sessions.play("z9", null) { null }
        until("the player's session") { server.opens.size == 2 }
        server.beatRefusals += refusal(410, """{"error":"session_ended","by":"self"}""")
        zap.onLinkRefused()
        until("Zap's beat") { server.beats.any { it.first == "s1" } }
        settle()
        player.close()

        zap.onLeft()
        zap.onShown()
        until("a new visit") { server.opens.size == 3 }
        assertEquals("zap", server.opens.last().kind)
        assertEquals(SEGMENT.replace("account-token", "pass-3"), zap.signed(SEGMENT))
        assertEquals("the card loads again", 1, zap.reloads.value)
    }

    @Test
    fun `Zap left while it loads opens nothing until it is shown again`() {
        val zap = zap()
        zap.onLeft()
        settle()
        assertEquals(0, server.opens.size)

        zap.onShown()
        zap.card()
        assertEquals(1, server.opens.size)
        assertEquals(SEGMENT.replace("account-token", "pass-1"), zap.signed(SEGMENT))
    }

    @Test
    fun `a refused pass is renewed once, then the card is dead`() {
        val zap = zap()
        zap.card()
        assertEquals(true, zap.refused(playerError(401)))
        until("the reload") { zap.reloads.value == 1 }
        assertEquals(2, server.opens.size)
        assertFalse(zap.refused(playerError(401)))
        settle()
        assertEquals(2, server.opens.size)
    }

    @Test
    fun `the session ends as Zap is closed`() {
        zap().card()
        store.clear()
        until("the end") { server.ends == listOf("s1") }
    }

    @Test
    fun `a server without the routes is zapped as before`() {
        server.everyOpen = { refusal(404, "404 page not found") }
        val zap = zap()
        zap.card()
        assertEquals(SEGMENT, zap.signed(SEGMENT))
        assertEquals(SEGMENT, zap.signedAhead(SEGMENT))
    }

    @Test
    fun `a card refused as the session's end is no dead card, and a stopped visit shows no other`() {
        val zap = zap()
        val first = zap.card()
        server.beatRefusals += refusal(410, """{"error":"session_ended","by":"self"}""")
        val ended = androidx.media3.exoplayer.ExoPlaybackException.createForSource(
            androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException(
                410, "gone", null, emptyMap(),
                androidx.media3.datasource.DataSpec(android.net.Uri.parse(SEGMENT)),
                """{"error":"session_ended","by":"self"}""".toByteArray(),
            ),
            androidx.media3.common.PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
        )
        assertEquals(true, zap.refused(ended))
        assertFalse(zap.refused(playerError(404)))
        until("stopped, not ${zap.state.value}") { zap.state.value == ZapUiState.Stopped("self", null) }
        zap.zapNext()
        zap.zapPrev()
        assertEquals(ZapUiState.Stopped("self", null), zap.state.value)
        assertEquals(1, server.opens.size)
        assertEquals("z", first.item.id.take(1))
    }

    /** A card is up, and the next one's play meets the limit: the dialog over
     *  it. */
    private fun atTheLimitOverACard(): ZapViewModel {
        val zap = zap()
        zap.card()
        zap.onLeft()
        until("the end") { server.ends == listOf("s1") }
        zap.onShown()
        server.openRefusals += refusal(
            409,
            """{"error":"too_many_streams","maxStreams":1,"sessions":[{"id":"other","device":{"name":"Phone"}}]}""",
        )
        zap.zapNext()
        zap.reportPlay(paused = false, positionSec = 0, height = null)
        until("the dialog") { zap.playingElsewhere.value != null }
        return zap
    }

    @Test
    fun `stop closes the dialog after Zap was hidden under it`() {
        val zap = atTheLimitOverACard()
        zap.onLeft()
        zap.onShown()
        settle()
        assertEquals("coming back alone opens nothing", 2, server.opens.size)

        zap.stopOther("other")
        until("no dialog") { zap.playingElsewhere.value == null }
        assertEquals(3, server.opens.size)
        assertEquals(SEGMENT.replace("account-token", "pass-2"), zap.signed(SEGMENT))
    }

    @Test
    fun `a stop answered while Zap is hidden opens as it is back`() {
        val zap = atTheLimitOverACard()
        val answer = CountDownLatch(1)
        server.onEnd = { if (it == "other") answer.await(10, TimeUnit.SECONDS) }
        zap.stopOther("other")
        until("the stop on its way") { "other" in server.ends }
        zap.onLeft()
        answer.countDown()
        until("the answer") { zap.playingElsewhere.value?.stopping == null }
        settle()
        assertEquals("hidden, it opens nothing", 2, server.opens.size)

        zap.onShown()
        until("no dialog") { zap.playingElsewhere.value == null }
        assertEquals(3, server.opens.size)
    }

    @Test
    fun `at the limit no card is shown until a stream in the way is stopped`() {
        server.openRefusals += refusal(
            409,
            """{"error":"too_many_streams","maxStreams":1,"sessions":[{"id":"o1","device":{"name":"Phone"}}]}""",
        )
        val zap = zap()
        until("the streams in the way") { zap.playingElsewhere.value != null }
        assertEquals(ZapUiState.Loading, zap.state.value)
        zap.stopOther("o1")
        zap.card()
        assertNull(zap.playingElsewhere.value)
    }
}
