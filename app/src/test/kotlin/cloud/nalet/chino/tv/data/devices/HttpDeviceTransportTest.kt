package cloud.nalet.chino.tv.data.devices

import cloud.nalet.chino.tv.data.api.AccountBearers
import cloud.nalet.chino.tv.data.api.RetrofitFactory
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.ResponseBody.Companion.asResponseBody
import okio.ForwardingSource
import okio.buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.coroutines.CoroutineContext

/** A device's two requests as they go over the wire. */
class HttpDeviceTransportTest {
    private val server = StreamServer()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** The account's bearer, and the next one once it is renewed. */
    @Volatile
    private var bearer = "bearer-1"
    private var renewals = 0

    private val client = RetrofitFactory.httpClient(
        tokenProvider = { "another-account" },
        forceRefresh = { null },
        accounts = object : AccountBearers {
            override fun tokenOf(accountId: String) = bearer.takeIf { accountId == "viewer" }
            override fun forceRefreshOf(accountId: String): String {
                renewals++
                bearer = "bearer-2"
                return bearer
            }

            override fun refusedAfterRefresh(accountId: String) {}
            override fun deleted(accountId: String) {}
        },
    ).build()

    /** The app's clock. */
    @Volatile
    private var clock = 4_000L

    private val transport = HttpDeviceTransport(client, server.base, "viewer", { clock }, scope)

    @After
    fun tearDown() {
        scope.cancel()
        server.stop()
    }

    private fun <T> run(block: suspend CoroutineScope.() -> T): T = runBlocking { withTimeout(20_000) { block() } }

    @Test
    fun `the connection says who connects and what it can do, and gives its lines as they come`() = run {
        val asked = async(Dispatchers.IO) { transport.connect(TV) }
        val request = server.next()
        request.stream()
        request.say(": connected\n\n")
        val link = asked.await()

        assertEquals("POST /api/v1/me/devices/connect", "${request.method} ${request.path}")
        assertEquals("Bearer bearer-1", request.headers["authorization"])
        assertEquals(
            """{"device":{"id":"0123456789abcdef0123456789abcdef","name":"Living Room TV","kind":"tv"},""" +
                """"client":"chino-androidtv test","shown":true,""" +
                """"can":["play","pause","seek","back","forward","skip","next","previous","audio","subtitles","stop"]}""",
            request.body,
        )
        assertEquals(4_000L, link.sentAtMs)
        assertEquals(": connected", link.lines.receive())
        assertEquals("", link.lines.receive())
        request.say("event: ask\ndata: {}\n\n")
        assertEquals("event: ask", link.lines.receive())
        assertEquals("data: {}", link.lines.receive())
        link.close()
        assertTrue(request.closedByTheApp())
    }

    @Test
    fun `an ask is answered at its own address, with the account's bearer`() = run {
        val answered = async(Dispatchers.IO) { transport.answer("0b1f9b2e-1111-4222-8333-944445555666", AskAnswer.done("paused", 1200)) }
        val request = server.next()
        request.answer(204)
        answered.await()

        assertEquals("POST /api/v1/me/devices/asks/0b1f9b2e-1111-4222-8333-944445555666", "${request.method} ${request.path}")
        assertEquals("Bearer bearer-1", request.headers["authorization"])
        assertEquals("""{"done":true,"state":"paused","positionSec":1200}""", request.body)
    }

    @Test
    fun `14_C22 what is left of an answer is not read on the caller's thread`() {
        val closedOn = CopyOnWriteArrayList<Thread>()
        val watched = client.newBuilder().addInterceptor { chain ->
            val response = chain.proceed(chain.request())
            val body = response.body!!
            val source = object : ForwardingSource(body.source()) {
                override fun close() {
                    closedOn += Thread.currentThread()
                    super.close()
                }
            }
            response.newBuilder().body(source.buffer().asResponseBody(body.contentType(), body.contentLength())).build()
        }.build()
        val transport = HttpDeviceTransport(watched, server.base, "viewer", { clock }, scope)
        run {
            val caller = Thread.currentThread()
            val answered = launch { transport.answer("0b1f", AskAnswer.NOT_NOW) }
            withContext(Dispatchers.IO) { server.next() }.answer(204)
            answered.join()
            // A connection that is refused is closed the same way.
            val refused = launch { runCatching { transport.connect(TV) } }
            withContext(Dispatchers.IO) { server.next() }.answer(503, """{"error":"busy"}""")
            refused.join()
            assertEquals(2, closedOn.size)
            assertTrue(closedOn.none { it === caller })
        }
    }

    @Test
    fun `an ask's id is one part of the address, whatever it says`() = run {
        val answered = async(Dispatchers.IO) { transport.answer("../../play/sessions", AskAnswer.NOT_NOW) }
        val request = server.next()
        request.answer(204)
        answered.await()

        assertEquals("/api/v1/me/devices/asks/..%2F..%2Fplay%2Fsessions", request.path)
        assertEquals("""{"done":false,"reason":"not_now"}""", request.body)
    }

