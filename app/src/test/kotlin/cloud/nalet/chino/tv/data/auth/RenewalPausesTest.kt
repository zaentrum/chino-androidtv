package cloud.nalet.chino.tv.data.auth

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource

/**
 * A renewal the sign-in service gave no answer to is tried again after pauses
 * that grow (issue 92): 5 s, 15 s, 30 s, then 60 s, from the start again
 * after an answer, or after the time the service names in Retry-After, 5
 * minutes at the most. A person's press is asked at once, and never beside a
 * renewal under way. A token still valid is used meanwhile. The clock is the
 * test's.
 */
@RunWith(RobolectricTestRunner::class)
class RenewalPausesTest {
    private val time = TestTimeSource()

    /** What the sign-in service does with a renewal. */
    @Volatile private var status = 503
    @Volatile private var body = ""
    @Volatile private var retryAfter: String? = null

    /** The connection is closed without a word. */
    @Volatile private var down = false

    /** Renewals that reached the sign-in service. */
    private val sent = AtomicInteger()

    /** Renewals held back until [answer] is counted down: [arrived] as one
     *  has reached the service, [beside] as one comes while another waits. */
    private class Hold {
        val answer = CountDownLatch(1)
        val arrived = CountDownLatch(1)
        val beside = CountDownLatch(1)
        val underWay = AtomicInteger()
    }

    @Volatile private var hold: Hold? = null

