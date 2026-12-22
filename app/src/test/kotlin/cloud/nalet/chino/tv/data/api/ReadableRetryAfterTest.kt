package cloud.nalet.chino.tv.data.api

import androidx.test.core.app.ApplicationProvider
import cloud.nalet.chino.tv.ChinoTvApp
import cloud.nalet.chino.tv.data.AppContainer
import cloud.nalet.chino.tv.ui.addons.addonPictureClient
import coil.network.HttpException
import coil.request.CachePolicy
import coil.request.ErrorResult
import coil.request.ImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread

/**
 * A Retry-After of more seconds than OkHttp can read ends no client of the
 * app (issue 92): each is answered the 503 it was sent. Without the guard
 * OkHttp throws a NumberFormatException instead.
 */
@RunWith(RobolectricTestRunner::class)
class ReadableRetryAfterTest {
    private val app = ApplicationProvider.getApplicationContext<ChinoTvApp>()

    @Volatile private var named = "2147483648"

    private val socket = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))

    init {
        thread(isDaemon = true) {
            while (!socket.isClosed) {
                val connection = runCatching { socket.accept() }.getOrNull() ?: break
                runCatching {
                    connection.use { c ->
                        val reader = BufferedReader(InputStreamReader(c.getInputStream()))
                        while (!reader.readLine().isNullOrEmpty()) Unit
                        c.getOutputStream().apply {
                            write(
                                ("HTTP/1.1 503 X\r\nRetry-After: $named\r\n" +
                                    "Content-Length: 0\r\nConnection: close\r\n\r\n").toByteArray(),
                            )
                            flush()
                        }
                    }
                }
            }
        }
    }

    @After
    fun stop() = socket.close()

    private val url get() = "http://127.0.0.1:${socket.localPort}/api/v1/me"

    private fun answered(client: OkHttpClient): Int =
        client.newCall(Request.Builder().url(url).build()).execute().use { it.code }

    @Test
    fun `issue 92 the API's, the player's and an addon's pictures' clients are answered`() {
        val api = RetrofitFactory.httpClient(tokenProvider = { null }, forceRefresh = { null }, accounts = AccountBearers.None).build()
        for (value in listOf("2147483648", "99999999999999999999")) {
            named = value
            assertEquals(503, answered(api))
            assertEquals(503, answered(AppContainer(app).streamHttpClient))
            assertEquals(503, answered(addonPictureClient()))
        }
    }

    @Test
    fun `issue 92 the loader of the app's pictures is answered`() {
        // Fetched off the main thread; the loader's own thread is this one,
        // which waits for it, so Main is none that would be posted to.
        val loader = app.newImageLoader().newBuilder()
            .interceptorDispatcher(Dispatchers.Unconfined)
            .fetcherDispatcher(Dispatchers.IO)
            .build()
        Dispatchers.setMain(Dispatchers.Unconfined)
        val result = try {
            runBlocking {
                withTimeout(30_000) {
                    loader.execute(ImageRequest.Builder(app).data(url).diskCachePolicy(CachePolicy.DISABLED).build())
                }
            }
        } finally {
            Dispatchers.resetMain()
        }
        val failure = (result as ErrorResult).throwable
        assertTrue("$failure", failure is HttpException && failure.response.code == 503)
    }

    @Test
    fun `a Retry-After OkHttp can read is left as it is`() {
        val api = RetrofitFactory.httpClient(tokenProvider = { null }, forceRefresh = { null }, accounts = AccountBearers.None).build()
        for ((sent, read) in listOf("120" to "120", "2147483647" to "2147483647", "2147483648" to "2147483647", "soon" to "soon")) {
            named = sent
            val header = api.newCall(Request.Builder().url(url).build()).execute().use { it.header("Retry-After") }
            assertEquals(read, header)
        }
    }
}