    @Test
    fun `a 401 is answered with a new bearer`() = run {
        val asked = async(Dispatchers.IO) { transport.connect(TV) }
        val first = server.next()
        clock = 9_000L
        first.answer(401, """{"error":"unauthorized"}""")
        val again = server.next()
        again.stream()
        val link = asked.await()
        link.close()

        assertEquals("Bearer bearer-2", again.headers["authorization"])
        assertEquals(1, renewals)
        // Counted from the request the server took, not from the first.
        assertEquals(9_000L, link.sentAtMs)
    }

    @Test
    fun `a full account and a server without devices are refusals`() = run {
        for (status in listOf(429, 404, 503)) {
            val asked = async(Dispatchers.IO) { runCatching { transport.connect(TV) }.exceptionOrNull() }
            server.next().answer(status, """{"error":"too_many_devices"}""")

            assertEquals(status, (asked.await() as DeviceRefused).status)
        }
    }

    @Test
    fun `a refusal is waited for as its Retry-After says, at most five minutes, and a minute without one`() = run {
        val inTwoMinutes = java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME.format(
            java.time.ZonedDateTime.now(java.time.ZoneOffset.UTC).plusSeconds(120),
        )
        val waits = listOf("30", "900", "99999999999", null, "0", "soon", inTwoMinutes).map { named ->
            val asked = async(Dispatchers.IO) { runCatching { transport.connect(TV) }.exceptionOrNull() }
            server.next().answer(429, headers = named?.let { "Retry-After: $it\r\n" }.orEmpty())
            (asked.await() as DeviceRefused).pauseMs
        }

        assertEquals(listOf(30_000L, 300_000L, 300_000L, 60_000L, 60_000L, 60_000L), waits.dropLast(1))
        assertTrue("${waits.last()}", waits.last() in 100_000L..120_000L)
    }

    @Test
    fun `a 401 that a new bearer doesn't mend is a refusal`() = run {
        val asked = async(Dispatchers.IO) { runCatching { transport.connect(TV) }.exceptionOrNull() }
        server.next().answer(401)
        val again = server.next()
        again.answer(401)

        val refused = asked.await() as DeviceRefused
        assertEquals("Bearer bearer-2", again.headers["authorization"])
        assertEquals(401 to 60_000L, refused.status to refused.pauseMs)
        assertEquals(1, renewals)
    }

    /** The server says something every 20 s; the app's own calls give up after
     *  20 s of nothing, the stream must not. */
    @Test
    fun `the stream is read for longer than the app's calls wait`() = run {
        val impatient = client.newBuilder().readTimeout(300, TimeUnit.MILLISECONDS).build()
        val transport = HttpDeviceTransport(impatient, server.base, "viewer", { clock }, scope)
        val asked = async(Dispatchers.IO) { transport.connect(TV) }
        val request = server.next()
        request.stream()
        val link = asked.await()

        kotlinx.coroutines.delay(1_200)
        request.say(": hb\n")

        assertEquals(": hb", link.lines.receive())
        link.close()
    }

    @Test
    fun `a connect given up as its answer arrives leaves no connection open`() {
        // A thread that runs what is queued only when the test says.
        val queued = LinkedBlockingQueue<Runnable>()
        val stepped = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) = queued.put(block)
        }
        fun next() = checkNotNull(queued.poll(10, TimeUnit.SECONDS)) { "nothing queued in 10 s" }
        val job = CoroutineScope(stepped).launch { transport.connect(TV) }
        next().run()
        val request = server.next()
        request.stream()
        // The answer is there, and not yet taken as the app is put away.
        val taking = next()
        job.cancel()
        taking.run()

        assertTrue(request.closedByTheApp())
    }

    @Test
    fun `a connection that is cut ends its lines`() = run {
        val asked = async(Dispatchers.IO) { transport.connect(TV) }
        val request = server.next()
        request.stream()
        val link = asked.await()
        request.say("event: ask\ndata: {\"id\":\"q1\"")
        assertEquals("event: ask", link.lines.receive())
        request.cut()

        assertEquals("data: {\"id\":\"q1\"", link.lines.receive())
        assertNull(link.lines.receiveCatching().getOrNull())
    }

    /** The whole of it over the wire: connect, hello, an ask, its answer. */
    @Test
    fun `an ask on the stream is done and its answer arrives`() = run {
        val players = AskedPlayers()
        players.take { ask, _ -> AskAnswer.done("playing", ask.positionSec) }
        val connection = DeviceConnection(transport, players, { 4_000L }, Dispatchers.Default)
        val running = scope.launch { connection.run(TV) }
        val stream = server.next()
        stream.stream()
        stream.say(": connected\n\n" + hello() + ": hb\n\n" + ask("q1"))

        val answer = server.next()
        answer.answer(204)

        assertEquals("/api/v1/me/devices/asks/q1", answer.path)
        assertEquals("""{"done":true,"state":"playing","positionSec":1200}""", answer.body)
        running.cancel()
        assertTrue(stream.closedByTheApp())
    }
}
