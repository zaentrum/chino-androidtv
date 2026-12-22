package cloud.nalet.chino.tv.feedback

import cloud.nalet.chino.tv.data.api.ChinoApi
import cloud.nalet.chino.tv.data.api.FeedbackReport
import cloud.nalet.chino.tv.data.api.FeedbackResponse
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.RequestBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

/** Issue 64: the reports kept on disk, and what is sent of them. */
class PendingReportsTest {
    @get:Rule val folder = TemporaryFolder()

    @Volatile private var offline = false
    @Volatile private var attempts = 0
    private val reports = CopyOnWriteArrayList<FeedbackReport>()

    private val api = java.lang.reflect.Proxy.newProxyInstance(
        ChinoApi::class.java.classLoader, arrayOf(ChinoApi::class.java),
    ) { _, method, args ->
        check(method.name == "submitFeedbackParts") { method.name }
        attempts++
        if (offline) throw java.io.IOException("no network")
        val body = Buffer().also { (args[0] as RequestBody).writeTo(it) }.readUtf8()
        reports += Json.decodeFromString(FeedbackReport.serializer(), body)
        FeedbackResponse(id = 1)
    } as ChinoApi

    private fun store(owner: ReportOwner = ReportOwner()) =
        FilePendingReportStore(folder.root, hosts = { listOf("nas") }, crashOwner = { owner })

    private fun reporter(owner: ReportOwner = ReportOwner()) = BugReporter(api, emptyMap(), store(owner)) { owner }

    private fun files() = folder.root.list().orEmpty().sorted()

    private fun auto(fingerprint: String, gaveUp: Boolean = false, description: String = "stack") =
        BugReporter.Auto("player", fingerprint, description, fingerprint, emptyMap(), gaveUp)

    private fun until(done: () -> Boolean) {
        val end = System.nanoTime() + 10_000_000_000
        while (!done()) {
            check(System.nanoTime() < end) { "not done in 10 s" }
            Thread.sleep(10)
        }
    }

    @Test
    fun `a report whose send fails stays for the next start`() = runBlocking {
        offline = true
        reporter().hold("one", send = true) { auto("a") }
        until { attempts == 1 }
        Thread.sleep(200)
        assertEquals(1, files().size)
        offline = false
        reporter().flushPending()
        assertEquals("a", reports.single().fingerprint)
        assertEquals(emptyList<String>(), files())
    }

    @Test
    fun `a failed send takes nothing of the session's limit`() {
        val reporter = reporter()
        offline = true
        listOf("a", "b", "c").forEachIndexed { i, fp ->
            reporter.hold(fp, send = true) { auto(fp) }
            until { attempts == i + 1 }
        }
        Thread.sleep(200)
        offline = false
        reporter.hold("d", send = true) { auto("a") }
        until { reports.size == 1 }
    }

    @Test
    fun `one place of the three is kept for a play given up`() {
        val reporter = reporter()
        listOf("a", "b", "c").forEach { reporter.hold(it, send = true) { auto(it) } }
        until { files().isEmpty() }
        assertEquals(2, reports.size)
        reporter.hold("d", send = true) { auto("d", gaveUp = true) }
        until { reports.size == 3 }
        reporter.hold("e", send = true) { auto("e", gaveUp = true) }
        until { files().isEmpty() }
        assertEquals(3, reports.size)
    }

    @Test
    fun `held reports don't push out a crash's, and keep five of their own`() {
        val store = store()
        repeat(7) {
            store.writeHeldSync(store.heldName("aaaa-$it"), PendingReport("player", description = "d"))
        }
        assertEquals(5, files().size)
        store.writeCrashSync("stack", "fp", emptyMap())
        assertEquals(6, files().size)
        repeat(6) {
            Thread.sleep(2)
            store.writeCrashSync("stack", "fp", emptyMap())
        }
        assertEquals(5, files().count { it.endsWith(".held.json") })
        assertEquals(10, files().size)
        assertTrue(files().all { it.first().isDigit() })
    }

    @Test
    fun `a write that fails leaves the report that was there`() = runBlocking {
        val store = store()
        store.writeHeldSync("1.held.json", PendingReport("player", description = "the first"))
        File(folder.root, "1.held.json.part").mkdir()
        store.writeHeldSync("1.held.json", PendingReport("player", description = "the second"))
        assertTrue("the first" in store.list().single().content)
    }

    @Test
    fun `what a dead write left beside is dropped as the reports are listed`() = runBlocking {
        val store = store()
        store.writeHeldSync("1.held.json", PendingReport("player", description = "whole"))
        File(folder.root, "2.held.json.part").writeText("half")
        assertEquals(listOf("1.held.json"), store.list().map { it.name })
        assertEquals(listOf("1.held.json"), files())
    }

    @Test
    fun `text that could not be cleaned is left out, and nothing is thrown`() = runBlocking {
        // As a pattern the platform's engine rejects would: an Error.
        val failing = FilePendingReportStore(folder.root, scrub = { text, _ ->
            if ("nas" in text) throw ExceptionInInitializerError("rejected") else text
        })
        val reporter = BugReporter(api, emptyMap(), failing)
        offline = true
        reporter.hold("one", send = false) {
            BugReporter.Auto("player", "nas", "nas failed", "a", mapOf("x" to "nas", "y" to "kept"))
        }
        failing.writeCrashSync("nas failed", "fp", emptyMap())
        failing.list().forEach { assertFalse(it.content, "nas" in it.content) }
        offline = false
        reporter.reportManual(title = "nas", description = "nas failed", context = mapOf("x" to "nas"))
        val report = reports.single()
        assertFalse(report.toString(), "nas" in report.toString())
        assertEquals("[removed]", report.description)
    }

    @Test
    fun `no report names a server, on disk or sent`() = runBlocking {
        val said = "Failed to connect to media.example.org/192.0.2.7:443 and nas"
        offline = true
        reporter().hold("one", send = false) { auto("a", description = said) }
        store().writeCrashSync(said, "fp", mapOf("thread" to "OkHttp https://media.example.org/x"))
        store().list().forEach { file ->
            listOf("media.example.org", "192.0.2.7", "nas").forEach { assertFalse(file.content, it in file.content) }
        }
        offline = false
        reporter().flushPending()
        reporter().reportManual(title = "nas", description = said, context = mapOf("x" to said))
        assertEquals(3, reports.size)
        reports.forEach { report ->
            val all = report.toString()
            listOf("media.example.org", "192.0.2.7", "nas").forEach { assertFalse(all, it in all) }
        }
    }

    @Test
    fun `a report of another server or account is dropped, not sent`() = runBlocking {
        val here = ReportOwner("https://here.example.org/api/", "me")
        listOf(
            here,
            ReportOwner("https://there.example.org/api/", "me"),
            ReportOwner(here.server, "them"),
            ReportOwner(),
        ).forEachIndexed { i, owner ->
            store(owner).writeCrashSync("crash $i", "fp$i", emptyMap())
            Thread.sleep(2)
        }
        reporter(here).flushPending()
        assertEquals(listOf("crash 0", "crash 3"), reports.map { it.description })
        assertEquals(emptyList<String>(), files())
    }

    @Test
    fun `an account that leaves the TV takes its reports with it`() = runBlocking {
        store(ReportOwner("s", "them")).writeCrashSync("theirs", "a", emptyMap())
        Thread.sleep(2)
        store(ReportOwner("s", "me")).writeCrashSync("mine", "b", emptyMap())
        store().forget("them")
        assertTrue("mine" in store().list().single().content)
    }
}
