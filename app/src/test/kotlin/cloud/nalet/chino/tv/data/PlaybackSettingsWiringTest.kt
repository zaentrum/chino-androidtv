package cloud.nalet.chino.tv.data

import android.app.Application
import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import cloud.nalet.chino.tv.data.addons.HeaderServer
import cloud.nalet.chino.tv.data.addons.Reply
import cloud.nalet.chino.tv.data.auth.Account
import cloud.nalet.chino.tv.data.auth.AccountStore
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The playback settings as the app's graph builds them (change 16.C34): read
 * with the bearer of the account chosen, as it is chosen; forgotten with the
 * account, and the server's word with the server.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class PlaybackSettingsWiringTest {
    private val ctx = ApplicationProvider.getApplicationContext<Context>()

    /** The server is rolled back to one without the settings. */
    @Volatile private var rolledBack = false

    private val server = HeaderServer { seen ->
        when (seen.path) {
            "/api/config" -> Reply(200, """{"features":{"playback_settings":${!rolledBack}}}""")
            "/api/v1/me/settings" -> if (rolledBack) {
                Reply(200, """{"language":null,"watchlist_by_kind":false,"home_rows_hidden":[]}""")
            } else {
                val countdown = if (seen.headers["authorization"] == "Bearer ben-token") 9 else 7
                Reply(
                    200,
                    """{"language":null,"watchlist_by_kind":false,"home_rows_hidden":[],"audio_language":"ja",""" +
                        """"subtitle_language":null,"auto_skip_intro":null,"auto_play_next":null,"countdown_seconds":$countdown}""",
                )
            }
            else -> Reply(404)
        }
    }

    private val accounts = AccountStore(
        ctx.getSharedPreferences("playback-wiring-accounts", Context.MODE_PRIVATE).also { it.edit().clear().commit() },
    )

    private val store = ServerConfigStore(ctx)

    private fun account(id: String) = Account(
        id = id, displayName = id, email = "", accessToken = "$id-token",
        refreshToken = "refresh", expiresAtEpochMillis = Long.MAX_VALUE, lastUsedAt = 0,
    )

    init {
        ctx.getSharedPreferences("playback_settings", Context.MODE_PRIVATE).edit().clear().commit()
        runBlocking {
            store.save(ServerConfig(baseUrl = "${server.origin}/api/", issuer = "${server.origin}/realms/test", clientId = "chino-tv"))
            accounts.addOrUpdate(account("ben"))
            accounts.addOrUpdate(account("anna"), setActive = true)
        }
    }

    @After
    fun stop() = server.stop()

    private fun waitFor(what: String, done: () -> Boolean) {
        val end = System.nanoTime() + 10_000_000_000
        while (!done()) {
            check(System.nanoTime() < end) { "$what: not done in 10 s" }
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
    }

    private fun countdown(c: AppContainer, id: String) =
        runBlocking { c.playbackSettings.now(id, emptyList()).countdownSec }

    @Test
    fun `the account chosen is read with its own bearer, and leaving takes its values`() {
        val c = AppContainer(ctx, accounts)
        c.refreshPlaybackSettings()
        waitFor("anna's read") { countdown(c, "anna") == 7 }
        runBlocking { accounts.setActive("ben") }
        waitFor("ben's read, unasked") { countdown(c, "ben") == 9 }
        assertEquals(7, countdown(c, "anna"))

        c.forgetAccount("anna")
        assertEquals(3, countdown(c, "anna"))
        assertEquals(9, countdown(c, "ben"))
    }

    @Test
    fun `home opened reads the account's settings`() {
        val c = AppContainer(ctx, accounts)
        c.warmListsByKind()
        waitFor("anna's read") { countdown(c, "anna") == 7 }
    }

    @Test
    fun `a server rolled back while the app runs is asked again, and what was known is kept`() {
        val c = AppContainer(ctx, accounts)
        c.refreshPlaybackSettings()
        waitFor("anna's read") { countdown(c, "anna") == 7 }
        rolledBack = true
        c.refreshPlaybackSettings()
        waitFor("the no heard") { !c.serverFeatures.playbackSettingsNow.value }
        assertEquals(
            7,
            KeptPlayback(ctx.getSharedPreferences("playback_settings", Context.MODE_PRIVATE)).known("anna").countdown,
        )
    }

    @Test
    fun `the server's word is kept for the next start and goes with the server`() {
        val c = AppContainer(ctx, accounts)
        c.refreshPlaybackSettings()
        val base = "${server.origin}/api/"
        waitFor("the word kept") { store.playbackSettingsBlocking(base.trimEnd('/')) == true || store.playbackSettingsBlocking(base) == true }
        assertEquals(true, AppContainer(ctx, accounts).serverFeatures.playbackSettingsNow.value)
        runBlocking { store.save(ServerConfig(baseUrl = "http://other.test/api/", issuer = "x", clientId = "y")) }
        assertNull(store.playbackSettingsBlocking(base.trimEnd('/')))
        assertNull(store.playbackSettingsBlocking("http://other.test/api"))
    }
}
