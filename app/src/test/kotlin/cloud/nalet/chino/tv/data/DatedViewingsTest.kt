package cloud.nalet.chino.tv.data

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import cloud.nalet.chino.tv.data.api.ServerConfigResponse
import cloud.nalet.chino.tv.data.auth.Account
import cloud.nalet.chino.tv.data.auth.AccountStore
import kotlinx.coroutines.runBlocking
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import retrofit2.HttpException
import retrofit2.Response
import java.io.IOException

/**
 * Whether the server keeps dated viewings: heard from its route of the
 * history's months, a 404 being no. The container as the app builds it, on a
 * server of the test's: an older one, a newer one, one that fails and one
 * that can't be reached, across a switch of account and of server and across
 * two starts.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class DatedViewingsTest {
    private val ctx = ApplicationProvider.getApplicationContext<Context>()

    /** What the months' route answers; 404 as a server without it. */
    @Volatile private var months = 404

    private fun serve() = LocalServer { _, path ->
        if (path.startsWith("/api/v1/me/viewings/months")) months to """{"months":[]}""" else null
    }

    private val server = serve()
    private val other = serve()

    private val accounts = AccountStore(
        ctx.getSharedPreferences("dated-viewings-accounts", Context.MODE_PRIVATE).also { it.edit().clear().commit() },
    )

    private fun account(id: String) = Account(
        id = id, displayName = id, email = "", accessToken = "$id-token",
        refreshToken = "refresh", expiresAtEpochMillis = Long.MAX_VALUE, lastUsedAt = 0,
    )

    init {
        runBlocking {
            accounts.addOrUpdate(account("other"))
            accounts.addOrUpdate(account("viewer"), setActive = true)
        }
    }

    @After
    fun stop() {
        server.stop()
        other.stop()
    }

    /** A start of the app pointed at [at]: a change of server restarts it. */
    private fun start(at: LocalServer = server): ServerFeatures {
        runBlocking {
            ServerConfigStore(ctx).save(ServerConfig(baseUrl = "${at.origin}/api/", issuer = "${at.origin}/realms/test", clientId = "chino-tv"))
        }
        return AppContainer(ctx, accounts).serverFeatures
    }

    private fun asks(at: LocalServer = server) = at.seen.toList()

    private fun ask(features: ServerFeatures): Result<Boolean> = runBlocking { runCatching { features.datedViewings() } }

    @Test
    fun `an older server keeps none, and its no is asked again`() {
        val features = start()
        assertFalse(features.datedViewingsNow())
        assertEquals(false, ask(features).getOrThrow())
        assertEquals(false, ask(features).getOrThrow())
        // What is known so far asks nothing.
        assertFalse(features.datedViewingsNow())
        assertEquals(List(2) { "GET /api/v1/me/viewings/months?kind=all&tz=UTC" }, asks())
    }

    @Test
    fun `a newer server keeps them, and is asked once`() {
        months = 200
        val features = start()
        assertEquals(true, ask(features).getOrThrow())
        assertEquals(true, ask(features).getOrThrow())
        assertTrue(features.datedViewingsNow())
        assertEquals(1, asks().size)
    }

    @Test
    fun `an error other than 404 is not a no, and the server is asked again`() {
        months = 500
        val features = start()
        assertTrue(ask(features).exceptionOrNull() is HttpException)
        assertFalse(features.datedViewingsNow())
        months = 200
        assertEquals(true, ask(features).getOrThrow())
        assertEquals(2, asks().size)
    }

    @Test
    fun `a server that can't be reached says nothing`() {
        val features = start()
        server.stop()
        assertTrue(ask(features).exceptionOrNull() is IOException)
        assertFalse(features.datedViewingsNow())
    }

    @Test
    fun `no answer and a refusal are asked again`() = runBlocking {
        var fail: Exception? = IOException("no connection")
        var asked = 0
        val features = ServerFeatures(
            kept = null, keep = {},
            probeViewings = { asked++; fail?.let { throw it } },
        ) { ServerConfigResponse.Features() }
        assertTrue(runCatching { features.datedViewings() }.isFailure)
        for (code in listOf(401, 403, 502, 503)) {
            fail = HttpException(Response.error<Unit>(code, "".toResponseBody(null)))
            assertTrue("$code", runCatching { features.datedViewings() }.isFailure)
        }
        fail = null
        assertTrue(features.datedViewings())
        assertEquals(6, asked)
    }

    @Test
    fun `another account on the same server changes nothing`() {
        val features = start()
        assertEquals(false, ask(features).getOrThrow())
        runBlocking { accounts.setActive("other") }
        assertFalse(features.datedViewingsNow())
        assertEquals(false, ask(features).getOrThrow())
        assertEquals(2, asks().size)
    }

    @Test
    fun `another server is asked for itself`() {
        assertEquals(false, ask(start()).getOrThrow())
        months = 200
        assertEquals(true, ask(start(other)).getOrThrow())
        assertEquals(1, asks(other).size)
    }

    @Test
    fun `a server updated while the app runs is noticed at the next ask, and the yes is held`() {
        val features = start()
        assertEquals(false, ask(features).getOrThrow())
        months = 200
        assertEquals(true, ask(features).getOrThrow())
        assertTrue(features.datedViewingsNow())
        months = 404
        assertEquals(true, ask(features).getOrThrow())
        assertEquals(2, asks().size)
    }

    @Test
    fun `an ask that fails after a no keeps the no`() {
        val features = start()
        assertEquals(false, ask(features).getOrThrow())
        months = 500
        assertEquals(false, ask(features).getOrThrow())
        assertEquals(2, asks().size)
        server.stop()
        assertEquals(false, ask(features).getOrThrow())
        assertFalse(features.datedViewingsNow())
    }

    @Test
    fun `a server updated between two starts is noticed at the second`() {
        assertEquals(false, ask(start()).getOrThrow())
        months = 200
        assertEquals(true, ask(start()).getOrThrow())
        assertEquals(2, asks().size)
    }
}
