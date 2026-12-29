package cloud.nalet.chino.tv.data.devices

import cloud.nalet.chino.tv.data.api.AccountBearers
import cloud.nalet.chino.tv.data.api.RetrofitFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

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
