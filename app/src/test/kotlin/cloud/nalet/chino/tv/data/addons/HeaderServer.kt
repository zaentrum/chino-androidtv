package cloud.nalet.chino.tv.data.addons

import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/** A request as [HeaderServer] saw it: its method, its path with the query,
 *  its headers, their names in lower case, and its body. */
internal data class Seen(val method: String, val path: String, val headers: Map<String, String>, val body: String = "")

/** What [HeaderServer] answers: a status, a body, and headers. */
internal data class Reply(val status: Int, val body: String = "{}", val headers: Map<String, String> = emptyMap())

/**
 * An HTTP server on the loopback for a test that looks at headers: each
 * request answered by [answer], every one noted in [seen] with its headers.
 */
internal class HeaderServer(private val answer: (Seen) -> Reply) {
    val seen = CopyOnWriteArrayList<Seen>()

    private val socket = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))

    /** Where it answers: http://127.0.0.1:port, no slash at the end. */
    val origin = "http://127.0.0.1:${socket.localPort}"

    init {
        thread(isDaemon = true) {
            while (!socket.isClosed) {
                val conn = runCatching { socket.accept() }.getOrNull() ?: break
                conn.use { c ->
                    val reader = BufferedReader(InputStreamReader(c.getInputStream()))
                    val (method, path) = (reader.readLine() ?: return@use).split(' ').let { it[0] to it[1] }
                    val headers = LinkedHashMap<String, String>()
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                        headers[line.substringBefore(':').trim().lowercase()] = line.substringAfter(':').trim()
                    }
                    val length = headers["content-length"]?.toIntOrNull() ?: 0
                    val body = CharArray(length)
                    var read = 0
                    while (read < length) {
                        val n = reader.read(body, read, length - read)
                        if (n < 0) break
                        read += n
                    }
                    val request = Seen(method, path, headers, String(body, 0, read))
                    seen += request
                    val reply = answer(request)
                    val bytes = reply.body.toByteArray()
                    val head = buildString {
                        append("HTTP/1.1 ${reply.status} X\r\n")
                        append("Content-Type: application/json\r\n")
                        for ((name, value) in reply.headers) append("$name: $value\r\n")
                        append("Content-Length: ${bytes.size}\r\nConnection: close\r\n\r\n")
                    }
                    c.getOutputStream().apply {
                        write(head.toByteArray())
                        write(bytes)
                        flush()
                    }
                }
            }
        }
    }

    fun stop() = socket.close()
}
