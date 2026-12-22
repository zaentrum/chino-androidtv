package cloud.nalet.chino.tv.ui.navigation

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import cloud.nalet.chino.tv.data.auth.Account
import cloud.nalet.chino.tv.data.auth.AccountStore
import kotlinx.coroutines.runBlocking
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performSemanticsAction
import cloud.nalet.chino.tv.data.LocalServer
import cloud.nalet.chino.tv.data.auth.OidcDeviceClient
import cloud.nalet.chino.tv.data.telemetry.Telemetry
import cloud.nalet.chino.tv.ui.auth.AuthUiState
import cloud.nalet.chino.tv.ui.auth.AuthViewModel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Where sign-in's change server goes (3.4.1, 3.4.3, change 3.C23): with an
 * account on the TV to the same change of server settings' change server
 * opens; with nobody on it to the first run's connect; and from who's
 * watching there is no change server at all. The sign-in stands in as a
 * box that presses the change server [signInChangeServer] gives it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w960dp-h540dp-xhdpi")
class SignInChangeServerTest {
    @get:Rule val compose = createComposeRule()

    private lateinit var nav: NavHostController
    private var given: (() -> Unit)? = null

    private fun host(start: String, accountsOnDevice: Boolean) {
        compose.setContent {
            nav = rememberNavController()
            NavHost(nav, startDestination = start) {
                for (route in listOf(Routes.SERVER, Routes.SERVER_CHANGE)) composable(route) {}
                composable(Routes.PICKER) {
                    Box(Modifier.size(40.dp).semantics { contentDescription = "add an account" }.clickable { nav.navigate(Routes.AUTH) })
                }
                composable(Routes.AUTH) {
                    val change = signInChangeServer(nav, accountsOnDevice)
                    given = change
                    Box(Modifier.size(40.dp).semantics { contentDescription = "sign in" }.clickable { change?.invoke() })
                }
            }
        }
        compose.waitForIdle()
    }

    private val store = AccountStore(
        ApplicationProvider.getApplicationContext<Context>()
            .getSharedPreferences("sign-in-change-server-test", Context.MODE_PRIVATE)
            .also { it.edit().clear().commit() },
    )

    /** A sign-in that answers "not yet" to every ask about the code. */
    private val server = LocalServer { method, path ->
        when {
            method == "POST" && path.endsWith("/device") ->
                200 to """{"device_code":"device-1","user_code":"WDJB-MJHT",""" +
                    """"verification_uri":"https://auth.example.com/device","expires_in":600,"interval":5}"""
            method == "POST" && path.endsWith("/token") -> 400 to """{"error":"authorization_pending"}"""
            else -> null
        }
    }

    @After fun stop() = server.stop()

    private val signIn by lazy {
        AuthViewModel(
            OidcDeviceClient("${server.origin}/device", "${server.origin}/token", "${server.origin}/userinfo", "chino"),
            store,
            Telemetry(ApplicationProvider.getApplicationContext()) { null },
        )
    }

    /** The app's sign-in route on the account store, which starts from an
     *  empty snapshot and follows the store; its change server pressed. */
    private fun hostOnStore() {
        compose.setContent {
            nav = rememberNavController()
            NavHost(nav, startDestination = Routes.AUTH) {
                for (route in listOf(Routes.SERVER, Routes.SERVER_CHANGE)) composable(route) {}
                composable(Routes.AUTH) {
                    SignInRoute(
                        nav = nav,
                        viewModel = signIn,
                        accounts = store,
                        initial = AccountStore.Snapshot(emptyList(), null),
                        serverName = "media.example.com",
                        onAuthenticated = {},
                    )
                }
            }
        }
        compose.waitForIdle()
    }

    @Test
    fun `3_C23 an account in the store makes sign in's change server the change of server`() {
        runBlocking {
            store.addOrUpdate(
                Account(
                    id = "u-1", displayName = "Viewer", email = "", accessToken = "access", refreshToken = null,
                    expiresAtEpochMillis = 0, lastUsedAt = 0,
                ),
                setActive = true,
            )
        }
        hostOnStore()
        pressChangeServer()
        compose.waitForIdle()
        assertEquals(Routes.SERVER_CHANGE, route())
    }

    @Test
    fun `an empty store makes sign in's change server the first run's connect`() {
        hostOnStore()
        pressChangeServer()
        compose.waitForIdle()
        assertEquals(Routes.SERVER, route())
    }

    private fun pressChangeServer() {
        // The code comes off the main thread and is handed back to it: under
        // Robolectric that runs only when the main thread is idled, and
        // waiting alone doesn't.
        compose.waitUntil(10_000) {
            shadowOf(Looper.getMainLooper()).idle()
            signIn.state.value is AuthUiState.WaitingForUser
        }
        compose.onNode(hasClickAction() and hasAnyDescendant(hasText("change server")), useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
    }

    private fun route() = nav.currentBackStackEntry?.destination?.route

    @Test
    fun `3_C23 with an account on the TV change server is the change of server`() {
        host(start = Routes.AUTH, accountsOnDevice = true)
        compose.onNode(hasContentDescription("sign in")).performClick()
        compose.waitForIdle()
        assertEquals(Routes.SERVER_CHANGE, route())
    }

    @Test
    fun `with nobody on the TV change server is the first run's connect`() {
        host(start = Routes.AUTH, accountsOnDevice = false)
        compose.onNode(hasContentDescription("sign in")).performClick()
        compose.waitForIdle()
        assertEquals(Routes.SERVER, route())
    }

    @Test
    fun `sign in opened from who's watching has no change server`() {
        host(start = Routes.PICKER, accountsOnDevice = true)
        compose.onNode(hasContentDescription("add an account")).performClick()
        compose.waitForIdle()
        assertEquals(Routes.AUTH, route())
        assertNull(given)
    }
}
