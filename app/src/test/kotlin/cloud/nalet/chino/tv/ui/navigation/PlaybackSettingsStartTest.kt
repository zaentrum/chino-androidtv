package cloud.nalet.chino.tv.ui.navigation

import android.app.Application
import android.content.Context
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ApplicationProvider
import cloud.nalet.chino.tv.data.AppContainer
import cloud.nalet.chino.tv.data.KeptPlayback
import cloud.nalet.chino.tv.data.ServerConfig
import cloud.nalet.chino.tv.data.ServerConfigStore
import cloud.nalet.chino.tv.data.addons.HeaderServer
import cloud.nalet.chino.tv.data.addons.Reply
import cloud.nalet.chino.tv.data.auth.Account
import cloud.nalet.chino.tv.data.auth.AccountStore
import cloud.nalet.chino.tv.ui.theme.ChinoTvTheme
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The app's own navigation and the playback settings (change 16.C34): who is
 * on the TV is noted as it starts, also with nobody active, and coming back
 * to the front reads them again.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w960dp-h540dp-xhdpi")
class PlaybackSettingsStartTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val ctx = ApplicationProvider.getApplicationContext<Context>()

    @Volatile private var countdown = 7

    private val server = HeaderServer { seen ->
        when (seen.path) {
            "/api/config" -> Reply(200, """{"features":{"playback_settings":true}}""")
            "/api/v1/me/settings" -> Reply(
                200,
                """{"language":null,"watchlist_by_kind":false,"home_rows_hidden":[],"audio_language":null,""" +
                    """"subtitle_language":null,"auto_skip_intro":null,"auto_play_next":null,"countdown_seconds":$countdown}""",
            )
            else -> Reply(404)
        }
    }

    private val accounts = AccountStore(
        ctx.getSharedPreferences("playback-start-accounts", Context.MODE_PRIVATE).also { it.edit().clear().commit() },
    )

    private val kept = KeptPlayback(
        ctx.getSharedPreferences("playback_settings", Context.MODE_PRIVATE).also { it.edit().clear().commit() },
    )

    private fun account(id: String) = Account(
        id = id, displayName = id, email = "", accessToken = "$id-token",
        refreshToken = "refresh", expiresAtEpochMillis = Long.MAX_VALUE, lastUsedAt = 0,
    )

    private fun start(vararg signedIn: String, active: String?): AppContainer {
        runBlocking {
            ServerConfigStore(ctx).save(
                ServerConfig(baseUrl = "${server.origin}/api/", issuer = "${server.origin}/realms/test", clientId = "chino-tv"),
            )
            signedIn.forEach { accounts.addOrUpdate(account(it)) }
            active?.let { accounts.setActive(it) }
        }
        val container = AppContainer(ctx, accounts)
        compose.mainClock.autoAdvance = false
        compose.setContent { ChinoTvTheme { ChinoTvNavHost(container) } }
        return container
    }

    @After
    fun stop() = server.stop()

    private fun waitFor(what: String, done: () -> Boolean) {
        val end = System.nanoTime() + 20_000_000_000
        while (!done()) {
            check(System.nanoTime() < end) { "$what: not in 20 s" }
            compose.mainClock.advanceTimeByFrame()
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
    }

    @Test
    fun `who is on the TV is noted at start, with nobody active`() {
        start("anna", "ben", active = null)
        waitFor("noted") { kept.mayTakeOver("anna") && kept.mayTakeOver("ben") }
        assertEquals(false, kept.mayTakeOver("cleo"))
    }

    @Test
    fun `back in front, the settings are read again`() {
        start("anna", active = "anna")
        waitFor("the first read") { kept.known("anna").countdown == 7 }
        // Chosen on another device while this app is behind.
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        countdown = 9
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        waitFor("read again") { kept.known("anna").countdown == 9 }
    }
}
