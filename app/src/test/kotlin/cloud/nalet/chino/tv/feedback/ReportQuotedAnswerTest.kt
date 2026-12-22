package cloud.nalet.chino.tv.feedback

import cloud.nalet.chino.tv.data.api.AccountBearers
import cloud.nalet.chino.tv.data.api.ChinoApi
import cloud.nalet.chino.tv.data.api.RetrofitFactory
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
 * No report carries what an answer that could not be read said: not one sent
 * at once, not a crash's, neither as sent nor as kept on disk.
 *
 * What is sent is looked at whole, and it holds a random UUID, the boundary
 * between its parts: the value here has letters no UUID has.
 */
class ReportQuotedAnswerTest {
    @get:Rule val folder = TemporaryFolder()

    private val secret = "the-pass"

    private val sent = CopyOnWriteArrayList<String>()

    /** What the server answers a stream token's request with. */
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

    /** Named without the text: a build's log is no place for it either. */
    private fun noSecret(where: String, text: String) =
        assertFalse("what the answer said is in the report as it is $where", secret in text)

    private fun kept() = runBlocking { store.list() }.single().content

    /** The decoder's own words quote the answer it could not read, from
     *  anywhere in it. */
    private fun unreadable(body: String): SerializationException = runBlocking {
        answer = body
        try {
            api.mintStreamToken()
        } catch (e: SerializationException) {
            assertTrue("the decoder quotes nothing", secret in e.message.orEmpty())
            return@runBlocking e
        }
        throw AssertionError("the answer was read")
    }

    @Test
    fun `an answer that could not be read, in a report sent at once`() = runBlocking {
        val e = unreadable("""{"stream_token":"$secret","expires_at":12}""")
        // As the stop of a player whose preparing failed is reported.
        reporter.reportManual(title = "Playback failed", description = e.message.orEmpty())
        noSecret("sent", sent.single())
        assertTrue("what could not be read is not said", "expires_at" in sent.single())
    }

    @Test
    fun `a long answer, quoted in part, as a crash's cause`() = runBlocking {
        // A piece from within a value, without its field's name.
        val e = unreadable("""{"stream_token":"${"x".repeat(300)}$secret","expires_at":12}""")
        assertFalse("the field's name is quoted", "stream_token" in e.message.orEmpty())
        e.addSuppressed(unreadable("""{"stream_token":"$secret","expires_at":12}"""))
        val stack = IllegalStateException("crashed", e).stackTraceToString()
        store.writeCrashSync(stack, "f".repeat(64), mapOf("last" to e.message.orEmpty()))
        noSecret("kept", kept())
        reporter.flushPending()
        noSecret("sent", sent.single())
        // Its frames, and what comes after the quoted answer, stay.
        assertTrue("the stack after the quoted answer is gone", "Suppressed: " in sent.single() && "ReportQuotedAnswerTest" in sent.single())
    }

    @Test
    fun `a server whose name is in the decoder's words`() = runBlocking {
        val e = unreadable("""{"stream_token":"$secret","expires_at":12}""")
        val named = FilePendingReportStore(folder.root, hosts = { listOf("input") })
        BugReporter(api, staticContext = emptyMap(), pendingStore = named).reportManual(description = e.message.orEmpty())
        noSecret("sent", sent.single())
    }
}
