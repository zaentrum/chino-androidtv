package cloud.nalet.chino.tv.data.addons

import cloud.nalet.chino.tv.data.api.AccountBearers
import cloud.nalet.chino.tv.data.api.RequestAccount
import cloud.nalet.chino.tv.data.serverOrigin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * 19.C16: the TV's calls to portal-api's contribution routes - on the
 * connected server's own origin, with the bearer of the account each is
 * asked for and the person's languages, a 401 renewed once, never following
 * a redirect, and nothing that goes wrong on the way reaching OkHttp's
 * threads - on a server the test plays.
 */
class ContributionsHttpTest {
    private val servers = mutableListOf<HeaderServer>()

    @After
    fun stop() = servers.forEach(HeaderServer::stop)

    private fun server(answer: (Seen) -> Reply): HeaderServer = HeaderServer(answer).also { servers += it }

    /** Accounts "a" and "b", each with its own bearer, renewed to
     *  "<id>-renewed"; noted: who was renewed, refused after it, deleted. */
    private open inner class Bearers : AccountBearers {
        val renewed = CopyOnWriteArrayList<String>()
        val refused = CopyOnWriteArrayList<String>()
        val deleted = CopyOnWriteArrayList<String>()
        override fun tokenOf(accountId: String): String? = "$accountId-bearer"
        override fun forceRefreshOf(accountId: String): String? {
            renewed += accountId
            return "$accountId-renewed"
        }
        override fun refusedAfterRefresh(accountId: String) {
            refused += accountId
        }
        override fun deleted(accountId: String) {
            this.deleted += accountId
        }
    }

    private val clients = CopyOnWriteArrayList<OkHttpClient>()

    private fun http(
        server: HeaderServer,
        bearers: AccountBearers = Bearers(),
        apiBaseUrl: String = server.origin + "/api",
    ): ContributionsHttp = ContributionsHttp(
        apiBaseUrl,
        { origin -> contributionsClient(bearers, origin).also { clients += it } },
    ) { "de-CH,de;q=0.9,en;q=0.8" }

