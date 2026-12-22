package cloud.nalet.chino.tv.feedback

import cloud.nalet.chino.tv.data.api.AccountBearers
import cloud.nalet.chino.tv.data.api.ChinoApi
import cloud.nalet.chino.tv.data.api.RetrofitFactory
import kotlinx.coroutines.runBlocking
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
 */
class ReportSecretsTest {
    @get:Rule val folder = TemporaryFolder()

    private val secret =
        "GET /api/v1/items/t1/play/master.m3u8?stream=the-pass&q=high, POST /api/v1/play/sessions/5e55/beat"

    private val sent = CopyOnWriteArrayList<String>()

    private val api: ChinoApi = RetrofitFactory.retrofit(
        "https://media.example.org/api/",
        RetrofitFactory.httpClient(tokenProvider = { "tok-1" }, forceRefresh = { null }, accounts = AccountBearers.None)
            .addInterceptor { chain ->
                val request = chain.request()
                sent += Buffer().also { request.body?.writeTo(it) }.readUtf8()
                Response.Builder()
                    .request(request)
                    .protocol(Protocol.HTTP_1_1)
                    .code(201)
                    .message("fake")
                    .body("""{"id":1}""".toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build(),
    ).create(ChinoApi::class.java)

    private val store by lazy { FilePendingReportStore(folder.root) }
    private val reporter by lazy { BugReporter(api, staticContext = emptyMap(), pendingStore = store) }

    private fun clean(text: String) {
        assertTrue(text, "stream=…" in text && "sessions/…/beat" in text)
        assertFalse(text, "the-pass" in text || "5e55" in text)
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
        clean(sent.single())
    }

    @Test
    fun `a player's, as it is kept and as it is sent`() {
        val report = BugReporter.Auto("player", secret, secret, "f".repeat(64), mapOf("last" to secret))
        reporter.hold("one", send = false) { report }
        clean(kept())
        reporter.hold("one", send = true) { report }
        waitFor("sent") { sent.size == 1 }
        clean(sent.single())
    }

    @Test
    fun `a crash's, as it is kept and as it is sent at the next start`() = runBlocking {
        store.writeCrashSync(secret, "f".repeat(64), mapOf("last" to secret))
        clean(kept())
        reporter.flushPending()
        clean(sent.single())
    }
}
