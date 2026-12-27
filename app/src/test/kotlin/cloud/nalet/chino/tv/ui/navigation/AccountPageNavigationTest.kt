package cloud.nalet.chino.tv.ui.navigation

import android.app.Application
import android.content.Context
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import cloud.nalet.chino.tv.data.AppContainer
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
 * The app's own navigation from settings (changes 16.C8, 16.C13): sign out on
 * the account page takes the account off the TV, and BACK from a page a row
 * or a button opened returns the focus to it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w960dp-h540dp-xhdpi")
class AccountPageNavigationTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val ctx = ApplicationProvider.getApplicationContext<Context>()

    private val server = HeaderServer { seen ->
        val path = seen.path.substringBefore('?')
        when {
            path == "/api/config" -> Reply(200, """{"features":{}}""")
            // What home can't do without; the rest it reads is left unanswered.
            path == "/api/v1/items" -> Reply(200, """{"items":[]}""")
            path == "/api/v1/me/stream-token" -> Reply(200, """{"stream_token":"t"}""")
            else -> Reply(404)
        }
    }

    private val accounts = AccountStore(
        ctx.getSharedPreferences("account-page-navigation", Context.MODE_PRIVATE).also { it.edit().clear().commit() },
    )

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

    private val clickable = SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick)

    private fun shows(matcher: SemanticsMatcher) =
        compose.onAllNodes(matcher and clickable).fetchSemanticsNodes().size == 1

    private fun click(what: String, matcher: SemanticsMatcher) {
        try {
            waitFor(what) { shows(matcher) }
        } catch (e: IllegalStateException) {
            throw AssertionError(
                "$what: " + compose.onAllNodes(SemanticsMatcher("any") { true }).fetchSemanticsNodes()
                    .map { it.config.toString() } + " asked " + server.seen,
            )
        }
        compose.onNode(matcher and clickable).performSemanticsAction(SemanticsActions.OnClick)
    }

    private fun focused(what: String, matcher: SemanticsMatcher) = waitFor("the focus on $what") {
        runCatching { compose.onNode(matcher and clickable).assertIsFocused() }.isSuccess
    }

    private fun back() = compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }

    private fun openSettings() {
        runBlocking {
            ServerConfigStore(ctx).save(
                ServerConfig(baseUrl = "${server.origin}/api/", issuer = "${server.origin}/realms/test", clientId = "chino-tv"),
            )
            accounts.addOrUpdate(
                Account(
                    id = "anna", displayName = "anna", email = "", accessToken = "anna-token",
                    refreshToken = "refresh", expiresAtEpochMillis = Long.MAX_VALUE, lastUsedAt = 0,
                ),
                setActive = true,
            )
        }
        val container = AppContainer(ctx, accounts)
        compose.mainClock.autoAdvance = false
        compose.setContent {
            ChinoTvTheme {
                Remote()
                ChinoTvNavHost(container)
            }
        }
        click("the rail's settings", hasContentDescription("Settings") or hasText("Settings"))
    }

    private fun signedIn() = accounts.snapshotBlocking().accounts.map { it.id }

    @Test
    fun `16_C13 sign out on the account page takes the account off the TV`() {
        openSettings()
        click("the account row", hasText("anna"))
        assertEquals(listOf("anna"), signedIn())
        click("sign out", hasText("sign out"))
        waitFor("signed out") { signedIn().isEmpty() }
    }

    @Test
    fun `16_C13 BACK from delete account returns the focus to delete account`() {
        openSettings()
        click("the account row", hasText("anna"))
        focused("sign out", hasText("sign out"))
        click("delete account", hasText("delete account"))
        waitFor("delete account's screen") { !shows(hasText("sign out")) && shows(hasText("cancel")) }
        back()
        focused("delete account", hasText("delete account"))
    }

    @Test
    fun `16_C8 BACK from the privacy policy returns the focus to its row`() {
        openSettings()
        click("the privacy row", hasText("Privacy policy"))
        waitFor("the policy") { !shows(hasText("Privacy policy")) }
        back()
        focused("the privacy row", hasText("Privacy policy"))
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Composable
    private fun Remote() {
        val inputMode = LocalInputModeManager.current
        LaunchedEffect(Unit) { inputMode.requestInputMode(InputMode.Keyboard) }
    }
}