    /** What reached the threads' own handler while [block] ran and its
     *  calls ended. */
    private fun escaped(block: () -> Unit): List<Throwable> {
        val caught = CopyOnWriteArrayList<Throwable>()
        val before = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, e -> caught += e }
        try {
            block()
            val until = System.currentTimeMillis() + 2_000
            while (clients.any { it.dispatcher.runningCallsCount() > 0 } && System.currentTimeMillis() < until) {
                Thread.sleep(10)
            }
            Thread.sleep(50)
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(before)
        }
        return caught
    }

    private inline fun <reified T : Throwable> assertThrows(what: String, block: () -> Unit): T {
        try {
            block()
        } catch (e: Throwable) {
            if (e is T) return e
            throw AssertionError("$what: threw ${e::class.simpleName}, not ${T::class.simpleName}", e)
        }
        fail("$what: threw nothing")
        throw IllegalStateException()
    }

    @Test
    fun theListIsAskedOfTheServersOwnOriginWithTheAccountsBearerAndTheLanguages() = runBlocking {
        val server = server { Reply(200, LIST, mapOf("ETag" to LIST_ETAG)) }
        val answer = http(server).list("b", tag = null)
        val seen = server.seen.single()
        assertEquals("GET", seen.method)
        assertEquals("/api/portal/contributions/chino?schema=1", seen.path)
        assertEquals("the bearer of the account asked for", "Bearer b-bearer", seen.headers["authorization"])
        assertEquals("application/json", seen.headers["accept"])
        assertEquals("de-CH,de;q=0.9,en;q=0.8", seen.headers["accept-language"])
        assertNull(seen.headers["if-none-match"])
        assertEquals(200, answer.status)
        assertEquals(LIST_ETAG, answer.tag)
        assertEquals(6, contributionListOf(answer.body)!!.contributions.size)
    }

    @Test
    fun aKeptCopysTagAsksWhetherTheListChanged() = runBlocking {
        val server = server { Reply(304, "") }
        val answer = http(server).list("a", tag = LIST_ETAG)
        assertEquals(LIST_ETAG, server.seen.single().headers["if-none-match"])
        assertEquals(ListAnswer(304), answer)
    }

    @Test
    fun aRefusalOrAnUnreadableListIsAnAnswerAndNoList() = runBlocking {
        for (status in listOf(404, 502, 403)) {
            assertEquals(ListAnswer(status), http(server { Reply(status) }).list("a", null))
        }
        assertEquals(ListAnswer(0), http(server { Reply(200, "<html>") }).list("a", null))
        assertEquals(ListAnswer(0), http(server { Reply(200, "[1]") }).list("a", null))
    }

    @Test
    fun noLanguagesSendNoneAndLanguagesThatThrowSendNone() = runBlocking {
        val server = server { Reply(200, LIST) }
        ContributionsHttp(server.origin + "/api", { contributionsClient(Bearers(), it) }) { "" }.list("a", null)
        ContributionsHttp(server.origin + "/api", { contributionsClient(Bearers(), it) }) { error("no locale") }.list("a", null)
        assertEquals(2, server.seen.size)
        assertTrue(server.seen.none { "accept-language" in it.headers })
    }

    @Test
    fun aRedirectIsAnAnswerAndIsNotFollowed() = runBlocking {
        val elsewhere = server { Reply(200, LIST) }
        val server = server { Reply(302, "", mapOf("Location" to elsewhere.origin + "/collect")) }
        assertEquals(ListAnswer(302), http(server).list("a", null))

        val moved = server { Reply(307, "", mapOf("Location" to elsewhere.origin + "/collect")) }
        val content = http(moved).content(contentPath(FIND, mapOf("words" to "el")), "a")
        assertEquals(ContentAnswer(307, null), content)
        assertEquals(1, server.seen.size)
        assertEquals(1, moved.seen.size)
        assertTrue("the bearer went nowhere else", elsewhere.seen.isEmpty())
    }

    @Test
    fun aContentIsAskedAtItsPathWithTheValuesAsTheyWereEncoded() = runBlocking {
        val path = contentPath(FIND, mapOf("words" to "tears of stéel&x=1/..?#"))
        val server = server { Reply(200, FIND_EL) }
        val answer = http(server).content(path, "a")
        val seen = server.seen.single()
        assertEquals(
            "/api/portal/contributions/chino/sample/find?words=tears+of+st%C3%A9el%26x%3D1%2F..%3F%23",
            seen.path,
        )
        assertEquals("Bearer a-bearer", seen.headers["authorization"])
        assertTrue(contentOf(answer.body, FIND) is ContributionContent.Cards)
        assertEquals(ContentAnswer(404, null), http(server { Reply(404) }).content(path, "a"))
        assertEquals(ContentAnswer(200, null), http(server { Reply(200, "nothing") }).content(path, "a"))
    }

    @Test
    fun anActionIsPostedAtItsRouteWithItsValuesTheAccountsBearerAndTheLanguages() = runBlocking {
        val server = server { Reply(200, """{"done":{"toast":"Kept Pioneer One"}}""") }
        val action = ContentAction("let-go", "let go", mapOf("id" to kotlinx.serialization.json.JsonPrimitive(8)), danger = false, confirm = "")
        val answer = http(server).action(actionPath(FIND, action.key), actionBody(action), "b")
        val seen = server.seen.single()
        assertEquals("POST", seen.method)
        assertEquals("/api/portal/contributions/chino/sample/find/actions/let-go", seen.path)
        assertEquals("Bearer b-bearer", seen.headers["authorization"])
        assertTrue(seen.headers["content-type"].orEmpty().startsWith("application/json"))
        assertEquals("de-CH,de;q=0.9,en;q=0.8", seen.headers["accept-language"])
        assertEquals("""{"id":8}""", seen.body)
        assertEquals(ActionOutcome.Done("Kept Pioneer One"), outcomeOf(answer.status, answer.body))
        // Taken without a body to read: taken, without a toast.
        assertEquals(ContentAnswer(204, null), http(server { Reply(204, "") }).action(actionPath(FIND, "let-go"), "{}", "a"))
        assertEquals(ContentAnswer(200, null), http(server { Reply(200, "kept") }).action(actionPath(FIND, "let-go"), "{}", "a"))
        // A refusal is an answer, its body unread.
        assertEquals(ContentAnswer(409, null), http(server { Reply(409, """{"done":{"toast":"x"}}""") }).action(actionPath(FIND, "let-go"), "{}", "a"))
    }

    @Test
    fun anActionRefused401IsRenewedOnceAndSentAgainWithItsValuesAndARedirectIsNotFollowed() = runBlocking {
        val server = server { seen -> if (seen.headers["authorization"] == "Bearer a-renewed") Reply(200, "{}") else Reply(401) }
        val bearers = Bearers()
        val answer = http(server, bearers).action(actionPath(FIND, "let-go"), """{"id":8}""", "a")
        assertEquals(200, answer.status)
        assertEquals(listOf("a"), bearers.renewed)
        assertEquals(listOf("""{"id":8}""", """{"id":8}"""), server.seen.map { it.body })

        val elsewhere = server { Reply(200, "{}") }
        val moved = server { Reply(307, "", mapOf("Location" to elsewhere.origin + "/collect")) }
        assertEquals(ContentAnswer(307, null), http(moved).action(actionPath(FIND, "let-go"), "{}", "a"))
        assertTrue("the bearer and the values went nowhere else", elsewhere.seen.isEmpty())
    }

    @Test
    fun aRefused401IsRenewedOnceAndSentAgainWithTheFreshBearer() = runBlocking {
        val server = server { seen -> if (seen.headers["authorization"] == "Bearer a-renewed") Reply(200, LIST) else Reply(401) }
        val bearers = Bearers()
        val answer = http(server, bearers).list("a", null)
        assertEquals(200, answer.status)
        assertEquals(listOf("a"), bearers.renewed)
        assertEquals(listOf("Bearer a-bearer", "Bearer a-renewed"), server.seen.map { it.headers["authorization"] })
    }

    @Test
    fun refusedAgainTheReadFailsAndNobodyIsSentToSignIn() = runBlocking {
        val server = server { Reply(401) }
        val bearers = Bearers()
        assertEquals(ListAnswer(401), http(server, bearers).list("a", null))
        assertEquals("asked twice, once renewed", 2, server.seen.size)
        assertEquals(listOf("a"), bearers.renewed)
        assertTrue("portal-api isn't chino-api: no sign-in lapses", bearers.refused.isEmpty())

        val gone = server { Reply(401, """{"error":"account_deleted"}""") }
        assertEquals(ListAnswer(401), http(gone, bearers).list("a", null))
        assertEquals("a deleted account isn't renewed", 1, gone.seen.size)
        assertTrue("nor is it taken from the TV by an addon's route", bearers.deleted.isEmpty())
    }

    @Test
    fun aRenewalNobodyAnswersFailsTheReadAndNeverTheApp() {
        val server = server { Reply(401) }
        val down = object : Bearers() {
            override fun forceRefreshOf(accountId: String): String? = throw IOException("the sign-in service gave no answer")
        }
        val escaped = escaped {
            runBlocking {
                assertThrows<IOException>("the list") { http(server, down).list("a", null) }
                val read = readContent({ true }, { http(server, down).content(it, "a") }, FIND, mapOf("words" to "el"))
                assertEquals(ContentRead.Failed(null), read)
            }
        }
        assertEquals(emptyList<Throwable>(), escaped)
    }

    @Test
    fun whateverThrowsOnTheWayIsACallThatFailedAndNeverReachesOkHttpsThreads() {
        val server = server { Reply(401) }
        val broken = listOf(
            object : Bearers() {
                override fun tokenOf(accountId: String): String? = error("the keystore is gone")
            },
            object : Bearers() {
                override fun forceRefreshOf(accountId: String): String? = throw IllegalStateException("no key")
            },
            object : Bearers() {
                override fun tokenOf(accountId: String): String? = null
            },
        )
        val escaped = escaped {
            runBlocking {
                for (bearers in broken) {
                    assertThrows<IOException>("the list") { http(server, bearers).list("a", null) }
                    assertThrows<IOException>("a content") { http(server, bearers).content(contentPath(FIND, emptyMap()), "a") }
                }
            }
        }
        assertEquals(emptyList<Throwable>(), escaped)
        assertTrue("a signed-out account sends nothing", server.seen.none { it.headers["authorization"] == null })
    }

    @Test
    fun aReadThatIsStoppedStopsItsCall() {
        val release = CountDownLatch(1)
        val server = server {
            release.await(5, TimeUnit.SECONDS)
            Reply(200, LIST)
        }
        val http = http(server)
        try {
            runBlocking {
                val read = launch(Dispatchers.IO) { runCatching { http.list("a", null) } }
                while (server.seen.isEmpty()) delay(10)
                read.cancelAndJoin()
            }
            val until = System.currentTimeMillis() + 1_000
            while (clients.single().dispatcher.runningCallsCount() > 0 && System.currentTimeMillis() < until) Thread.sleep(10)
            assertEquals("the call stopped with the read", 0, clients.single().dispatcher.runningCallsCount())
        } finally {
            release.countDown()
        }
    }

    @Test
    fun theBearerGoesToNoOtherRoute() = runBlocking {
        val server = server { Reply(200, LIST) }
        val http = http(server)
        for (path in listOf(
            "/api/v1/me",
            "https://elsewhere.example.net/api/portal/contributions/chino",
            "//elsewhere.example.net/api/portal/contributions/chino",
            "/api/portal/contributions/chinox",
            "/api/portal/contributions/chino/../../v1/me",
            "/api/portal/contributions/chino/sample/%2e%2e/x",
            "/api/portal/contributions/chino//elsewhere",
            "/api/portal/contributions/chino/sample/find#x",
            "/api/portal/contributions/chino/sample/find?words=a b",
            "/api/portal/contributions/chino/sample/find?words=@elsewhere.example.net/",
        )) {
            assertFalse(path, isContributionRoute(path))
            assertThrows<IllegalArgumentException>(path) { http.content(path, "a") }
        }
        assertTrue(server.seen.isEmpty())
        for (path in listOf(
            "/api/portal/contributions/chino",
            "/api/portal/contributions/chino?schema=1",
            "/api/portal/contributions/chino/sample/kept",
            "/api/portal/contributions/chino/sample/pictures/s1.rGSDVUfQt2TM_M8NmNmZ",
            "/api/portal/contributions/chino/sample/find?words=tears+of+st%C3%A9el",
        )) {
            assertTrue(path, isContributionRoute(path))
        }
    }

    @Test
    fun theClientItselfSendsNothingButAContributionRouteOfItsOriginUnderAnAccount() {
        val server = server { Reply(200, LIST) }
        val elsewhere = server { Reply(200, LIST) }
        val origin: HttpUrl = serverOrigin(server.origin + "/api")!!
        val client = contributionsClient(Bearers(), origin)
        fun send(url: String, account: String? = "a") {
            val request = Request.Builder().url(url).apply {
                if (account != null) tag(RequestAccount::class.java, RequestAccount(account))
            }.build()
            client.newCall(request).execute().close()
        }
        val route = server.origin + "$CONTRIBUTIONS_PATH?schema=1"
        assertThrows<IOException>("no account") { send(route, account = null) }
        assertThrows<IOException>("another route") { send(server.origin + "/api/v1/me") }
        assertThrows<IOException>("another origin") { send(elsewhere.origin + "$CONTRIBUTIONS_PATH?schema=1") }
        assertThrows<IOException>("credentials") { send(route.replace("http://", "http://user:pass@")) }
        assertTrue(server.seen.isEmpty())
        assertTrue(elsewhere.seen.isEmpty())
        send(route)
        assertEquals(1, server.seen.size)

        assertTrue(onContributionRoute(route.toHttpUrl(), origin))
        assertFalse("another scheme", onContributionRoute(route.replace("http://", "https://").toHttpUrl(), origin))
        assertFalse("a fragment", onContributionRoute("$route#x".toHttpUrl(), origin))
    }

    @Test
    fun anAddressThatIsNoServerAsksNothing() = runBlocking {
        assertEquals("https://media.example.org/", serverOrigin("https://media.example.org/api").toString())
        assertNull(serverOrigin("media.example.org"))
        assertNull(serverOrigin(""))
        val server = server { Reply(200, LIST) }
        assertThrows<IOException>("no server") { http(server, apiBaseUrl = "").list("a", null) }
        assertThrows<IOException>("no server") { http(server, apiBaseUrl = "").content(contentPath(FIND, emptyMap()), "a") }
        assertTrue(server.seen.isEmpty())
        assertTrue("a TV without a server builds no client", clients.isEmpty())
    }

    private companion object {
        val FIND = contributionListOf(Json.parseToJsonElement(LIST))!!.contributions.first { it.key == "find" }
    }
}
