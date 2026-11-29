package cloud.nalet.chino.tv.data.auth

import android.content.Context
import androidx.test.core.app.ApplicationProvider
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

/**
 * The bearer of the account a request was made under (change P.C16 of the
 * specification): the token manager over the account store, with the token
 * endpoint of an identity provider on the loopback. A token is renewed for the
 * account asked for, with its own refresh token, whoever is active; an account
 * no longer on the device has none and nothing is asked; a sign-in that
 * lapsed is said only where it is the active account's. And a renewal the
 * provider gives no answer to (issue 18) lets no exception out and is no
 * lapse: the account stays signed in, and a later call renews.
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
                    if (path == "/token" && silent) return@use
                    val (status, body) = if (path == "/token" && answersAPage) {
                        "200 OK" to "<html>sign in to this network</html>"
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
}
