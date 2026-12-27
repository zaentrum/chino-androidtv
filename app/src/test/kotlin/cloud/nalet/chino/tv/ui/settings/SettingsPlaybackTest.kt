package cloud.nalet.chino.tv.ui.settings

import android.content.Context
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import cloud.nalet.chino.tv.data.AccountSettings
import cloud.nalet.chino.tv.data.AppSettings
import cloud.nalet.chino.tv.data.DeviceSettings
import cloud.nalet.chino.tv.data.KeptPlayback
import cloud.nalet.chino.tv.data.LastKnownInMemory
import cloud.nalet.chino.tv.data.PlaybackChoices
import cloud.nalet.chino.tv.data.PlaybackSettings
import cloud.nalet.chino.tv.data.SettingsStore
import cloud.nalet.chino.tv.data.api.AccountSettingsChange
import cloud.nalet.chino.tv.data.api.AccountSettingsResponse
import cloud.nalet.chino.tv.data.api.ChinoApi
import cloud.nalet.chino.tv.data.api.RequestAccount
import cloud.nalet.chino.tv.data.auth.ActiveChoice
import cloud.nalet.chino.tv.data.telemetry.Telemetry
import cloud.nalet.chino.tv.feedback.BugReporter
import cloud.nalet.chino.tv.feedback.FilePendingReportStore
import cloud.nalet.chino.tv.ui.theme.ChinoTvTheme
import cloud.nalet.chino.tv.ui.theme.ShellScreen
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import retrofit2.HttpException
import retrofit2.Response

/**
 * The settings page over the settings the account keeps (change 16.C34):
 * read as the page opens, the active account's, a change sent for it, and a
 * refused one said.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w960dp-h540dp-xhdpi")
class SettingsPlaybackTest {
    @get:Rule val compose = createComposeRule()

    private val countdowns = mutableMapOf("anna" to 9, "ben" to 11)
    private var refuse = false
    private val patches = mutableListOf<Pair<String, AccountSettingsChange>>()
    private val active = MutableStateFlow<String?>("anna")
    private val offered = MutableStateFlow(true)

    private val api = java.lang.reflect.Proxy.newProxyInstance(
        ChinoApi::class.java.classLoader, arrayOf(ChinoApi::class.java),
    ) { _, method, args ->
        fun answer(account: String) = AccountSettingsResponse(
            audioLanguage = "ja",
            subtitleLanguage = "fr",
            countdownSeconds = countdowns.getValue(account),
        )
        when (method.name) {
            "accountSettings" -> answer((args!![0] as RequestAccount).accountId)
            "changeAccountSettings" -> {
                val change = args!![0] as AccountSettingsChange
                val account = (args[1] as RequestAccount).accountId
                patches += account to change
                if (refuse) throw HttpException(Response.error<Any>(400, """{"error":"countdown_seconds_invalid"}""".toResponseBody()))
                change.countdownSeconds?.let { countdowns[account] = it }
                answer(account)
            }
            "hashCode" -> 0
            "equals" -> false
            "toString" -> "the server"
            else -> throw IllegalStateException("not asked here")
        }
    } as ChinoApi

    private val entry = ViewModelStore()
    private lateinit var viewModel: SettingsViewModel
    private lateinit var playback: PlaybackSettings

    private fun show() {
        val ctx = ApplicationProvider.getApplicationContext<android.app.Application>()
        val prefs = ctx.getSharedPreferences("settings-playback", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val scope = CoroutineScope(Dispatchers.Unconfined)
        playback = PlaybackSettings(
            api = api,
            kept = KeptPlayback(prefs),
            device = MutableStateFlow(DeviceSettings(AppSettings(), PlaybackChoices())),
            scope = scope,
            offered = { offered.value },
            offeredNow = offered,
            accounts = { listOf("anna", "ben") to active.value },
            activeAccounts = active,
            serverSubtitles = { listOf("en", "de") },
            tvLanguage = { "en" },
        )
        val accountSettings = AccountSettings(api, scope, activeChanges = { 0L }, lastKnown = LastKnownInMemory()) {
            ActiveChoice(active.value, 0L)
        }
        viewModel = ViewModelProvider(
            entry,
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T = SettingsViewModel(
                    store = SettingsStore(ctx),
                    telemetry = Telemetry(ctx) { null },
                    bugReporter = BugReporter(api, emptyMap(), FilePendingReportStore(ctx.cacheDir)),
                    serverHost = "media.test",
                    takesReports = { false },
                    subtitleLanguages = { listOf("en", "de") },
                    kindsOffered = { false },
                    kindsOfferedNow = { false },
                    accountSettings = accountSettings,
                    playback = playback,
                ) as T
            },
        )[SettingsViewModel::class.java]
        compose.setContent {
            ChinoTvTheme { ShellScreen { SettingsScreen(viewModel = viewModel, serverHost = "media.test", onZapNav = {}) } }
        }
    }

    private fun exists(text: String, substring: Boolean = false) =
        compose.onAllNodes(hasText(text, substring = substring)).fetchSemanticsNodes().isNotEmpty()

    private fun waitFor(done: () -> Boolean) = compose.waitUntil(timeoutMillis = 10_000) {
        shadowOf(android.os.Looper.getMainLooper()).idle()
        done()
    }

    @Test
    fun `opened, it shows what the account has, and another account chosen brings its own`() {
        show()
        waitFor { exists("9 s") }
        // A language the server's list lacks shows as set.
        assertEquals(true, exists("Japanese"))
        assertEquals(true, exists("French"))
        active.value = "ben"
        // The app reads an account as it is chosen (PlaybackSettingsWiringTest).
        playback.refresh()
        waitFor { exists("11 s") }
    }

    @Test
    fun `a change is sent for the account shown, and a refused one goes back and is said`() {
        show()
        waitFor { exists("9 s") }
        compose.runOnIdle { viewModel.setCountdownSec(10) }
        waitFor { exists("10 s") }
        assertEquals(listOf("anna" to AccountSettingsChange(countdownSeconds = 10)), patches)
        assertEquals(false, exists(LISTS_BY_KIND_SAVE_FAILED, substring = true))
        refuse = true
        compose.runOnIdle { viewModel.setCountdownSec(4) }
        waitFor { exists(LISTS_BY_KIND_SAVE_FAILED, substring = true) }
        waitFor { exists("10 s") }
    }

    @Test
    fun `a server without the settings leaves the change to the TV`() {
        offered.value = false
        show()
        compose.runOnIdle { viewModel.setCountdownSec(8) }
        val own = SettingsStore(ApplicationProvider.getApplicationContext())
        waitFor { runBlocking { own.flow.first() }.countdownSec == 8 }
        assertEquals(emptyList<Any>(), patches)
    }
}
