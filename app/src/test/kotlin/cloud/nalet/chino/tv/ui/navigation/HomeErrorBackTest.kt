package cloud.nalet.chino.tv.ui.navigation

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.test.core.app.ApplicationProvider
import cloud.nalet.chino.tv.data.UserFlagsRepository
import cloud.nalet.chino.tv.data.api.ChinoApi
import cloud.nalet.chino.tv.data.api.RetrofitFactory
import cloud.nalet.chino.tv.data.auth.Account
import cloud.nalet.chino.tv.data.auth.AccountStore
import cloud.nalet.chino.tv.data.auth.OidcDeviceClient
import cloud.nalet.chino.tv.data.auth.StreamTokenManager
import cloud.nalet.chino.tv.data.auth.TokenManager
import cloud.nalet.chino.tv.data.telemetry.Telemetry
import cloud.nalet.chino.tv.ui.library.LibraryScreen
import cloud.nalet.chino.tv.ui.library.LibraryViewModel
import cloud.nalet.chino.tv.ui.theme.ChinoTvTheme
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * A TV with one account and a sign-in service that no longer knows the app
 * (issue 96): every renewal is answered 401 `invalid_client`, which ends no
 * sign-in, so home can't load. BACK there leads to who's watching. The home is
 * the app's own, on the account store, the token manager and the client the
 * app builds, against a provider and a chino-api on the loopback.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w960dp-h540dp-xhdpi")
class HomeErrorBackTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val store = AccountStore(
        context.getSharedPreferences("home-error-back-test", Context.MODE_PRIVATE)
            .also { it.edit().clear().commit() },
    )

    /** Holds the sign-in service's answers back until it is let go. */
    private val answer = CountDownLatch(1)

    private val socket = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
    private val server = thread(isDaemon = true) {
        while (!socket.isClosed) {
            val conn = runCatching { socket.accept() }.getOrNull() ?: break
            thread(isDaemon = true) {
                conn.use { c ->
                    val reader = BufferedReader(InputStreamReader(c.getInputStream()))
                    val path = (reader.readLine() ?: return@use).split(' ')[1]
                    while (!reader.readLine().isNullOrEmpty()) Unit
                    // The sign-in service refuses the app; chino-api takes no
                    // token that has run out.
                    val body = if (path == "/token") {
                        answer.await(30, TimeUnit.SECONDS)
                        """{"error":"invalid_client"}"""
                    } else {
                        "{}"
                    }
                    c.getOutputStream().apply {
                        write(
                            ("HTTP/1.1 401 Unauthorized\r\nContent-Type: application/json\r\n" +
                                "Content-Length: ${body.length}\r\nConnection: close\r\n\r\n$body").toByteArray(),
                        )
                        flush()
                    }
                }
            }
        }
    }
    private val base = "http://127.0.0.1:${socket.localPort}"

    private val tokens = TokenManager(
        store,
        OidcDeviceClient("$base/device", "$base/token", "$base/userinfo", "tv"),
    )
    private val api = RetrofitFactory.create(
        baseUrl = "$base/api/",
        tokenProvider = tokens::validAccessTokenBlocking,
        forceRefresh = tokens::forceRefreshBlocking,
        accounts = tokens,
    ).create(ChinoApi::class.java)

    private lateinit var nav: NavHostController

    @After
    fun stop() {
        answer.countDown()
        socket.close()
    }

    /** The one account, its access token run out, and the app on its home. */
    private fun host() {
        runBlocking {
            store.addOrUpdate(
                Account(
                    id = "parent", displayName = "Parent", email = "", accessToken = "access-of-parent",
                    refreshToken = "refresh-of-parent", expiresAtEpochMillis = 1, lastUsedAt = 0,
                ),
                setActive = true,
            )
        }
        val boot = store.snapshotBlocking()
        val start = startDestination(serverConfigured = true, boot)
        assertEquals(Routes.LIBRARY, start)
        compose.setContent {
            nav = rememberNavController()
            ChinoTvTheme {
                AccountNavHost(nav, store, boot, startDestination = start, forgetAccount = {}) {
                    composable(Routes.SERVER) {}
                    composable(Routes.AUTH) {}
                    composable(Routes.LIBRARY) {
                        val vm: LibraryViewModel = viewModel(
                            factory = viewModelFactory {
                                initializer {
                                    LibraryViewModel(
                                        api = api,
                                        streamTokens = StreamTokenManager(api) { store.activeChoiceBlocking() },
                                        telemetry = Telemetry(context) { null },
                                        baseUrl = base,
                                        userFlags = UserFlagsRepository(api, activeChanges = store::activeChangesNow) {
                                            store.activeChoiceBlocking()
                                        },
                                        openedFor = { "parent" },
                                    )
                                }
                            },
                        )
                        LibraryScreen(viewModel = vm, onZap = {}, onErrorBack = homeErrorBack(nav))
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun waitForTheError() {
        answer.countDown()
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("Can't reach the server.", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        compose.waitForIdle()
    }

    /** Whether the app takes the remote's BACK; else it leaves the app. */
    private fun takesBack() = compose.runOnIdle { compose.activity.onBackPressedDispatcher.hasEnabledCallbacks() }

    private fun pressBack() {
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    private fun assertAloneAt(route: String) {
        compose.waitUntil(5_000) { nav.currentDestination?.route == route && nav.previousBackStackEntry == null }
        compose.waitForIdle()
    }

    @Test
    fun `issue 96 BACK on home's error screen opens who's watching, where removing the one account leads to sign-in`() {
        host()
        // While home loads, BACK is the system's.
        assertFalse(takesBack())
        waitForTheError()
        pressBack()
        assertAloneAt(Routes.PICKER)
        // The refusal of the app ended no sign-in.
        assertEquals("refresh-of-parent", store.accountBlocking("parent")?.refreshToken)
        assertEquals("parent", store.snapshotBlocking().activeAccount?.id)
        // Who's watching is all there is: BACK leaves the app, not back to the
        // home that can't load.
        assertFalse(takesBack())
        compose.onNode(hasText("Parent") and hasClickAction()).performTouchInput { longClick() }
        compose.onNode(hasText("remove account") and hasClickAction() and isEnabled())
            .performSemanticsAction(SemanticsActions.OnClick)
        assertAloneAt(Routes.AUTH)
        assertNull(store.accountBlocking("parent"))
    }
}
