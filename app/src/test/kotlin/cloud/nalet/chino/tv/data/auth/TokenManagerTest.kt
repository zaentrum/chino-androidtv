package cloud.nalet.chino.tv.data.auth

import android.content.Context
import android.content.SharedPreferences
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import cloud.nalet.chino.tv.data.api.AccountSignedOutException
import cloud.nalet.chino.tv.data.api.ChinoApi
import cloud.nalet.chino.tv.data.api.LoadFailure
import cloud.nalet.chino.tv.data.api.RequestAccount
import cloud.nalet.chino.tv.data.api.RetrofitFactory
import cloud.nalet.chino.tv.data.api.TelemetryBatch
import cloud.nalet.chino.tv.data.api.loadFailureOf
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URLDecoder
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread
import kotlin.time.Duration.Companion.hours
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/**
 * The bearer of the account a request was made under (change P.C16 of the
 * specification): the token manager over the account store, with the token
 * endpoint of an identity provider on the loopback. A token is renewed for the
 * account asked for, with its own refresh token, whoever is active; an account
 * no longer on the device has none and nothing is asked; a sign-in that
 * lapsed is said only where it is the active account's. And a renewal the
 * provider gives no answer to (issue 18) lets no exception out and is no
 * lapse: the account stays signed in, and a later call renews. A server
 * error of the provider is no answer either (issue 22), nor is a 401 that
 * says nothing of the grant (issue 92): only its refusal of the grant -
 * `invalid_grant`, with a 400 or a 401 - is a lapse.
 */
@RunWith(RobolectricTestRunner::class)
class TokenManagerTest {
    /** An identity provider's token endpoint at /token, renewing the refresh
     *  tokens it is not told to refuse, and a chino-api under /api/ that
     *  answers 204 - 401 to the bearers in [apiRefuses] - and keeps each
     *  request's path and bearer. */
    private class Provider(private val refused: Set<String>, private val apiRefuses: Set<String> = emptySet()) {
        /** The refresh token of each renewal asked for. */
        val renewals = CopyOnWriteArrayList<String>()
        val apiSeen = CopyOnWriteArrayList<String>()

        /** The token endpoint takes a request and closes the connection
         *  without a word. */
        @Volatile var silent = false

        /** The token endpoint answers 200 with a page that is no token
         *  response, as something between the TV and the provider may. */
        @Volatile var answersAPage = false

        /** What the token endpoint answers, whatever it is asked: a status
         *  line and a body; null: it renews, or refuses the [refused]. */
        @Volatile var answers: Pair<String, String>? = null

        /** Run as a renewal has arrived, before it is answered: what happens
         *  on the TV while a renewal is under way. */
        @Volatile var underWay: () -> Unit = {}

