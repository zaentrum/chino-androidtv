package cloud.nalet.chino.tv.data

import org.junit.Assert.assertEquals
import org.junit.Test
import java.net.HttpURLConnection
import java.net.Socket
import java.net.URI
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** The tests' own server goes on answering after a client that hung up, as a
 *  player does that is released while it loads. */
class LocalServerTest {
    @Test
    fun `a client that hangs up before its answer leaves the next one its own`() {
        val asked = CountDownLatch(1)
        val hungUp = CountDownLatch(1)
        val server = LocalServer { _, path ->
            if (path == "/left") {
                asked.countDown()
                hungUp.await(5, TimeUnit.SECONDS)
            }
            200 to "x".repeat(1_000_000)
        }
        try {
            Socket("127.0.0.1", URI(server.origin).port).apply {
                getOutputStream().write("GET /left HTTP/1.1\r\n\r\n".toByteArray())
                asked.await(5, TimeUnit.SECONDS)
                // Closed with a reset, as a cancelled request is.
                setSoLinger(true, 0)
                close()
            }
            hungUp.countDown()
            val next = URI("${server.origin}/next").toURL().openConnection() as HttpURLConnection
            next.connectTimeout = 5_000
            next.readTimeout = 5_000
            assertEquals(200, next.responseCode)
        } finally {
            server.stop()
        }
    }
}
