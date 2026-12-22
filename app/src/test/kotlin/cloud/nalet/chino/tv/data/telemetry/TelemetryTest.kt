package cloud.nalet.chino.tv.data.telemetry

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import cloud.nalet.chino.tv.data.api.ChinoApi
import cloud.nalet.chino.tv.data.api.RequestAccount
import cloud.nalet.chino.tv.data.api.StreamTokenResponse
import cloud.nalet.chino.tv.data.api.TelemetryBatch
import cloud.nalet.chino.tv.data.api.TelemetryEvent
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** No telemetry event carries what an answer that could not be read said,
 *  whoever sends it: its payload is cleaned where the event is put together. */
@RunWith(RobolectricTestRunner::class)
class TelemetryTest {
    private val sent = CopyOnWriteArrayList<TelemetryEvent>()

    private val api = java.lang.reflect.Proxy.newProxyInstance(
        ChinoApi::class.java.classLoader, arrayOf(ChinoApi::class.java),
    ) { _, method, args ->
        check(method.name == "postTelemetry") { "not answered: ${method.name}" }
        sent += (args[0] as TelemetryBatch).events
        Unit
    } as ChinoApi

    private val telemetry = Telemetry(ApplicationProvider.getApplicationContext<Context>()) { api }

    private val secret = "the-pass"

    /** The decoder's own words about an answer it could not read. */
    private val words = runCatching {
        Json.decodeFromString<StreamTokenResponse>("""{"stream_token":"$secret","expires_at":12}""")
    }.exceptionOrNull()!!.message.orEmpty()

    /** The one event sent, once it is. */
    private fun event(): TelemetryEvent {
        val end = System.nanoTime() + 10_000_000_000
        while (sent.isEmpty()) {
            check(System.nanoTime() < end) { "no event in 10 s" }
            Thread.sleep(10)
        }
        return sent.single()
    }

    /** Without the answer, and still saying what failed. */
    private fun assertCleaned(value: String?) {
        assertTrue("the decoder quotes nothing", secret in words)
        assertEquals(words.substringBefore("JSON input: ") + "JSON input: …", value)
    }

    @Test
    fun `an event sent at once quotes no answer that could not be read`() {
        telemetry.event("auth_device_flow_failed", extra = mapOf("error" to words))
        assertCleaned(event().payload?.get("error"))
    }

    @Test
    fun `a queued event quotes no answer that could not be read`() {
        telemetry.queue("rebuffer", "t1", mapOf("why" to words)) { RequestAccount("viewer") }
        telemetry.flush()
        assertCleaned(event().payload?.get("why"))
    }
}
