package cloud.nalet.chino.tv.ui.player

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import cloud.nalet.chino.tv.data.play.Answer
import cloud.nalet.chino.tv.data.play.ENDED_BY_TIME
import cloud.nalet.chino.tv.data.play.FakeSessionServer
import cloud.nalet.chino.tv.data.play.playSession
import cloud.nalet.chino.tv.data.play.refusal
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.IOException
import java.io.InterruptedIOException

private const val SEGMENT = "http://media/v1/items/t1/play/seg_1.m4s?stream=written&q=high"

/** The refusal [status] with [body], as Media3's HTTP data source throws it. */
private fun answered(status: Int, body: String, retryAfter: Int? = null) = HttpDataSource.InvalidResponseCodeException(
    status,
    "refused",
    null,
    retryAfter?.let { mapOf("Retry-After" to listOf(it.toString())) } ?: emptyMap(),
    DataSpec(Uri.parse(SEGMENT)),
    body.toByteArray(),
)

private fun ended() = answered(410, """{"error":"session_ended","by":"timeout"}""")

private fun unchecked(retryAfter: Int? = null) = answered(503, """{"error":"session_unchecked"}""", retryAfter)

/**
 * A player's requests in a play session: each signed as it is asked, one the
 * server could not check asked again without the player hearing of it, one
 * refused as the session's end handed to whoever asks the session; and neither
 * puts another quality in the player's place.
 */
@RunWith(RobolectricTestRunner::class)
@OptIn(ExperimentalCoroutinesApi::class)
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class SessionDataSourceTest {
    /** The addresses asked. */
    private val asked = mutableListOf<String>()

    /** What the next requests fail with; answered where empty. */
    private val failures = ArrayDeque<IOException>()

    private val upstream = object : DataSource {
        private var open: Uri? = null

        override fun addTransferListener(transferListener: TransferListener) = Unit

        override fun open(dataSpec: DataSpec): Long {
            asked += dataSpec.uri.toString()
            failures.removeFirstOrNull()?.let { throw it }
            open = dataSpec.uri
            return 0
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int) = C.RESULT_END_OF_INPUT

        override fun getUri(): Uri? = open

        override fun close() {
            open = null
        }
    }

    private var pass = "pass-1"
    private var ends = 0
    private val held = mutableListOf<Boolean>()
    private val waited = mutableListOf<Long>()

    private fun source(waits: Boolean = true, pause: (Long) -> Unit = { waited += it }) = SessionDataSource.Factory(
        upstream = { upstream },
        sign = { withPass(it, pass) },
        ended = { ends++ },
        held = { held += it },
        waits = waits,
        pause = pause,
    ).createDataSource()

    private fun spec() = DataSpec(Uri.parse(SEGMENT))

    @Test
    fun `each request is asked with the pass of then, and read under the address as it was written`() {
        val source = source()
        source.open(spec())
        assertEquals("http://media/v1/items/t1/play/seg_1.m4s?stream=pass-1&q=high", asked.single())
        // No pass is kept with what is cached or reported of it.
        assertEquals(SEGMENT, source.uri.toString())
        source.close()
        pass = "pass-2"
        source.open(spec())
        assertEquals("http://media/v1/items/t1/play/seg_1.m4s?stream=pass-2&q=high", asked.last())
    }

    @Test
    fun `a request the server could not check waits as it says, and is asked again without an error`() {
        failures += unchecked(retryAfter = 3)
        failures += unchecked()
        source().open(spec())
        assertEquals(3, asked.size)
        assertEquals(listOf(3_000L, 1_000L), waited)
        assertEquals(listOf(true, false), held)
        assertEquals(0, ends)
    }

    @Test
    fun `a player released while such a request waits lets it go`() {
        failures += unchecked()
        val source = source(pause = { throw InterruptedException() })
        assertTrue(runCatching { source.open(spec()) }.exceptionOrNull() is InterruptedIOException)
        assertEquals(listOf(true, false), held)
    }

    @Test
    fun `fetching ahead does not wait for such a request`() {
        failures += unchecked()
        assertTrue(runCatching { source(waits = false).open(spec()) }.isFailure)
        assertEquals(1, asked.size)
    }

    @Test
    fun `a request refused as the session's end is told, and fails`() {
        failures += ended()
        assertTrue(runCatching { source().open(spec()) }.isFailure)
        assertEquals(1, ends)
        assertEquals(1, asked.size)
    }

    @Test
    fun `any other refusal is the player's own`() {
        failures += answered(410, """{"error":"cast_pass_expired"}""")
        failures += answered(503, "busy")
        repeat(2) { assertTrue(runCatching { source().open(spec()) }.isFailure) }
        assertEquals(0, ends)
        assertEquals(emptyList<Boolean>(), held)
        assertNull(sessionRefusal(answered(503, """{"error":"session_ended"}""")))
    }

    private fun info(error: IOException) = LoadErrorHandlingPolicy.LoadErrorInfo(
        LoadEventInfo(1L, spec(), 0L), MediaLoadData(C.DATA_TYPE_MEDIA), error, 1,
    )

    /** Two qualities, neither left out: the library would leave one out for a
     *  410 and a 503. */
    private val qualities = LoadErrorHandlingPolicy.FallbackOptions(1, 0, 3, 0)

    @Test
    fun `no refusal for a session puts another quality in a player's place`() {
        for (policy in listOf(StreamLoadErrorPolicy(), SessionLoadErrorPolicy())) {
            assertNull(policy.getFallbackSelectionFor(qualities, info(ended())))
            assertNull(policy.getFallbackSelectionFor(qualities, info(unchecked())))
            assertEquals(C.TIME_UNSET, policy.getRetryDelayMsFor(info(ended())))
            assertTrue(policy.getRetryDelayMsFor(info(unchecked())) != C.TIME_UNSET)
            // The library's own choice stays for what is no session's.
            assertTrue(policy.getFallbackSelectionFor(qualities, info(answered(410, "gone"))) != null)
        }
    }

    @Test
    fun `a scrub preview's picture refused as the session's end asks the session`() {
        fun refused(status: Int) = coil.network.HttpException(
            okhttp3.Response.Builder()
                .request(okhttp3.Request.Builder().url("http://media/thumbnails-1.jpg").build())
                .protocol(okhttp3.Protocol.HTTP_1_1)
                .code(status)
                .message("refused")
                .build(),
        )
        assertTrue(sessionEndedPicture(refused(410)))
        assertFalse(sessionEndedPicture(refused(404)))
        assertFalse(sessionEndedPicture(IOException("unreachable")))
    }

    @Test
    fun `a segment's timing is told by its address whatever pass it is asked with`() {
        val written = DataSpec(Uri.parse(SEGMENT))
        val sent = DataSpec(Uri.parse(withPass(SEGMENT, "another")))
        assertEquals(QoeAnalytics.key(written), QoeAnalytics.key(sent))
    }

    @Test
    fun `where the session fell away the account's token takes its place`() = runTest {
        val server = FakeSessionServer()
        val session = playSession(server)
        assertEquals("http://s/a?q=1", session.sign("http://s/a?q=1") { "account" })
        runCurrent()
        assertEquals("http://s/a?stream=pass-1", session.sign("http://s/a?stream=written") { "account" })
        // The session runs out, and the one asked for in its place does not open.
        server.openAnswers += Answer.Refused(refusal(500))
        server.beatAnswers += Answer.Refused(refusal(410, ENDED_BY_TIME))
        backgroundScope.launch { session.check() }
        runCurrent()
        assertEquals("http://s/a?stream=account", session.sign("http://s/a?stream=written") { "account" })
    }
}