        /** Run as a request to chino-api has arrived, before it is answered. */
        @Volatile var apiUnderWay: () -> Unit = {}
        private val socket = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        private val thread = thread(isDaemon = true) {
            while (!socket.isClosed) {
                val conn = runCatching { socket.accept() }.getOrNull() ?: break
                conn.use { c ->
                    val reader = BufferedReader(InputStreamReader(c.getInputStream()))
                    val path = (reader.readLine() ?: return@use).split(' ')[1]
                    var bearer = "-"
                    var length = 0
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                        if (line.startsWith("Authorization:", ignoreCase = true)) {
                            bearer = line.substringAfter(':').trim().removePrefix("Bearer ")
                        }
                        if (line.startsWith("Content-Length:", ignoreCase = true)) {
                            length = line.substringAfter(':').trim().toInt()
                        }
                    }
                    val form = CharArray(length).also { var read = 0; while (read < length) read += reader.read(it, read, length - read) }
                    if (path == "/token") underWay()
                    if (path == "/token" && silent) return@use
                    val answer = answers
                    val (status, body) = if (path == "/token" && answersAPage) {
                        "200 OK" to "<html>sign in to this network</html>"
                    } else if (path == "/token" && answer != null) {
                        answer
                    } else if (path == "/token") {
                        val rt = String(form).split('&')
                            .map { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), "UTF-8") }
                            .first { it.first == "refresh_token" }.second
                        renewals += rt
                        if (rt in refused) {
                            "400 Bad Request" to """{"error":"invalid_grant"}"""
                        } else {
                            "200 OK" to """{"access_token":"renewed-by-$rt","expires_in":300}"""
                        }
                    } else {
                        apiSeen += "$path $bearer"
                        apiUnderWay()
                        if (bearer in apiRefuses) "401 Unauthorized" to "{}" else "204 No Content" to ""
                    }
                    c.getOutputStream().apply {
                        write(
                            ("HTTP/1.1 $status\r\nContent-Type: application/json\r\n" +
                                "Content-Length: ${body.toByteArray().size}\r\nConnection: close\r\n\r\n$body").toByteArray(),
                        )
                        flush()
                    }
                }
            }
        }
        val base = "http://127.0.0.1:${socket.localPort}"

        fun stop() = socket.close()
    }

    private val prefs = ApplicationProvider.getApplicationContext<Context>()
        .getSharedPreferences("token-manager-test", Context.MODE_PRIVATE)
        .also { it.edit().clear().commit() }
    private val store = AccountStore(prefs)

    private var provider = Provider(refused = emptySet())
    private val lapses = CopyOnWriteArrayList<String>()

    private fun oidc(tokenEndpoint: String = "${provider.base}/token") = OidcDeviceClient(
        deviceAuthEndpoint = "${provider.base}/device",
        tokenEndpoint = tokenEndpoint,
        userinfoEndpoint = "${provider.base}/userinfo",
        clientId = "tv",
        // A call here comes long after the one before: no pause between
        // renewals (RenewalPausesTest) runs any more.
        pauses = RenewalPauses(object : TimeSource {
            override fun markNow(): TimeMark = object : TimeMark {
                override fun elapsedNow() = 1.hours
            }
        }),
    )

    private fun manager(oidc: OidcDeviceClient = oidc()) = TokenManager(store, oidc, onLapsed = { lapses += it })

    @After
    fun stop() = provider.stop()

    /** [id] signed in on the device: its token runs out at [expiresAt]. */
    private fun signedIn(id: String, expiresAt: Long = Long.MAX_VALUE, refreshToken: String? = "refresh-of-$id") =
        runBlocking {
            store.addOrUpdate(
                Account(
                    id = id, displayName = id, email = "", accessToken = "access-of-$id", refreshToken = refreshToken,
                    expiresAtEpochMillis = expiresAt, lastUsedAt = 0,
                ),
            )
        }

    private fun choose(id: String) = runBlocking { store.setActive(id) }

    /** The parent's token has run out, the child is active. */
    private fun parentRunOut(refreshToken: String? = "refresh-of-parent") {
        signedIn("parent", expiresAt = 0, refreshToken = refreshToken)
        signedIn("child")
        choose("child")
    }

    @Test
    fun `P_C16 a token run out is renewed for the account asked for, with its own refresh token, while another is active`() {
        parentRunOut()
        val manager = manager()
        assertEquals("renewed-by-refresh-of-parent", manager.tokenOf("parent"))
        assertEquals(listOf("refresh-of-parent"), provider.renewals.toList())
        assertEquals("renewed-by-refresh-of-parent", store.accountBlocking("parent")?.accessToken)
        assertEquals("access-of-child", store.accountBlocking("child")?.accessToken)
        // Renewed now: given as it is, nothing more asked.
        assertEquals("renewed-by-refresh-of-parent", manager.tokenOf("parent"))
        assertEquals("access-of-child", manager.tokenOf("child"))
        assertEquals(1, provider.renewals.size)
        assertEquals(emptyList<String>(), lapses.toList())
    }

    @Test
    fun `P_C16 after a 401 the account's own token is renewed, though it has not run out`() {
        signedIn("parent")
        signedIn("child")
        choose("child")
        assertEquals("renewed-by-refresh-of-parent", manager().forceRefreshOf("parent"))
        assertEquals(listOf("refresh-of-parent"), provider.renewals.toList())
        assertEquals("access-of-child", store.accountBlocking("child")?.accessToken)
    }

    @Test
    fun `P_C16 an account removed from the device has no token, nothing is asked and no lapse is said`() {
        signedIn("child")
        choose("child")
        val manager = manager()
        assertNull(manager.tokenOf("removed"))
        assertNull(manager.forceRefreshOf("removed"))
        assertEquals(emptyList<String>(), provider.renewals.toList())
        assertEquals(emptyList<String>(), lapses.toList())
    }

    @Test
    fun `P_C16 a renewal the provider refuses is a lapse only where the account is the active one`() {
        provider.stop()
        provider = Provider(refused = setOf("refresh-of-parent"))
        parentRunOut()
        val manager = manager()
        assertNull(manager.tokenOf("parent"))
        assertNull(manager.forceRefreshOf("parent"))
        manager.refusedAfterRefresh("parent")
        assertEquals(2, provider.renewals.size)
        assertEquals(emptyList<String>(), lapses.toList())

        choose("parent")
        assertNull(manager.tokenOf("parent"))
        assertEquals(listOf("parent"), lapses.toList())
        assertNull(manager.forceRefreshOf("parent"))
        manager.refusedAfterRefresh("parent")
        assertEquals(listOf("parent", "parent", "parent"), lapses.toList())
    }

    @Test
    fun `no refresh token is a lapse only where the account is the active one, and nothing is asked`() {
        parentRunOut(refreshToken = null)
        val manager = manager()
        assertNull(manager.tokenOf("parent"))
        assertEquals(emptyList<String>(), lapses.toList())
        choose("parent")
        assertNull(manager.tokenOf("parent"))
        assertEquals(listOf("parent"), lapses.toList())
        assertEquals(emptyList<String>(), provider.renewals.toList())
    }

    @Test
    fun `P_C16 through the client the app builds, a like made as the parent goes out with the parent's renewed token while the child is active`() {
        parentRunOut()
        val manager = manager()
        val api = RetrofitFactory.create(
            baseUrl = "${provider.base}/api/",
            tokenProvider = manager::validAccessTokenBlocking,
            forceRefresh = manager::forceRefreshBlocking,
            accounts = manager,
        ).create(ChinoApi::class.java)
        runBlocking {
            api.addLike("title-1", RequestAccount("parent"))
            api.postTelemetry(TelemetryBatch(sessionId = "session-1", events = emptyList()))
        }
        assertEquals(
            listOf("/api/v1/me/likes/title-1 renewed-by-refresh-of-parent", "/api/v1/play/events access-of-child"),
            provider.apiSeen.toList(),
        )
    }

    /** The parent is active, and its token has run out. */
    private fun activeParentRunOut() {
        signedIn("parent", expiresAt = 0)
        choose("parent")
    }

    /** The parent as the device holds it: signed in, with the tokens it had. */
    private fun assertParentSignedInAsBefore() {
        assertEquals(emptyList<String>(), lapses.toList())
        assertEquals("access-of-parent", store.accountBlocking("parent")?.accessToken)
        assertEquals("refresh-of-parent", store.accountBlocking("parent")?.refreshToken)
        assertEquals("parent", store.snapshotBlocking().activeAccount?.id)
    }

    @Test
    fun `issue 18 a renewal against a host that does not resolve lets no exception out, the account stays signed in, and a later call renews`() {
        activeParentRunOut()
        // The top-level domain "invalid" is reserved: no name under it resolves.
        val cutOff = oidc(tokenEndpoint = "http://provider.invalid/token")
        assertTrue(runBlocking { cutOff.refresh("refresh-of-parent") } is Renewal.NoAnswer)
        // Asked for a token, the manager gives the one the account has.
        val manager = manager(cutOff)
        assertEquals("access-of-parent", manager.validAccessTokenBlocking())
        assertEquals("access-of-parent", manager.tokenOf("parent"))
        assertParentSignedInAsBefore()
        // The provider reached again: the next call renews.
        assertEquals("renewed-by-refresh-of-parent", manager().validAccessTokenBlocking())
        assertEquals("renewed-by-refresh-of-parent", store.accountBlocking("parent")?.accessToken)
        assertEquals(emptyList<String>(), lapses.toList())
    }

    @Test
    fun `issue 18 a provider that takes the request and says nothing is no answer, and the same token manager renews once it answers`() {
        activeParentRunOut()
        val manager = manager()
        provider.silent = true
        assertEquals("access-of-parent", manager.validAccessTokenBlocking())
        assertEquals("access-of-parent", manager.tokenOf("parent"))
        assertParentSignedInAsBefore()
        provider.silent = false
        assertEquals("renewed-by-refresh-of-parent", manager.tokenOf("parent"))
        assertEquals(listOf("refresh-of-parent"), provider.renewals.toList())
        assertEquals(emptyList<String>(), lapses.toList())
    }

    @Test
    fun `issue 18 a success that is no token response is no answer either, and nobody is signed out for it`() {
        activeParentRunOut()
        val manager = manager()
        provider.answersAPage = true
        assertTrue(runBlocking { oidc().refresh("refresh-of-parent") } is Renewal.NoAnswer)
        assertEquals("access-of-parent", manager.validAccessTokenBlocking())
        assertEquals("access-of-parent", manager.tokenOf("parent"))
        assertParentSignedInAsBefore()
        provider.answersAPage = false
        assertEquals("renewed-by-refresh-of-parent", manager.validAccessTokenBlocking())
    }

    @Test
    fun `issue 18 after a 401 a renewal without an answer ends the request as one that did not reach the server, and is no lapse`() {
        provider.stop()
        provider = Provider(refused = emptySet(), apiRefuses = setOf("access-of-parent"))
        // The token has not run out by the clock, and chino-api refuses it.
        signedIn("parent")
        choose("parent")
        val manager = manager()
        val api = RetrofitFactory.create(
            baseUrl = "${provider.base}/api/",
            tokenProvider = manager::validAccessTokenBlocking,
            forceRefresh = manager::forceRefreshBlocking,
            accounts = manager,
        ).create(ChinoApi::class.java)
        val events = TelemetryBatch(sessionId = "session-1", events = emptyList())
        provider.silent = true
        // What the screen says of it: "Can't reach the server.", not "you're signed out".
        val asActive = runCatching { runBlocking { api.postTelemetry(events) } }.exceptionOrNull()
        assertEquals(LoadFailure.Kind.Connection, asActive?.let(::loadFailureOf)?.kind)
        val underParent = runCatching { runBlocking { api.addLike("title-1", RequestAccount("parent")) } }.exceptionOrNull()
        assertEquals(LoadFailure.Kind.Connection, underParent?.let(::loadFailureOf)?.kind)
        assertParentSignedInAsBefore()
        // The provider answers again: the same request is mended.
        provider.silent = false
        runBlocking { api.postTelemetry(events) }
        assertEquals("/api/v1/play/events renewed-by-refresh-of-parent", provider.apiSeen.last())
        assertEquals(emptyList<String>(), lapses.toList())
    }

    @Test
    fun `issue 18 a renewal the provider refuses still lapses, the active account's after its 401`() {
        provider.stop()
        provider = Provider(refused = setOf("refresh-of-parent"))
        activeParentRunOut()
        val manager = manager()
        assertTrue(runBlocking { oidc().refresh("refresh-of-parent") } is Renewal.Refused)
        // No token for the request, and the 401 that follows says the lapse.
        assertNull(manager.validAccessTokenBlocking())
        assertEquals(emptyList<String>(), lapses.toList())
        assertNull(manager.forceRefreshBlocking())
        assertEquals(listOf("parent"), lapses.toList())
    }

    /** A gateway's page, as one in front of a provider that restarts answers. */
    private val gatewayPage = "<html><body>The service is unavailable.</body></html>"

    @Test
    fun `issue 22 a 503 from the token endpoint leaves the account signed in, and a later renewal that succeeds is kept`() {
        activeParentRunOut()
        val manager = manager()
        provider.answers = "503 Service Unavailable" to gatewayPage
        assertTrue(runBlocking { oidc().refresh("refresh-of-parent") } is Renewal.NoAnswer)
        // Asked for a token, the manager gives the one the account has.
        assertEquals("access-of-parent", manager.validAccessTokenBlocking())
        assertEquals("access-of-parent", manager.tokenOf("parent"))
        // After a 401 nothing mends the request, and it is no lapse either:
        // it ends as one that did not reach the server.
        assertTrue(runCatching { manager.forceRefreshBlocking() }.exceptionOrNull() is java.io.IOException)
        assertTrue(runCatching { manager.forceRefreshOf("parent") }.exceptionOrNull() is java.io.IOException)
        assertParentSignedInAsBefore()
        // The provider is back: the next call renews, and the renewal is kept.
        provider.answers = null
        assertEquals("renewed-by-refresh-of-parent", manager.validAccessTokenBlocking())
        assertEquals("renewed-by-refresh-of-parent", store.accountBlocking("parent")?.accessToken)
        assertEquals("renewed-by-refresh-of-parent", manager.tokenOf("parent"))
        assertEquals(listOf("refresh-of-parent"), provider.renewals.toList())
        assertEquals(emptyList<String>(), lapses.toList())
    }

    @Test
    fun `issue 22 every answer but a refusal of the grant is no answer - a server error, a timeout, too many requests, another status or another error`() {
        activeParentRunOut()
        val manager = manager()
        val answers = listOf(
            "500 Internal Server Error" to gatewayPage,
            "502 Bad Gateway" to gatewayPage,
            "504 Gateway Timeout" to gatewayPage,
            "408 Request Timeout" to "",
            "429 Too Many Requests" to """{"error":"slow_down"}""",
            "403 Forbidden" to gatewayPage,
            "404 Not Found" to gatewayPage,
            "400 Bad Request" to """{"error":"invalid_request"}""",
            "400 Bad Request" to gatewayPage,
        )
        for (answer in answers) {
            provider.answers = answer
            val renewal = runBlocking { oidc().refresh("refresh-of-parent") }
            assertTrue("${answer.first} is no answer, not $renewal", renewal is Renewal.NoAnswer)
            assertEquals("access-of-parent", manager.validAccessTokenBlocking())
            assertTrue(runCatching { manager.forceRefreshBlocking() }.exceptionOrNull() is java.io.IOException)
        }
        assertParentSignedInAsBefore()
    }

    @Test
    fun `a success with an empty or no access token is no answer, the account keeps its tokens, and a later call renews`() {
        activeParentRunOut()
        val manager = manager()
        for (body in listOf(
            """{"access_token":"","refresh_token":"","expires_in":300}""",
            """{"access_token":" ","refresh_token":"refresh-2","expires_in":300}""",
            """{"access_token":null,"refresh_token":"refresh-2","expires_in":300}""",
            """{"refresh_token":"refresh-2","expires_in":300}""",
        )) {
            provider.answers = "200 OK" to body
            val renewal = runBlocking { oidc().refresh("refresh-of-parent") }
            assertTrue("$body is no answer, not $renewal", renewal is Renewal.NoAnswer)
            assertEquals("access-of-parent", manager.validAccessTokenBlocking())
            assertTrue(runCatching { manager.forceRefreshBlocking() }.exceptionOrNull() is java.io.IOException)
            assertParentSignedInAsBefore()
        }
        provider.answers = null
        assertEquals("renewed-by-refresh-of-parent", manager.validAccessTokenBlocking())
        assertEquals(emptyList<String>(), lapses.toList())
    }

    @Test
    fun `a renewal with an empty refresh token keeps the one the account has`() {
        activeParentRunOut()
        provider.answers = "200 OK" to """{"access_token":"access-2","refresh_token":"","expires_in":300}"""
        assertEquals("access-2", manager().validAccessTokenBlocking())
        assertEquals("access-2", store.accountBlocking("parent")?.accessToken)
        assertEquals("refresh-of-parent", store.accountBlocking("parent")?.refreshToken)
    }

    @Test
    fun `a renewal whose answer can't be read quotes nothing of it, its cause neither`() {
        provider.answers = "200 OK" to """{"access_token":"secret-1","refresh_token":"secret-2","expires_in":"soon"}"""
        val renewal = runBlocking { oidc().refresh("refresh-of-parent") } as Renewal.NoAnswer
        val said = renewal.cause.stackTraceToString()
        assertTrue(said, "secret" !in said)
    }

    @Test
    fun `issue 92 invalid_grant leads to sign-in, with a 400 and with a 401`() {
        for (refusal in listOf("400 Bad Request" to """{"error":"invalid_grant"}""", "401 Unauthorized" to """{"error":"invalid_grant"}""")) {
            lapses.clear()
            activeParentRunOut()
            val manager = manager()
            provider.answers = refusal
            assertTrue("${refusal.first} is a refusal", runBlocking { oidc().refresh("refresh-of-parent") } is Renewal.Refused)
            assertNull(manager.validAccessTokenBlocking())
            assertNull(manager.forceRefreshBlocking())
            assertEquals(listOf("parent"), lapses.toList())
        }
    }

    /** 401s of the token endpoint that say nothing of the refresh token. */
    private val saysNothingOfTheGrant = listOf(
        "401 Unauthorized" to """{"error":"invalid_client"}""",
        "401 Unauthorized" to """{"message":"invalid_grant"}""",
        "401 Unauthorized" to "invalid_grant",
        "401 Unauthorized" to gatewayPage,
        "401 Unauthorized" to "",
    )

    @Test
    fun `issue 92 a 401 that says nothing of the grant signs nobody out, the active account or another, and a later call renews`() {
        // The parent's token ran out and the child is active; then the parent is.
        parentRunOut()
        for (active in listOf("child", "parent")) {
            choose(active)
            val manager = manager()
            for (answer in saysNothingOfTheGrant) {
                provider.answers = answer
                val renewal = runBlocking { oidc().refresh("refresh-of-parent") }
                assertTrue("401 ${answer.second} is no answer, not $renewal", renewal is Renewal.NoAnswer)
                assertEquals("access-of-parent", manager.tokenOf("parent"))
                assertTrue(runCatching { manager.forceRefreshOf("parent") }.exceptionOrNull() is java.io.IOException)
                if (active == "parent") {
                    assertEquals("access-of-parent", manager.validAccessTokenBlocking())
                    assertTrue(runCatching { manager.forceRefreshBlocking() }.exceptionOrNull() is java.io.IOException)
                }
            }
        }
        assertParentSignedInAsBefore()
        provider.answers = null
        assertEquals("renewed-by-refresh-of-parent", manager().validAccessTokenBlocking())
        assertEquals("renewed-by-refresh-of-parent", store.accountBlocking("parent")?.accessToken)
        assertEquals(emptyList<String>(), lapses.toList())
    }

    @Test
    fun `issue 92 a server error that names the grant is no answer`() {
        activeParentRunOut()
        provider.answers = "503 Service Unavailable" to """{"error":"invalid_grant"}"""
        assertTrue(runBlocking { oidc().refresh("refresh-of-parent") } is Renewal.NoAnswer)
    }

    @Test
    fun `issue 92 through the client the app builds, a 401 invalid_client of the provider ends as no connection and is not sent again by itself`() {
        provider.stop()
        provider = Provider(refused = emptySet(), apiRefuses = setOf("access-of-parent"))
        signedIn("parent")
        choose("parent")
        val manager = manager()
        val api = RetrofitFactory.create(
            baseUrl = "${provider.base}/api/",
            tokenProvider = manager::validAccessTokenBlocking,
            forceRefresh = manager::forceRefreshBlocking,
            accounts = manager,
        ).create(ChinoApi::class.java)
        val events = TelemetryBatch(sessionId = "session-1", events = emptyList())
        provider.answers = saysNothingOfTheGrant.first()
        // What the screen says of it: "Can't reach the server.", not "you're signed out".
        val failure = runCatching { runBlocking { api.postTelemetry(events) } }.exceptionOrNull()
        assertEquals(LoadFailure.Kind.Connection, failure?.let(::loadFailureOf)?.kind)
        // One request to chino-api, and none sent again by itself.
        assertEquals(1, provider.apiSeen.size)
        assertParentSignedInAsBefore()
        // The person tries again once the provider answers.
        provider.answers = null
        runBlocking { api.postTelemetry(events) }
        assertEquals("/api/v1/play/events renewed-by-refresh-of-parent", provider.apiSeen.last())
        assertEquals(emptyList<String>(), lapses.toList())
    }

    @Test
    fun `issue 22 through the client the app builds, a 401 while the provider answers 503 ends as no connection, and the same request is mended once it answers`() {
        provider.stop()
        provider = Provider(refused = emptySet(), apiRefuses = setOf("access-of-parent"))
        signedIn("parent")
        choose("parent")
        val manager = manager()
        val api = RetrofitFactory.create(
            baseUrl = "${provider.base}/api/",
            tokenProvider = manager::validAccessTokenBlocking,
            forceRefresh = manager::forceRefreshBlocking,
            accounts = manager,
        ).create(ChinoApi::class.java)
        val events = TelemetryBatch(sessionId = "session-1", events = emptyList())
        provider.answers = "503 Service Unavailable" to gatewayPage
        // What the screen says of it: "Can't reach the server.", not "you're signed out".
        val failure = runCatching { runBlocking { api.postTelemetry(events) } }.exceptionOrNull()
        assertEquals(LoadFailure.Kind.Connection, failure?.let(::loadFailureOf)?.kind)
        assertParentSignedInAsBefore()
        provider.answers = null
        runBlocking { api.postTelemetry(events) }
        assertEquals("/api/v1/play/events renewed-by-refresh-of-parent", provider.apiSeen.last())
        assertEquals("renewed-by-refresh-of-parent", store.accountBlocking("parent")?.accessToken)
        assertEquals(emptyList<String>(), lapses.toList())
    }

    /** Each way a renewal is asked for, the parent's: what its caller gets. */
    private val renewalsOfTheParent: List<Pair<String, (TokenManager) -> String?>> = listOf(
        "the request's token" to { it.validAccessTokenBlocking() },
        "the token after a 401" to { it.forceRefreshBlocking() },
        "the account's token" to { it.tokenOf("parent") },
        "the account's token after a 401" to { it.forceRefreshOf("parent") },
    )

    private val newSignIn = Account(
        id = "parent", displayName = "parent", email = "", accessToken = "access-of-the-new-sign-in",
        refreshToken = "refresh-of-the-new-sign-in", expiresAtEpochMillis = Long.MAX_VALUE, lastUsedAt = 0,
    )

    @Test
    fun `issue 97 a renewal that ends after the person signed in again leaves that sign-in, and its token is what the caller gets`() {
        for ((what, renewed) in renewalsOfTheParent) {
            runBlocking { store.remove("parent") }
            activeParentRunOut()
            provider.underWay = { runBlocking { store.addOrUpdate(newSignIn, setActive = true) } }
            assertEquals(what, "access-of-the-new-sign-in", renewed(manager()))
            val parent = store.accountBlocking("parent")
            assertEquals(what, "access-of-the-new-sign-in", parent?.accessToken)
            assertEquals(what, "refresh-of-the-new-sign-in", parent?.refreshToken)
            assertEquals(what, Long.MAX_VALUE, parent?.expiresAtEpochMillis)
        }
        assertEquals(renewalsOfTheParent.size, provider.renewals.size)
        assertEquals(emptyList<String>(), lapses.toList())
    }

    @Test
    fun `issue 97 a renewal that ends after the account was removed gives no token, says no lapse and brings nothing back`() {
        signedIn("child")
        for (refused in listOf(emptySet(), setOf("refresh-of-parent"))) {
            provider.stop()
            provider = Provider(refused)
            for ((what, renewed) in renewalsOfTheParent) {
                activeParentRunOut()
                provider.underWay = { runBlocking { store.remove("parent") } }
                val got = runCatching { renewed(manager()) }
                // A call that names no account is not sent at all.
                if (what == "the request's token" || what == "the token after a 401") {
                    assertTrue(what, got.exceptionOrNull() is AccountSignedOutException)
                } else {
                    assertNull(what, got.getOrThrow())
                }
                assertNull(what, store.accountBlocking("parent"))
                assertEquals(what, emptyList<String>(), lapses.toList())
            }
        }
    }

    @Test
    fun `issue 97 through the client the app builds, a call whose account is removed while its renewal runs is not sent, and the next account is left alone`() {
        for (outcome in listOf("renewed", "refused", "no answer")) {
            provider.stop()
            provider = Provider(refused = if (outcome == "refused") setOf("refresh-of-parent") else emptySet())
            provider.silent = outcome == "no answer"
            signedIn("child", expiresAt = 0)
            activeParentRunOut()
            provider.underWay = { runBlocking { store.remove("parent") } }
            val manager = manager()
            val api = RetrofitFactory.create(
                baseUrl = "${provider.base}/api/",
                tokenProvider = manager::validAccessTokenBlocking,
                forceRefresh = manager::forceRefreshBlocking,
                accounts = manager,
            ).create(ChinoApi::class.java)
            val failure = runCatching {
                runBlocking { api.postTelemetry(TelemetryBatch(sessionId = "session-1", events = emptyList())) }
            }.exceptionOrNull()
            assertTrue("$outcome: $failure", failure is AccountSignedOutException)
            assertEquals(outcome, emptyList<String>(), provider.apiSeen.toList())
            assertTrue(outcome, "refresh-of-child" !in provider.renewals)
        }
    }

    /** [call] started while another account's renewal holds the lock, so that
     *  it waits its turn, and [meanwhile] done then: what it came to. */
    private fun queued(manager: TokenManager, call: () -> String?, meanwhile: () -> Unit): Result<String?> {
        var came: Result<String?>? = null
        var waiting: Thread? = null
        provider.underWay = {
            provider.underWay = {}
            waiting = thread { came = runCatching(call) }.also {
                // Time for it to reach the lock, where it stays.
                it.join(500)
                assertTrue("the call did not wait", it.isAlive)
            }
            meanwhile()
        }
        assertEquals("renewed-by-refresh-of-other", manager.tokenOf("other"))
        waiting!!.join(10_000)
        return came!!
    }

    /** The child signed in, the parent active with a token run out, and one
     *  more account whose token has run out too. */
    private fun parentActiveAmongThree() {
        provider.stop()
        provider = Provider(refused = emptySet())
        for (id in listOf("parent", "child", "other")) runBlocking { store.remove(id) }
        signedIn("child")
        signedIn("other", expiresAt = 0)
        activeParentRunOut()
    }

    /** The two ways a call that names no account asks for a token. */
    private val unnamed: List<Pair<String, (TokenManager) -> String?>> = listOf(
        "the request's token" to { it.validAccessTokenBlocking() },
        "the token after a 401" to { it.forceRefreshBlocking() },
    )

    @Test
    fun `issue 97 a queued call of an account removed meanwhile does not go out as the next one`() {
        for ((what, asked) in unnamed) {
            parentActiveAmongThree()
            val manager = manager()
            val came = queued(manager, { asked(manager) }) { runBlocking { store.remove("parent") } }
            assertEquals("$what: the next account is active", "child", store.snapshotBlocking().activeAccount?.id)
            assertTrue("$what: $came", came.exceptionOrNull() is AccountSignedOutException)
            assertEquals(what, listOf("refresh-of-other"), provider.renewals.toList())
        }
    }

    @Test
    fun `issue 97 a queued call stays its own account's where another is chosen meanwhile`() {
        for ((what, asked) in unnamed) {
            parentActiveAmongThree()
            val manager = manager()
            val came = queued(manager, { asked(manager) }) { choose("child") }
            assertEquals(what, "renewed-by-refresh-of-parent", came.getOrThrow())
            assertEquals(what, listOf("refresh-of-other", "refresh-of-parent"), provider.renewals.toList())
        }
    }

    /** A call of the client the app builds, made as the parent, whose token
     *  chino-api refuses, and [meanwhile] done while chino-api has it: what it
     *  came to. */
    private fun refusedCall(
        meanwhile: () -> Unit,
        refused: Set<String> = emptySet(),
        apiRefuses: Set<String> = setOf("access-of-parent"),
    ): Result<Unit> {
        provider.stop()
        provider = Provider(refused, apiRefuses)
        for (id in listOf("parent", "child")) runBlocking { store.remove(id) }
        signedIn("child")
        signedIn("parent")
        choose("parent")
        lapses.clear()
        val manager = manager()
        val api = RetrofitFactory.create(
            baseUrl = "${provider.base}/api/",
            tokenProvider = manager::validAccessTokenBlocking,
            forceRefresh = manager::forceRefreshBlocking,
            accounts = manager,
            onRefusedAfterRefresh = manager::refusedBearer,
        ).create(ChinoApi::class.java)
        provider.apiUnderWay = {
            provider.apiUnderWay = {}
            meanwhile()
        }
        return runCatching {
            runBlocking { api.postTelemetry(TelemetryBatch(sessionId = "session-1", events = emptyList())) }
            Unit
        }
    }

    private val asParent = "/api/v1/play/events access-of-parent"
    private val asParentRenewed = "/api/v1/play/events renewed-by-refresh-of-parent"

    @Test
    fun `issue 97 a 401 to a call whose account is removed meanwhile is not sent again as the next one`() {
        val came = refusedCall(meanwhile = { runBlocking { store.remove("parent") } })
        assertEquals("child", store.snapshotBlocking().activeAccount?.id)
        assertTrue("$came", came.exceptionOrNull() is AccountSignedOutException)
        assertEquals(listOf(asParent), provider.apiSeen.toList())
        assertEquals(emptyList<String>(), provider.renewals.toList())
        assertEquals(emptyList<String>(), lapses.toList())
    }

    @Test
    fun `issue 97 a 401 to a call made before another account was chosen is sent again as its own`() {
        refusedCall(meanwhile = { choose("child") }).getOrThrow()
        assertEquals(listOf(asParent, asParentRenewed), provider.apiSeen.toList())
        assertEquals(listOf("refresh-of-parent"), provider.renewals.toList())
    }

    @Test
    fun `issue 97 a lapse found for a call of an account no longer active is not said of the one that is`() {
        // The renewal is refused, and then the renewed token is.
        refusedCall(meanwhile = { choose("child") }, refused = setOf("refresh-of-parent"))
        assertEquals(listOf(asParent), provider.apiSeen.toList())
        assertEquals(emptyList<String>(), lapses.toList())
        val refusesBoth = setOf("access-of-parent", "renewed-by-refresh-of-parent")
        refusedCall(meanwhile = { choose("child") }, apiRefuses = refusesBoth)
        assertEquals(listOf(asParent, asParentRenewed), provider.apiSeen.toList())
        assertEquals(emptyList<String>(), lapses.toList())
        // Still the active one, its lapse is said.
        refusedCall(meanwhile = {}, apiRefuses = refusesBoth)
        assertEquals(listOf("parent"), lapses.toList())
    }

    @Test
    fun `issue 97 a call that went out without a token is not sent again with an account's`() {
        provider.stop()
        provider = Provider(refused = emptySet(), apiRefuses = setOf("-"))
        signedIn("parent")
        choose("parent")
        val manager = manager()
        val api = RetrofitFactory.create(
            baseUrl = "${provider.base}/api/",
            tokenProvider = { null },
            forceRefresh = manager::forceRefreshBlocking,
            accounts = manager,
        ).create(ChinoApi::class.java)
        runCatching { runBlocking { api.postTelemetry(TelemetryBatch(sessionId = "session-1", events = emptyList())) } }
        assertEquals(listOf("/api/v1/play/events -"), provider.apiSeen.toList())
        // The renewal was asked for all the same: there a lapse would be said.
        assertEquals(listOf("refresh-of-parent"), provider.renewals.toList())
    }

    @Test
    fun `issue 97 a refusal of the sign-in before is no lapse of the one the person made while it was under way`() {
        provider.stop()
        provider = Provider(refused = setOf("refresh-of-parent"))
        for ((what, renewed) in renewalsOfTheParent) {
            runBlocking { store.remove("parent") }
            activeParentRunOut()
            provider.underWay = { runBlocking { store.addOrUpdate(newSignIn, setActive = true) } }
            assertEquals(what, "access-of-the-new-sign-in", renewed(manager()))
            assertEquals(what, "refresh-of-the-new-sign-in", store.accountBlocking("parent")?.refreshToken)
            assertEquals(what, emptyList<String>(), lapses.toList())
        }
        assertEquals(renewalsOfTheParent.size, provider.renewals.size)
    }

    /** The store's preferences as a process killed now would leave them:
     *  [disk] has what was committed. What was only applied is not waited for,
     *  so it counts as not there. */
    private class KilledPrefs(private val memory: SharedPreferences, val disk: SharedPreferences) :
        SharedPreferences by memory {
        /** The threads that committed. */
        val committedOn = CopyOnWriteArrayList<Thread>()

        /** What is in memory now reaches the disk. */
        fun flush() {
            val edit = disk.edit().clear()
            memory.all.forEach { (key, value) -> edit.putString(key, value as String) }
            edit.commit()
        }

        override fun edit(): SharedPreferences.Editor {
            val editor = memory.edit()
            return object : SharedPreferences.Editor by editor {
                override fun putString(key: String?, value: String?): SharedPreferences.Editor {
                    editor.putString(key, value)
                    return this
                }

                override fun commit(): Boolean {
                    editor.commit()
                    flush()
                    committedOn += Thread.currentThread()
                    return true
                }
            }
        }
    }

    @Test
    fun `issue 97 a renewed refresh token is on disk before the answer is used, and written off the main thread`() {
        val main = Looper.getMainLooper().thread
        assertEquals("the test calls as the main thread does", main, Thread.currentThread())
        val disk = ApplicationProvider.getApplicationContext<Context>()
            .getSharedPreferences("token-manager-test-disk", Context.MODE_PRIVATE)
        for ((what, renewed) in renewalsOfTheParent) {
            val killed = KilledPrefs(prefs, disk)
            runBlocking { store.remove("parent") }
            activeParentRunOut()
            killed.flush()
            provider.answers = "200 OK" to """{"access_token":"access-2","refresh_token":"refresh-2","expires_in":300}"""
            assertEquals(what, "access-2", renewed(TokenManager(AccountStore(killed), oidc())))
            // The app killed here, and started again.
            val anew = AccountStore(disk).accountBlocking("parent")
            assertEquals(what, "refresh-2", anew?.refreshToken)
            assertEquals(what, "access-2", anew?.accessToken)
            assertTrue("$what: nothing was committed", killed.committedOn.isNotEmpty())
            assertTrue("$what: committed on the main thread", main !in killed.committedOn)
        }
    }
}
