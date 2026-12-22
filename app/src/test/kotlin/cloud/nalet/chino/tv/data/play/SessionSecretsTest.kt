package cloud.nalet.chino.tv.data.play

import cloud.nalet.chino.tv.data.LocalServer
import cloud.nalet.chino.tv.data.api.ChinoApi
import cloud.nalet.chino.tv.data.api.RetrofitFactory
import com.jakewharton.retrofit2.converter.kotlinx.serialization.asConverterFactory
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.Retrofit

/**
 * The play-session routes on the wire, and that neither a session's pass nor
 * its id, nor this TV's installation id, reaches a log or a report.
 */
class SessionSecretsTest {
    @Test
    fun `the three routes, and nothing secret in their log lines`() = runBlocking {
        val server = LocalServer { method, path ->
            when {
                method == "POST" && path == "/api/v1/play/sessions" -> 201 to """{"id":"5e55","stream":"the-pass"}"""
                path.endsWith("/beat") -> 204 to ""
                method == "DELETE" -> 204 to ""
                else -> 200 to "{}"
            }
        }
        val log = mutableListOf<String>()
        val client = OkHttpClient.Builder().addInterceptor(RetrofitFactory.playLogging { log += it }).build()
        val api = Retrofit.Builder()
            .baseUrl("${server.origin}/api/")
            .client(client)
            .addConverterFactory(RetrofitFactory.json.asConverterFactory("application/json".toMediaType()))
            .build()
            .create(ChinoApi::class.java)

        val opened = api.openPlaySession(
            OpenPlaySession("play", "t1", device = PlayDevice("installation-1", "TV", "tv"), client = "c"),
            null,
        )
        assertEquals("the-pass", opened.stream)
        assertTrue(api.beatPlaySession(opened.id, PlayBeat("playing"), null).isSuccessful)
        assertTrue(api.endPlaySession(opened.id, null).isSuccessful)
        // A master asked for with the pass, as a player's and a prewarm are.
        client.newCall(Request.Builder().url("${server.origin}/api/v1/items/t1/play/master.m3u8?stream=the-pass&q=high").build())
            .execute().close()
        server.stop()

        assertEquals(
            listOf("POST /api/v1/play/sessions", "POST /api/v1/play/sessions/5e55/beat", "DELETE /api/v1/play/sessions/5e55"),
            server.seen.take(3),
        )
        val lines = log.joinToString("\n")
        assertTrue(lines, "play/sessions/…/beat" in lines && "stream=…&q=high" in lines)
        assertFalse(lines, "the-pass" in lines || "5e55" in lines || "installation-1" in lines)
    }

    @Test
    fun `what a report says of an address carries no pass and no session id`() {
        assertEquals(
            "GET /v1/items/t1/play/master.m3u8?stream=…&q=high failed",
            redactAddresses("GET /v1/items/t1/play/master.m3u8?stream=eyJhbGciOi.x.y&q=high failed"),
        )
        assertEquals("/a?q=1&token=…", redactAddresses("/a?q=1&token=abc"))
        assertEquals("POST /api/v1/play/sessions/…/beat", redactAddresses("POST /api/v1/play/sessions/0123abcd/beat"))
    }
}
