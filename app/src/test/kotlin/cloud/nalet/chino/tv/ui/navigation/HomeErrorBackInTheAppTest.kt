package cloud.nalet.chino.tv.ui.navigation

import android.app.Application
import android.content.Context
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.test.core.app.ApplicationProvider
import cloud.nalet.chino.tv.data.AppContainer
import cloud.nalet.chino.tv.data.ServerConfig
import cloud.nalet.chino.tv.data.ServerConfigStore
import cloud.nalet.chino.tv.data.auth.Account
import cloud.nalet.chino.tv.data.auth.AccountStore
import cloud.nalet.chino.tv.ui.theme.ChinoTvTheme
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * BACK on home's error screen in the app's own navigation (issue 96), pressed
 * as the remote sends it: what [ChinoTvNavHost] gives the home leads to who's
 * watching. One account, its token run out, and a sign-in service that refuses
 * the app.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w960dp-h540dp-xhdpi")
class HomeErrorBackInTheAppTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val store = AccountStore(
        context.getSharedPreferences("home-error-back-in-the-app-test", Context.MODE_PRIVATE)
            .also { it.edit().clear().commit() },
    )

    /** Holds the sign-in service's answer back until it is let go. */
    private val answer = CountDownLatch(1)

    private val socket = ServerSocket(0, 64, InetAddress.getByName("127.0.0.1"))
    private val server = thread(isDaemon = true) {
        while (!socket.isClosed) {
            val conn = runCatching { socket.accept() }.getOrNull() ?: break
            thread(isDaemon = true) {
                conn.use { c ->
                    val reader = BufferedReader(InputStreamReader(c.getInputStream()))
                    val path = (reader.readLine() ?: return@use).split(' ')[1]
                    while (!reader.readLine().isNullOrEmpty()) Unit
                    val body = if (path.endsWith("/token")) {
                        answer.await(30, TimeUnit.SECONDS)
                        """{"error":"invalid_client"}"""
                    } else {
                        "{}"
                    }
                    runCatching {
                        c.getOutputStream().apply {
                            write(
                                ("HTTP/1.1 401 Unauthorized\r\nContent-Type: application/json\r\n" +
                                    "Content-Length: ${body.length}\r\nConnection: close\r\n\r\n$body").toByteArray(),
                            )
                            flush()
                        }
                    }
                }
            }
        }
    }
    private val origin = "http://127.0.0.1:${socket.localPort}"

    @After
    fun stop() {
        answer.countDown()
        socket.close()
    }

    private fun shows(text: String) = compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    /** Whether the app takes the remote's BACK; else it leaves the app. */
    private fun takesBack() = compose.runOnIdle { compose.activity.onBackPressedDispatcher.hasEnabledCallbacks() }

    @Test
    fun `issue 96 in the app, the remote's BACK on home's error screen opens who's watching`() {
        runBlocking {
            store.addOrUpdate(
                Account(
                    id = "parent", displayName = "Parent", email = "", accessToken = "access-of-parent",
                    refreshToken = "refresh-of-parent", expiresAtEpochMillis = 1, lastUsedAt = 0,
                ),
                setActive = true,
            )
            ServerConfigStore(context).save(ServerConfig(baseUrl = "$origin/api/", issuer = "$origin/realms/t", clientId = "tv"))
        }
        val container = AppContainer(context, store)
        compose.setContent { ChinoTvTheme { ChinoTvNavHost(container) } }
        answer.countDown()
        compose.waitUntil(15_000) { shows("Can't reach the server.") }
        compose.waitForIdle()
        assertTrue(takesBack())

        compose.runOnUiThread {
            compose.activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK))
            compose.activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK))
        }
        compose.waitUntil(5_000) { shows("who's watching?") && !shows("Can't reach the server.") }
        compose.waitForIdle()
        // Who's watching is all there is, and the refusal of the app ended no sign-in.
        assertFalse(takesBack())
        assertEquals("refresh-of-parent", store.accountBlocking("parent")?.refreshToken)
    }
}