    private val socket = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))

    init {
        thread(isDaemon = true) {
            while (!socket.isClosed) {
                val connection = runCatching { socket.accept() }.getOrNull() ?: break
                thread(isDaemon = true) { runCatching { connection.use(::answer) } }
            }
        }
    }

    private fun answer(c: Socket) {
        val reader = BufferedReader(InputStreamReader(c.getInputStream()))
        reader.readLine() ?: return
        var length = 0
        while (true) {
            val line = reader.readLine() ?: break
            if (line.isEmpty()) break
            if (line.startsWith("Content-Length:", ignoreCase = true)) length = line.substringAfter(':').trim().toInt()
        }
        repeat(length) { reader.read() }
        sent.incrementAndGet()
        hold?.run {
            if (underWay.incrementAndGet() > 1) beside.countDown()
            arrived.countDown()
            answer.await(10, TimeUnit.SECONDS)
            underWay.decrementAndGet()
        }
        if (down) return
        val named = retryAfter?.let { "Retry-After: $it\r\n" }.orEmpty()
        c.getOutputStream().apply {
            write(
                ("HTTP/1.1 $status X\r\nContent-Type: application/json\r\n$named" +
                    "Content-Length: ${body.toByteArray().size}\r\nConnection: close\r\n\r\n$body").toByteArray(),
            )
            flush()
        }
    }

    @After
    fun stop() = socket.close()

    private fun client(): OidcDeviceClient {
        val base = "http://127.0.0.1:${socket.localPort}"
        return OidcDeviceClient(
            deviceAuthEndpoint = "$base/device", tokenEndpoint = "$base/token", userinfoEndpoint = "$base/userinfo",
            clientId = "tv", pauses = RenewalPauses(time),
        )
    }

    private fun answers() {
        status = 200
        body = """{"access_token":"access-2","refresh_token":"refresh-2","expires_in":300}"""
    }

    private fun answersNothing() {
        status = 503
        body = ""
    }

    private fun OidcDeviceClient.asks(): Renewal = runBlocking { refresh("refresh-1") }

    private fun OidcDeviceClient.fails() {
        val renewal = asks()
        assertTrue("$renewal is an answer", renewal is Renewal.NoAnswer)
    }

    /** The renewal after [fails] is not sent before [pause] has passed, and is then. */
    private fun OidcDeviceClient.sendsAgainAfter(pause: Duration) {
        val before = sent.get()
        time += pause - 1.milliseconds
        fails()
        assertEquals("sent before $pause had passed", before, sent.get())
        time += 1.milliseconds
        fails()
        assertEquals("not sent once $pause had passed", before + 1, sent.get())
    }

    @Test
    fun `issue 92 the pauses grow from 5 to 60 seconds`() {
        val client = client()
        client.fails()
        client.fails()
        assertEquals("asked again at once", 1, sent.get())
        for (pause in listOf(5, 15, 30, 60, 60, 60)) client.sendsAgainAfter(pause.seconds)
    }

    @Test
    fun `issue 92 an answer starts the pauses over`() {
        for (refusal in listOf(false, true)) {
            val client = client()
            answersNothing()
            client.fails()
            client.sendsAgainAfter(5.seconds)
            // The next is 15 s on, and is answered.
            time += 15.seconds
            if (refusal) {
                status = 400
                body = """{"error":"invalid_grant"}"""
                assertEquals(Renewal.Refused, client.asks())
            } else {
                answers()
                assertTrue(client.asks() is Renewal.Renewed)
            }
            // After it nothing is held: the next is sent at once, and the
            // pause after it is 5 s again.
            answersNothing()
            val before = sent.get()
            client.fails()
            assertEquals(before + 1, sent.get())
            client.sendsAgainAfter(5.seconds)
        }
    }

    @Test
    fun `issue 92 a connection that fails pauses too`() {
        down = true
        val client = client()
        client.fails()
        client.fails()
        assertEquals(1, sent.get())
        client.sendsAgainAfter(5.seconds)
    }

    @Test
    fun `issue 92 the time the service names wins, 5 minutes at the most`() {
        for ((named, pause) in listOf("120" to 120, "1" to 1, "300" to 300, "900" to 300, "soon" to 5, "-3" to 5)) {
            val client = client()
            retryAfter = named
            client.fails()
            client.sendsAgainAfter(pause.seconds)
        }
    }

    /** [millis] as an HTTP date (RFC 9110, section 5.6.7). */
    private fun httpDate(millis: Long): String =
        SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss 'GMT'", Locale.US)
            .apply { timeZone = TimeZone.getTimeZone("GMT") }
            .format(Date(millis))

    @Test
    fun `issue 92 the time the service names as a date is taken too`() {
        // About two minutes from now, to the second: the clock of the device.
        retryAfter = httpDate(System.currentTimeMillis() + 120_000)
        val client = client()
        client.fails()
        time += 100.seconds
        client.fails()
        assertEquals(1, sent.get())
        time += 21.seconds
        client.fails()
        assertEquals(2, sent.get())
        // A date already past holds nothing back.
        retryAfter = httpDate(System.currentTimeMillis() - 60_000)
        time += 300.seconds
        client.fails()
        client.fails()
        assertEquals(4, sent.get())
    }

    @Test
    fun `issue 92 a press is asked at once, and only it`() {
        retryAfter = "300"
        val client = client()
        client.fails()
        RenewalPauses.personPressed()
        client.fails()
        assertEquals("the press waited", 2, sent.get())
        client.fails()
        assertEquals("asked again without a press", 2, sent.get())
    }

    private val lapses = CopyOnWriteArrayList<String>()

    /** The parent active, their token [life] ms from its end. */
    private fun signedIn(life: Long): Pair<AccountStore, TokenManager> {
        val store = AccountStore(
            ApplicationProvider.getApplicationContext<Context>()
                .getSharedPreferences("renewal-pauses-test", Context.MODE_PRIVATE)
                .also { it.edit().clear().commit() },
        )
        runBlocking {
            store.addOrUpdate(
                Account(
                    id = "parent", displayName = "parent", email = "", accessToken = "access-1", refreshToken = "refresh-1",
                    expiresAtEpochMillis = System.currentTimeMillis() + life, lastUsedAt = 0,
                ),
                setActive = true,
            )
        }
        return store to TokenManager(store, client(), onLapsed = { lapses += it })
    }

    @Test
    fun `issue 92 a token still valid is used while no answer comes and while the pause runs`() {
        // Half a minute left: renewed ahead of its end.
        val (_, tokens) = signedIn(life = 30_000)
        assertEquals("access-1", tokens.validAccessTokenBlocking())
        assertEquals("while the pause runs", "access-1", tokens.validAccessTokenBlocking())
        assertEquals("access-1", tokens.tokenOf("parent"))
        assertEquals(1, sent.get())
        // After a 401 the token is no use: the call fails as not answered.
        assertTrue(runCatching { tokens.forceRefreshBlocking() }.exceptionOrNull() is java.io.IOException)
        assertTrue(runCatching { tokens.forceRefreshOf("parent") }.exceptionOrNull() is java.io.IOException)
        assertEquals(1, sent.get())
        assertEquals(emptyList<String>(), lapses.toList())
    }

    @Test
    fun `issue 92 one renewal at a time, and a press made meanwhile is asked once it has ended`() {
        for (pressed in listOf(false, true)) {
            val (_, tokens) = signedIn(life = -1_000)
            val before = sent.get()
            val held = Hold().also { hold = it }
            val first = thread { runCatching { tokens.forceRefreshBlocking() } }
            assertTrue(held.arrived.await(10, TimeUnit.SECONDS))
            if (pressed) RenewalPauses.personPressed()
            val second = thread { runCatching { tokens.forceRefreshBlocking() } }
            // Time for a second renewal to arrive, were one sent beside the first.
            assertFalse("two renewals side by side", held.beside.await(500, TimeUnit.MILLISECONDS))
            held.answer.countDown()
            first.join(10_000)
            second.join(10_000)
            // Without a press the second takes the first one's answer.
            assertEquals("pressed: $pressed", before + if (pressed) 2 else 1, sent.get())
        }
    }
}
