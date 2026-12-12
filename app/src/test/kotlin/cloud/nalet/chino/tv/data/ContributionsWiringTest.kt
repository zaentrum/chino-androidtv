package cloud.nalet.chino.tv.data

import android.app.Application
import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import cloud.nalet.chino.tv.data.addons.ActionOutcome
import cloud.nalet.chino.tv.data.addons.CONTRIBUTIONS_PATH
import cloud.nalet.chino.tv.data.addons.ContentAction
import cloud.nalet.chino.tv.data.addons.HeaderServer
import cloud.nalet.chino.tv.data.addons.LIST
import cloud.nalet.chino.tv.data.addons.ListKnown
import cloud.nalet.chino.tv.data.addons.Reply
import cloud.nalet.chino.tv.data.addons.contributionListOf
import cloud.nalet.chino.tv.ui.addons.containerAddonReads
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import cloud.nalet.chino.tv.data.auth.Account
import cloud.nalet.chino.tv.data.auth.AccountStore
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * 19.C16: the list of what the server's addons add, as the app's graph
 * builds it (19.8) - asked of the server's own origin with the bearer of the
 * account active and only where the server says features.extensions; one
 * copy kept on this TV, for that server and that account, which goes with
 * the account forgotten and with another server. The container as the app
 * builds it, on a server of the test's.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class ContributionsWiringTest {
    private val ctx = ApplicationProvider.getApplicationContext<Context>()

    @Volatile private var extensions = true

    private val server = HeaderServer { seen ->
        when {
            seen.path == "/api/config" ->
                Reply(200, """{"features":{"feedback":false,"extensions":$extensions}}""")
            seen.path.startsWith(CONTRIBUTIONS_PATH) -> Reply(200, LIST, mapOf("ETag" to "\"v1\""))
            else -> Reply(404)
        }
    }

    private val base = "${server.origin}/api"

    private val accounts = AccountStore(
        ctx.getSharedPreferences("contributions-wiring-accounts", Context.MODE_PRIVATE).also { it.edit().clear().commit() },
    )

    private val store = ServerConfigStore(ctx)

    private fun account(id: String) = Account(
        id = id, displayName = id, email = "", accessToken = "$id-token",
        refreshToken = "refresh", expiresAtEpochMillis = Long.MAX_VALUE, lastUsedAt = 0,
    )

    init {
        runBlocking {
            store.save(ServerConfig(baseUrl = "$base/", issuer = "${server.origin}/realms/test", clientId = "chino-tv"))
            store.saveContributions(null)
            accounts.addOrUpdate(account("other"))
            accounts.addOrUpdate(account("viewer"), setActive = true)
        }
    }

    @After
    fun stop() = server.stop()

    private fun waitFor(what: String, done: () -> Boolean) {
        val end = System.nanoTime() + 10_000_000_000
        while (!done()) {
            check(System.nanoTime() < end) { "$what: not done in 10 s" }
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
    }

    private val listAsked get() = server.seen.filter { it.path.startsWith(CONTRIBUTIONS_PATH) }

    @Test
    fun theListIsAskedOfTheServerWithTheActiveAccountsBearerAndKeptForBoth() {
        val c = AppContainer(ctx, accounts)
        runBlocking { c.contributions.read() }
        val asked = listAsked.single()
        assertEquals("$CONTRIBUTIONS_PATH?schema=1", asked.path)
        assertEquals("Bearer viewer-token", asked.headers["authorization"])
        assertEquals(ListKnown.Answered, c.contributions.view.value.known)
        assertEquals(6, c.contributions.view.value.contributions.size)
        val kept = store.contributionsBlocking()
        assertNotNull("a copy kept", kept)
        kept!!
        assertEquals("viewer", kept.accountId)
        assertEquals("\"v1\"", kept.tag)

        // The next start draws it at once from the copy, and asks whether
        // it changed.
        val next = AppContainer(ctx, accounts)
        assertEquals(6, next.contributions.viewNow().contributions.size)
        runBlocking { next.contributions.read() }
        assertEquals("\"v1\"", listAsked.last().headers["if-none-match"])
    }

    @Test
    fun aContentIsReadForTheAccountActiveAloneAndWithItsBearer() {
        val c = AppContainer(ctx, accounts)
        val reads = containerAddonReads(c) { "viewer" }
        assertEquals(server.origin, reads.origin)
        val find = contributionListOf(Json.parseToJsonElement(LIST))!!.contributions.first { it.key == "find" }
        // Another account than the one active: nothing is asked.
        assertNull(runBlocking { reads.read("other", find, mapOf("words" to "el")) })
        assertTrue(server.seen.toString(), listAsked.isEmpty())
        assertNotNull(runBlocking { reads.read("viewer", find, mapOf("words" to "el")) })
        val asked = listAsked.single()
        assertEquals("$CONTRIBUTIONS_PATH/sample/find?words=el", asked.path)
        assertEquals("Bearer viewer-token", asked.headers["authorization"])
    }

    @Test
    fun anActionIsSentForTheAccountActiveAloneAndWithItsBearer() {
        val c = AppContainer(ctx, accounts)
        val reads = containerAddonReads(c) { "viewer" }
        val find = contributionListOf(Json.parseToJsonElement(LIST))!!.contributions.first { it.key == "find" }
        val keep = ContentAction("keep", "keep", mapOf("item" to JsonPrimitive("el")), danger = false, confirm = "")
        // Another account than the one active: nothing is sent.
        assertEquals(ActionOutcome.Dropped, runBlocking { reads.act("other", find, keep) })
        assertTrue(server.seen.toString(), listAsked.isEmpty())
        assertEquals(ActionOutcome.Done(""), runBlocking { reads.act("viewer", find, keep) })
        val sent = listAsked.single()
        assertEquals("POST", sent.method)
        assertEquals("$CONTRIBUTIONS_PATH/sample/find/actions/keep", sent.path)
        assertEquals("Bearer viewer-token", sent.headers["authorization"])
        assertEquals("""{"item":"el"}""", sent.body)
    }

    @Test
    fun aServerThatDoesntSayExtensionsIsAskedNothing() {
        extensions = false
        val c = AppContainer(ctx, accounts)
        runBlocking { c.contributions.read() }
        assertTrue(server.seen.toString(), listAsked.isEmpty())
        assertEquals(ListKnown.Off, c.contributions.view.value.known)
        assertTrue(c.contributions.view.value.contributions.isEmpty())
    }

    @Test
    fun anAccountForgottenTakesItsCopyWithItAndLeavesAnothersAlone() {
        runBlocking { store.saveContributions(KeptContributions("$base/", "viewer", "\"v1\"", LIST)) }
        val c = AppContainer(ctx, accounts)
        c.forgetAccount("other")
        Thread.sleep(200)
        assertEquals("viewer", store.contributionsBlocking()?.accountId)
        c.forgetAccount("viewer")
        waitFor("the copy dropped") { store.contributionsBlocking() == null }

        // And where the store holds it in this process.
        val held = AppContainer(ctx, accounts)
        runBlocking { held.contributions.read() }
        assertEquals("viewer", store.contributionsBlocking()?.accountId)
        held.forgetAccount("viewer")
        waitFor("the held copy dropped") { store.contributionsBlocking() == null }
    }

    @Test
    fun aPageGoneAsksTheListAgainBeyondThePageAndAServerThatIsDownBreaksNothing() {
        val c = AppContainer(ctx, accounts)
        val reads = containerAddonReads(c) { "viewer" }
        reads.askListAgain()
        waitFor("the list asked again") { listAsked.size == 1 && c.contributions.view.value.known == ListKnown.Answered }

        // The server gone, asking again finds it can't be reached and
        // nothing more.
        server.stop()
        reads.askListAgain()
        waitFor("the server found down") { c.contributions.view.value.known == ListKnown.Unreachable }
        assertTrue("no contribution shows while it can't be reached", c.contributions.view.value.contributions.isEmpty())
        assertNotNull("the copy kept for the next answer", store.contributionsBlocking())
    }

    @Test
    fun anotherServerTakesTheCopyWithItAndTheSameKeepsIt() {
        runBlocking { store.saveContributions(KeptContributions("$base/", "viewer", "\"v1\"", LIST)) }
        runBlocking { store.save(ServerConfig(baseUrl = "$base/", issuer = "${server.origin}/realms/other", clientId = "chino-tv")) }
        assertEquals("viewer", store.contributionsBlocking()?.accountId)
        runBlocking { store.save(ServerConfig(baseUrl = "http://127.0.0.1:9/api/", issuer = "http://127.0.0.1:9/realms/test", clientId = "chino-tv")) }
        assertNull(store.contributionsBlocking())

        runBlocking { store.saveContributions(KeptContributions("$base/", "viewer", "\"v1\"", LIST)) }
        runBlocking { store.clear() }
        assertNull(store.contributionsBlocking())
    }
}
