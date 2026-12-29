package cloud.nalet.chino.tv.feedback

import cloud.nalet.chino.tv.data.api.AccountBearers
import cloud.nalet.chino.tv.data.api.ChinoApi
import cloud.nalet.chino.tv.data.api.RetrofitFactory
import cloud.nalet.chino.tv.data.play.OpenPlaySession
import cloud.nalet.chino.tv.data.play.PlayDevice
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.SerializationException
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.CopyOnWriteArrayList

/**
 * No report carries a session's pass or id (issue 468, zaentrum): not the one
 * filed from Settings, not a player's, not a crash's, neither as sent nor as
 * kept on disk. The addresses here name no host, which [scrubServers] would
 * replace whole.
 *
 * What is sent is looked at whole, and it holds a random UUID, the boundary
 * between its parts: the pass and the id here have letters no UUID has.
 */
class ReportSecretsTest {
    @get:Rule val folder = TemporaryFolder()

    private val pass = "the-pass"
    private val session = "the-session"

    private val secret =
        "GET /api/v1/items/t1/play/master.m3u8?stream=$pass&q=high, POST /api/v1/play/sessions/$session/beat"

    private val sent = CopyOnWriteArrayList<String>()

    /** What the server answers a play session's opening and a stream token's
     *  request with. */
    private var answer = "{}"

    private val api: ChinoApi = RetrofitFactory.retrofit(
        "https://media.example.org/api/",
        RetrofitFactory.httpClient(tokenProvider = { "tok-1" }, forceRefresh = { null }, accounts = AccountBearers.None)
            .addInterceptor { chain ->
                val request = chain.request()
                val report = request.url.encodedPath.endsWith("/feedback")
                if (report) sent += Buffer().also { request.body?.writeTo(it) }.readUtf8()
                Response.Builder()
                    .request(request)
                    .protocol(Protocol.HTTP_1_1)
                    .code(201)
                    .message("fake")
                    .body((if (report) """{"id":1}""" else answer).toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build(),
    ).create(ChinoApi::class.java)

    private val store by lazy { FilePendingReportStore(folder.root) }
    private val reporter by lazy { BugReporter(api, staticContext = emptyMap(), pendingStore = store) }

    /** Each kind on its own, and named without the text: a build's log is no
     *  place for a secret either. */
    private fun noSecret(where: String, text: String) {
        assertFalse("a pass is in the report as it is $where", pass in text)
        assertFalse("a session id is in the report as it is $where", session in text)
    }

    private fun clean(where: String, text: String) {
        noSecret(where, text)
        assertTrue("no address with its pass taken out in the report as it is $where", "stream=…" in text)
        assertTrue("no address with its session id taken out in the report as it is $where", "sessions/…/beat" in text)
    }

    private fun kept() = runBlocking { store.list() }.single().content

    private fun waitFor(what: String, done: () -> Boolean) {
        val end = System.nanoTime() + 10_000_000_000
        while (!done()) {
            check(System.nanoTime() < end) { "not in 10 s: $what" }
            Thread.sleep(5)
        }
    }

    @Test
    fun `a report filed from Settings`() = runBlocking {
        reporter.reportManual(title = secret, description = secret, context = mapOf("last" to secret))
        clean("sent", sent.single())
    }

    @Test
    fun `a player's, as it is kept and as it is sent`() {
        val report = BugReporter.Auto("player", secret, secret, "f".repeat(64), mapOf("last" to secret))
        reporter.hold("one", send = false) { report }
        clean("kept", kept())
        reporter.hold("one", send = true) { report }
        waitFor("sent") { sent.size == 1 }
        clean("sent", sent.single())
    }

    @Test
    fun `a crash's, as it is kept and as it is sent at the next start`() = runBlocking {
        store.writeCrashSync(secret, "f".repeat(64), mapOf("last" to secret))
        clean("kept", kept())
        reporter.flushPending()
        clean("sent", sent.single())
    }

    /** The decoder's own words quote the answer it could not read, from
     *  anywhere in it. */
    private fun unreadable(request: suspend () -> Unit): SerializationException = runBlocking {
        try {
            request()
        } catch (e: SerializationException) {
            assertTrue("the decoder quotes nothing", pass in e.message.orEmpty())
            return@runBlocking e
        }
        throw AssertionError("the answer was read")
    }

    @Test
    fun `an answer with a stream token that could not be read`() = runBlocking {
        answer = """{"stream_token":"$pass","expires_at":12}"""
        val e = unreadable { api.mintStreamToken() }
        // As the stop of a player whose preparing failed is reported.
        reporter.reportManual(title = "Playback failed", description = e.message.orEmpty())
        noSecret("sent", sent.single())
        assertTrue("what could not be read is not said", "expires_at" in sent.single())
    }

    @Test
    fun `a play session's opening that could not be read, as a crash's cause`() = runBlocking {
        answer = """{"id":"$session","stream":"${"x".repeat(300)}$pass","expiresAt":12}"""
        val e = unreadable {
            api.openPlaySession(OpenPlaySession("play", "t1", device = PlayDevice("i", "TV", "tv"), client = "c"), null)
        }
        answer = """{"id":"$session","stream":"$pass","expiresAt":12}"""
        val whole = unreadable {
            api.openPlaySession(OpenPlaySession("play", "t1", device = PlayDevice("i", "TV", "tv"), client = "c"), null)
        }
        e.addSuppressed(whole)
        store.writeCrashSync(IllegalStateException("crashed", e).stackTraceToString(), "f".repeat(64), emptyMap())
        noSecret("kept", kept())
        reporter.flushPending()
        noSecret("sent", sent.single())
        // Its frames, and what comes after the quoted answer, stay.
        assertTrue("the stack after the quoted answer is gone", "Suppressed: " in sent.single() && "ReportSecretsTest" in sent.single())
    }
}
