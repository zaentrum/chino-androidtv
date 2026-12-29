package cloud.nalet.chino.tv.data

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import cloud.nalet.chino.tv.data.auth.AccountStore
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog
import java.util.concurrent.CopyOnWriteArrayList
import java.util.logging.Handler
import java.util.logging.LogRecord
import java.util.logging.Logger

/**
 * The players' and Zap's HTTP client, as the app builds it, writes no
 * session's pass to the TV's log (issue 468, zaentrum).
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class StreamLogSecretsTest {
    private val ctx = ApplicationProvider.getApplicationContext<Context>()
    private val server = LocalServer { _, _ -> 200 to "#EXTM3U\n" }

    @Test
    fun `an address asked of a stream is logged without its pass`() {
        val accounts = AccountStore(ctx.getSharedPreferences("stream-log-accounts", Context.MODE_PRIVATE))
        val client = AppContainer(ctx, accounts).streamHttpClient
        // OkHttp's log, which on a TV is logcat and here the JDK's.
        val lines = CopyOnWriteArrayList<String>()
        val log = Logger.getLogger(OkHttpClient::class.java.name)
        val reading = object : Handler() {
            override fun publish(record: LogRecord) {
                lines += record.message
            }

            override fun flush() = Unit

            override fun close() = Unit
        }
        log.addHandler(reading)
        try {
            client.newCall(Request.Builder().url("${server.origin}/api/v1/items/t1/play/master.m3u8?stream=the-pass&q=high").build())
                .execute().use { it.body?.string() }
        } finally {
            log.removeHandler(reading)
            server.stop()
        }

        val logged = (lines + ShadowLog.getLogs().map { it.msg }).joinToString("\n")
        assertTrue(logged, "stream=…&q=high" in logged)
        assertFalse(logged, "the-pass" in logged)
    }
}
