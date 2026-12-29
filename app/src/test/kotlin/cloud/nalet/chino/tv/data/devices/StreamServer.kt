package cloud.nalet.chino.tv.data.devices

import java.io.BufferedInputStream
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * A stand-in for chino-api on the loopback that keeps a connection open: each
 * request is handed to the test ([next]), which answers it as it likes - a
 * status, then as much of a body as it says, when it says it.
 */
internal class StreamServer {
    private val socket = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
    private val requests = LinkedBlockingQueue<Exchange>()

    /** Where it answers, with chino-api's prefix and no slash at the end. */
    val base = "http://127.0.0.1:${socket.localPort}/api"

    init {
        thread(isDaemon = true) {
            while (!socket.isClosed) {
                val conn = runCatching { socket.accept() }.getOrNull() ?: break
                thread(isDaemon = true) {
                    try {
                        read(conn)
                    } catch (_: IOException) {
                    }
                }
            }
        }
    }

    private fun read(conn: Socket) {
        val input = BufferedInputStream(conn.getInputStream())
        fun line(): String {
            val bytes = java.io.ByteArrayOutputStream()
            while (true) {
                val b = input.read()
                if (b < 0 || b == '\n'.code) break
                if (b != '\r'.code) bytes.write(b)
            }
            return bytes.toString("UTF-8")
        }
        val first = line()
        if (first.isEmpty()) return
        val headers = mutableMapOf<String, String>()
        while (true) {
            val header = line()
            if (header.isEmpty()) break
            headers[header.substringBefore(':').lowercase()] = header.substringAfter(':').trim()
        }
        val body = ByteArray(headers["content-length"]?.toInt() ?: 0)
        var got = 0
        while (got < body.size) {
            val n = input.read(body, got, body.size - got)
            if (n < 0) break
            got += n
        }
        val (method, path) = first.split(' ')
        requests.put(Exchange(conn, input, method, path, headers, body.decodeToString()))
    }

    /** The next request that arrives. */
    fun next(): Exchange = checkNotNull(requests.poll(10, TimeUnit.SECONDS)) { "no request in 10 s" }

    fun stop() = socket.close()

    class Exchange(
        private val conn: Socket,
        private val input: InputStream,
        val method: String,
        val path: String,
        val headers: Map<String, String>,
        val body: String,
    ) {
        /** A whole answer, and the connection is closed. */
        fun answer(status: Int, body: String = "", headers: String = "") {
            write("HTTP/1.1 $status X\r\n${headers}Content-Type: application/json\r\nContent-Length: ${body.toByteArray().size}\r\nConnection: close\r\n\r\n$body")
            conn.close()
        }

        /** The head of an event stream; what it says follows ([say]). */
        fun stream() = write("HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\nConnection: close\r\n\r\n")

        fun say(text: String) = write(text)

        fun cut() = conn.close()

        /** Whether the app closed its side within 10 s. */
        fun closedByTheApp(): Boolean {
            conn.soTimeout = 10_000
            return try {
                input.read() < 0
            } catch (e: java.net.SocketTimeoutException) {
                false
            } catch (e: IOException) {
                true
            }
        }

        private fun write(text: String) {
            conn.getOutputStream().apply {
                write(text.toByteArray())
                flush()
            }
        }
    }
}
