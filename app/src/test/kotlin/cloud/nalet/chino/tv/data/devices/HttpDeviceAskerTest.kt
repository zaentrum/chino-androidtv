package cloud.nalet.chino.tv.data.devices

import cloud.nalet.chino.tv.data.api.AccountBearers
import cloud.nalet.chino.tv.data.api.RetrofitFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.ResponseBody.Companion.asResponseBody
import okio.Buffer
import okio.ForwardingSource
import okio.buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

/** An ask of another device as it goes over the wire, and what its answer
 *  says (change 14.C22). */
class HttpDeviceAskerTest {
    private val server = StreamServer()

    private val client = RetrofitFactory.httpClient(
        tokenProvider = { "another-account" },
        forceRefresh = { null },
        accounts = object : AccountBearers {
            override fun tokenOf(accountId: String) = "bearer-1".takeIf { accountId == "viewer" }
            override fun forceRefreshOf(accountId: String): String? = null
            override fun refusedAfterRefresh(accountId: String) {}
            override fun deleted(accountId: String) {}
        },
    ).build()

    private val asker = HttpDeviceAsker(client, server.base)

    @After
    fun tearDown() = server.stop()

    @Test
    fun `an ask goes to the device as the account, and its answer comes back`() = runBlocking {
        withTimeout(20_000) {
            val reply = async(Dispatchers.IO) {
                asker.ask("viewer", "d_x8/1", "d_own", Ask(Control.Forward, "forward", "e1"))
            }
            val request = server.next()
            request.answer(200, """{"state":"playing","positionSec":110}""")

            assertEquals("POST /api/v1/me/devices/d_x8%2F1/ask", "${request.method} ${request.path}")
            assertEquals("Bearer bearer-1", request.headers["authorization"])
            assertEquals("""{"by":"d_own","do":"forward"}""", request.body)
            assertEquals(AskReply(Outcome.Done, "playing", 110.0), reply.await())
        }
    }

    /** RemoteDevices asks from the main thread, where Android refuses to read
     *  a socket. */
    @Test
    fun `14_C22 no part of the answer is read on the thread the ask was made on`() {
        val readOn = CopyOnWriteArrayList<Thread>()
        val watched = client.newBuilder().addInterceptor { chain ->
            val response = chain.proceed(chain.request())
            val body = response.body!!
            val source = object : ForwardingSource(body.source()) {
                override fun read(sink: Buffer, byteCount: Long): Long {
                    readOn += Thread.currentThread()
                    return super.read(sink, byteCount)
                }
            }
            response.newBuilder().body(source.buffer().asResponseBody(body.contentType(), body.contentLength())).build()
        }.build()
        runBlocking {
            withTimeout(20_000) {
                val caller = Thread.currentThread()
                val asked = async { HttpDeviceAsker(watched, server.base).ask("viewer", "d", null, Ask(Control.Toggle, "pause")) }
                withContext(Dispatchers.IO) { server.next() }.answer(409, """{"reason":"cannot_play"}""")
                assertEquals(Outcome.CannotPlay, asked.await().outcome)
                assertTrue(readOn.isNotEmpty())
                assertTrue(readOn.none { it === caller })
            }
        }
    }

    @Test
    fun `14_C22 an ask that is no longer waited for ends its call`() = runBlocking {
        withTimeout(20_000) {
            val asked = async(Dispatchers.IO) { asker.ask("viewer", "d", null, Ask(Control.Toggle, "pause")) }
            val request = withContext(Dispatchers.IO) { server.next() }
            withTimeout(2_000) { asked.cancelAndJoin() }
            assertTrue(request.closedByTheApp())
        }
    }

    @Test
    fun `a body has only what its ask takes`() {
        fun body(ask: Ask, by: String? = "d") = askBody(by, ask).toString()
        assertEquals("""{"do":"pause"}""", body(Ask(Control.Toggle, "pause"), by = null))
        assertEquals("""{"by":"d","do":"seek","positionSec":90}""", body(Ask(Control.Seek, "seek", "e1", positionSec = 90)))
        assertEquals("""{"by":"d","do":"skip","part":"intro"}""", body(Ask(Control.Skip, "skip", "e1", part = "intro")))
        assertEquals("""{"by":"d","do":"audio","track":"a1"}""", body(Ask(Control.Audio, "audio", "e1", track = "a1", twin = "a2")))
        // No subtitles is written, not left out.
        assertEquals("""{"by":"d","do":"subtitles","track":null}""", body(Ask(Control.Subtitles, "subtitles", "e1")))
        assertEquals("""{"by":"d","do":"volume","level":0}""", body(Ask(Control.Volume, "volume", level = 0)))
        assertEquals("""{"by":"d","do":"volume","muted":false}""", body(Ask(Control.Mute, "volume", muted = false)))
        assertEquals("""{"by":"d","do":"next"}""", body(Ask(Control.Next, "next", "e1", word = 4)))
    }

    @Test
    fun `what each answer says`() {
        fun outcome(status: Int, body: String? = null) = askReply(status, body).outcome
        assertEquals(Outcome.Done, outcome(200, "not json"))
        assertEquals(Outcome.CannotPlay, outcome(409, """{"reason":"cannot_play"}"""))
        assertEquals(Outcome.NeedsClick, outcome(409, """{"reason":"needs_click"}"""))
        assertEquals(Outcome.Refused, outcome(409, """{"reason":"not_now"}"""))
        assertEquals(Outcome.Refused, outcome(409))
        assertEquals(Outcome.Refused, outcome(429))
        for (status in listOf(401, 404, 500, 503, 504)) assertEquals("$status", Outcome.NoAnswer, outcome(status))
    }
}
