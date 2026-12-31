package cloud.nalet.chino.tv.data.devices

import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Looper
import android.view.KeyEvent
import androidx.test.core.app.ApplicationProvider
import cloud.nalet.chino.tv.ChinoTvApp
import cloud.nalet.chino.tv.MainActivity
import cloud.nalet.chino.tv.data.AppContainer
import cloud.nalet.chino.tv.data.ServerConfig
import cloud.nalet.chino.tv.data.ServerConfigStore
import cloud.nalet.chino.tv.data.SettingsStore
import cloud.nalet.chino.tv.data.addons.HeaderServer
import cloud.nalet.chino.tv.data.addons.Reply
import cloud.nalet.chino.tv.data.auth.Account
import cloud.nalet.chino.tv.data.auth.AccountStore
import cloud.nalet.chino.tv.data.play.PlayReport
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * A person's own devices as the app's graph builds it (change 14.C16): the
 * connection stands while the app is in front, for the account chosen and with
 * its bearer, an ask on it reaches the player on the screen, and a play
 * session says more to such a server.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class DevicesWiringTest {
    private val ctx = ApplicationProvider.getApplicationContext<Context>()

    /** The server moves titles between the person's devices. */
    @Volatile private var moves = false

    /** What the connection asks of the TV. */
    @Volatile private var asks = """"do":"pause""""

    /** When it was asked, by the server's clock. */
    @Volatile private var askMadeAt = SERVER_TIME

    /** What the answer about a title waits for. */
    @Volatile private var item: CountDownLatch? = null

    private val server = HeaderServer { seen ->
        when {
            seen.path == "/api/v1/items/t1" -> {
                item?.await(20, TimeUnit.SECONDS)
                Reply(404)
            }
            seen.path == "/api/config" -> Reply(200, """{"features":{"devices":true,"device_moves":$moves}}""")
            // A stream that says its piece and ends: the app comes again.
            seen.path == "/api/v1/me/devices/connect" -> Reply(200, hello() + ask("q1", asks, askMadeAt))
            seen.path.startsWith("/api/v1/me/devices/asks/") -> Reply(204, "")
            seen.path == "/api/v1/play/sessions" -> Reply(201, """{"id":"s1","stream":"pass-1","beatSeconds":30}""")
            seen.path == "/api/v1/play/sessions/s1/beat" -> Reply(204, "")
            else -> Reply(404)
        }
    }

    private val accounts = AccountStore(
        ctx.getSharedPreferences("devices-wiring-accounts", Context.MODE_PRIVATE).also { it.edit().clear().commit() },
    )

    private fun account(id: String) = Account(
        id = id, displayName = id, email = "", accessToken = "$id-token",
        refreshToken = "refresh", expiresAtEpochMillis = Long.MAX_VALUE, lastUsedAt = 0,
    )

    init {
        runBlocking {
            ServerConfigStore(ctx).save(
                ServerConfig(baseUrl = "${server.origin}/api/", issuer = "${server.origin}/realms/test", clientId = "chino-tv"),
            )
            accounts.addOrUpdate(account("ben"))
            accounts.addOrUpdate(account("anna"), setActive = true)
        }
    }

    @After
    fun stop() {
        // The TV's own settings are one for the whole run.
        runBlocking { SettingsStore(ctx).setShownOnDevices(true) }
        server.stop()
    }

    private fun waitFor(what: String, done: () -> Boolean) {
        val end = System.nanoTime() + 10_000_000_000
        while (!done()) {
            check(System.nanoTime() < end) { "$what: not done in 10 s, asked: ${server.seen.map { it.path }}" }
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
            // The TV's own clock runs on, as a real one does.
            ShadowSystemClock.advanceBy(Duration.ofMillis(10))
        }
    }

    private fun connects() = server.seen.filter { it.path == "/api/v1/me/devices/connect" }

    /** The answer to a `start`, as the TV stands. */
    private fun answerToAStart(looked: Boolean): String {
        moves = true
        asks = """"do":"start","itemId":"t1""""
        // A start holds 20 seconds, not the 3 of a press.
        askMadeAt = SERVER_TIME + 17_000
        val container = AppContainer(ctx, accounts)
        container.front.resumed = looked
        container.front.focused = looked
        container.appIsInFront(true)
        waitFor("the answer") { server.seen.any { it.path == "/api/v1/me/devices/asks/q1" } }
        val body = connects().first().body
        assertTrue(body, """"start"""" in body && """"handover"""" in body)
        container.appIsInFront(false)
        return server.seen.first { it.path == "/api/v1/me/devices/asks/q1" }.body
    }

    @Test
    fun `where the server moves titles it says start and handover, and starts nothing while it isn't looked at`() {
        assertEquals("""{"done":false,"reason":"not_now"}""", answerToAStart(looked = false))
        assertTrue(server.seen.none { it.path == "/api/v1/items/t1" })
    }

    @Test
    fun `looked at, it asks whether the account can have the title first`() {
        assertEquals("""{"done":false,"reason":"title_not_found"}""", answerToAStart(looked = true))
    }

    @Test
    fun `under a dialog that asks something nothing is started`() {
        val gone = AskingDialogs.shown()
        try {
            assertEquals("""{"done":false,"reason":"not_now"}""", answerToAStart(looked = true))
            assertTrue(server.seen.none { it.path == "/api/v1/items/t1" })
        } finally {
            gone()
        }
    }

    @Test
    @Config(application = ChinoTvApp::class)
    fun `MainActivity gives a start the remote's keys first`() {
        moves = true
        asks = """"do":"start","itemId":"t1""""
        askMadeAt = SERVER_TIME + 17_000
        val look = CountDownLatch(1)
        item = look
        val container = AppContainer(ctx, accounts)
        ChinoTvApp::class.java.getDeclaredField("container").apply { isAccessible = true }.set(ctx as ChinoTvApp, container)
        val activity = Robolectric.buildActivity(MainActivity::class.java).create()
        container.front.resumed = true
        container.front.focused = true
        container.appIsInFront(true)
        // The title is being looked at: a start is under way.
        waitFor("the look") { server.seen.any { it.path == "/api/v1/items/t1" } }
        fun key(action: Int, repeat: Int) =
            activity.get().dispatchKeyEvent(KeyEvent(0L, 0L, action, KeyEvent.KEYCODE_DPAD_CENTER, repeat))

        assertTrue("held since before", key(KeyEvent.ACTION_DOWN, repeat = 4))
        assertTrue("its release", key(KeyEvent.ACTION_UP, repeat = 0))
        assertTrue("a press", key(KeyEvent.ACTION_DOWN, repeat = 0))
        look.countDown()
        waitFor("the answer") { server.seen.any { it.path == "/api/v1/me/devices/asks/q1" } }

        assertEquals("""{"done":false,"reason":"not_now"}""", server.seen.first { it.path == "/api/v1/me/devices/asks/q1" }.body)
        container.appIsInFront(false)
    }

    @Test
    @Config(application = ChinoTvApp::class)
    fun `no title is started under the screen saver`() {
        val app = ctx as ChinoTvApp
        val front = app.container.front
        front.resumed = true
        front.focused = true
        fun says(action: String) {
            app.sendBroadcast(Intent(action).setPackage(app.packageName))
            shadowOf(Looper.getMainLooper()).idle()
        }
        assertTrue(front.canStart())

        says(Intent.ACTION_DREAMING_STARTED)
        assertFalse(front.canStart())

        says(Intent.ACTION_DREAMING_STOPPED)
        assertTrue(front.canStart())
    }

    @Test
    fun `in front it connects as the account chosen and does what is asked, put away it closes`() {
        val container = AppContainer(ctx, accounts)
        container.askedPlayers.take { _, _ -> AskAnswer.done("paused", 7) }
        assertEquals(0, connects().size)

        container.appIsInFront(true)
        waitFor("connected") { connects().isNotEmpty() }
        val first = connects().first()
        assertEquals("Bearer anna-token", first.headers["authorization"])
        assertTrue(first.body, """"client":"chino-androidtv """ in first.body)
        assertTrue(first.body, """"kind":"tv"""" in first.body)
        assertTrue(first.body, """"shown":true""" in first.body)

        waitFor("the answer") { server.seen.any { it.path == "/api/v1/me/devices/asks/q1" } }
        val answer = server.seen.first { it.path == "/api/v1/me/devices/asks/q1" }
        assertEquals("""{"done":true,"state":"paused","positionSec":7}""", answer.body)

        runBlocking { accounts.setActive("ben") }
        waitFor("the other account's") { connects().any { it.headers["authorization"] == "Bearer ben-token" } }

        container.appIsInFront(false)
        Thread.sleep(500)
        val stood = connects().size
        // Longer than the first pauses: none comes any more.
        Thread.sleep(2_500)
        assertEquals(stood, connects().size)
    }

    @Test
    fun `a play session says more to a server that has devices`() {
        val container = AppContainer(ctx, accounts)
        container.appIsInFront(true)
        waitFor("the server's word") { container.serverFeatures.devicesNow.value }

        val session = container.playSessions.play("t1", null) { null }
        runBlocking { session.settled() }
        session.report(PlayReport(paused = true, positionSec = 3, durationSec = 100))

        waitFor("the beat") {
            server.seen.any { it.path == "/api/v1/play/sessions/s1/beat" && """"durationSec":100""" in it.body }
        }
        // The connection and the session name one device: what plays is shown
        // at the device that is asked.
        waitFor("connected") { connects().isNotEmpty() }
        val opened = server.seen.first { it.path == "/api/v1/play/sessions" }.body
        assertEquals(deviceOf(opened), deviceOf(connects().first().body))
        container.appIsInFront(false)
        session.close()
    }

    private fun deviceOf(body: String) =
        checkNotNull(Regex(""""device":\{"id":"([^"]+)"""").find(body)) { body }.groupValues[1]

    @Test
    fun `Show on my other devices switched off is what the connection says`() {
        runBlocking { SettingsStore(ctx).setShownOnDevices(false) }
        val container = AppContainer(ctx, accounts)

        container.appIsInFront(true)
        waitFor("connected") { connects().isNotEmpty() }
        container.appIsInFront(false)

        val body = connects().first().body
        assertTrue(body, """"shown":false""" in body)
    }

    @Test
    @Config(application = ChinoTvApp::class)
    fun `MainActivity resumed with its window focused is an app that is looked at`() {
        val app = ctx as ChinoTvApp
        val container = AppContainer(ctx, accounts)
        ChinoTvApp::class.java.getDeclaredField("container").apply { isAccessible = true }.set(app, container)
        val activity = Robolectric.buildActivity(MainActivity::class.java).create().start().resume()

        activity.get().onWindowFocusChanged(true)
        assertTrue(container.front.canStart())
        // Another window over it has the focus.
        activity.get().onWindowFocusChanged(false)
        assertFalse(container.front.canStart())
        activity.get().onWindowFocusChanged(true)
        activity.pause()
        assertFalse(container.front.canStart())
        activity.stop()
    }

    @Test
    @Config(application = ChinoTvApp::class)
    fun `MainActivity started is the app in front, stopped is the app put away`() {
        val app = ctx as ChinoTvApp
        ChinoTvApp::class.java.getDeclaredField("container").apply { isAccessible = true }
            .set(app, AppContainer(ctx, accounts))
        // Made and started, never shown: no screen is drawn for this.
        val activity = Robolectric.buildActivity(MainActivity::class.java).create()

        activity.start()
        waitFor("connected") { connects().isNotEmpty() }
        activity.stop()
        Thread.sleep(500)
        val stood = connects().size
        // Longer than the first pauses: none comes any more.
        val end = System.nanoTime() + 2_500_000_000
        waitFor("a while") { System.nanoTime() > end }

        assertEquals(stood, connects().size)
    }
}
