package cloud.nalet.chino.tv.ui.zap

import android.net.Uri
import android.os.Looper
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceUtil
import androidx.media3.datasource.DataSpec
import androidx.test.core.app.ApplicationProvider
import cloud.nalet.chino.tv.data.api.StreamTokenResponse
import cloud.nalet.chino.tv.data.auth.ActiveChoice
import cloud.nalet.chino.tv.data.auth.StreamTokenManager
import cloud.nalet.chino.tv.data.model.Item
import cloud.nalet.chino.tv.data.model.ItemsPage
import cloud.nalet.chino.tv.data.play.SessionApi
import cloud.nalet.chino.tv.data.play.refusal
import cloud.nalet.chino.tv.data.telemetry.Telemetry
import cloud.nalet.chino.tv.ui.player.withPass
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.random.Random

/**
 * Zap keeps its playlists on disk, with the pass of the visit that fetched them
 * written into their lines. A later visit with no session of its own asks those
 * addresses with the account's token, never with that pass (issue 468,
 * zaentrum).
 */
@RunWith(RobolectricTestRunner::class)
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class ZapKeptPlaylistTest {
    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val appScope = CoroutineScope(SupervisorJob())
    private val store = ViewModelStore()

    private val server = SessionApi { method, _ ->
        when (method) {
            "listItems" -> ItemsPage(listOf(Item(id = "z0", title = "Harbour Light", kind = "movie", durationMs = 5_400_000)))
            "postTelemetry" -> Unit
            else -> throw IllegalStateException("not asked here")
        }
    }

    private val asked = CopyOnWriteArrayList<String>()
    private val dead = CopyOnWriteArrayList<String>()

    /** As the stream server does: the master names its playlists with the
     *  query it was asked with, and the pass of an ended session is 410. */
    private val stream = OkHttpClient.Builder().addInterceptor { chain ->
        val url = chain.request().url
        asked += url.toString()
        val pass = url.queryParameter("stream")
        val gone = pass in dead
        val body = when {
            gone -> """{"error":"session_ended","by":"self"}"""
            url.encodedPath.endsWith("master.m3u8") ->
                "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1\nv0/playlist.m3u8?stream=$pass\n"
            else -> "#EXTM3U\n#EXT-X-ENDLIST\n"
        }
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
            .code(if (gone) 410 else 200).message("x")
            .body(body.toResponseBody("application/vnd.apple.mpegurl".toMediaType()))
            .build()
    }.build()

    @After
    fun stop() {
        store.clear()
        appScope.cancel()
    }

    private fun until(what: String, done: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 10_000
        while (!done()) {
            shadowOf(Looper.getMainLooper()).idle()
            check(System.currentTimeMillis() < deadline) { "waited for $what" }
            Thread.sleep(5)
        }
    }

    private fun zap(): ZapViewModel = ViewModelProvider(
        store,
        viewModelFactory {
            initializer {
                ZapViewModel(
                    api = server.api,
                    streamTokens = StreamTokenManager({ ActiveChoice("viewer", 0) }) {
                        StreamTokenResponse(token = "account-token", expiresAt = Instant.now().plusSeconds(21_600).toString())
                    },
                    telemetry = Telemetry(context) { null },
                    baseUrl = "https://media.example.org/api",
                    random = Random(468),
                    sessions = server.sessions(appScope),
                )
            }
        },
    )[ZapViewModel::class.java].also { zap -> until("a card") { zap.state.value is ZapUiState.Active } }

    private fun read(factory: DataSource.Factory, url: String): String {
        val source = factory.createDataSource()
        source.open(DataSpec(Uri.parse(url)))
        val bytes = DataSourceUtil.readToEnd(source)
        source.close()
        return String(bytes)
    }

    private val SEGMENT = "https://media.example.org/api/v1/items/z0/play/seg_1.m4s?stream=account-token"

    @Test
    fun `a card whose playlists are kept from an earlier visit is asked with the account's token where no session opens`() {
        val master = "https://media.example.org/api/v1/items/kept/play/master.m3u8?stream=account-token&q=medium"
        read(ZapCache.dataSourceFactory(context, stream, "ua", sign = { withPass(it, "pass-of-visit-1") }), master)
        dead += "pass-of-visit-1"

        server.everyOpen = { refusal(500) }
        val zap = zap()
        val visit = ZapCache.dataSourceFactory(context, stream, "ua", sign = zap::signed)
        val line = read(visit, master).lines().first { it.startsWith("v0/") }
        assertEquals("the master is the kept one", "v0/playlist.m3u8?stream=pass-of-visit-1", line)
        val child = "https://media.example.org/api/v1/items/kept/play/$line"
        read(visit, child)
        assertEquals(withPass(child, "account-token"), asked.last())
        assertEquals(withPass(child, "account-token"), zap.signedAhead(child))
    }

    @Test
    fun `a closed visit asks with the account's token too`() {
        val zap = zap()
        zap.leaveSession()
        until("the end") { server.ends == listOf("s1") }
        val old = withPass(SEGMENT, "pass-1")
        assertEquals(SEGMENT, zap.signed(old))
        assertEquals(SEGMENT, zap.signedAhead(old))
    }
}
