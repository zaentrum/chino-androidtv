package cloud.nalet.chino.tv.ui.player

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import cloud.nalet.chino.tv.data.AppSettings
import cloud.nalet.chino.tv.data.DeviceSettings
import cloud.nalet.chino.tv.data.KeptPlayback
import cloud.nalet.chino.tv.data.PlaybackChoices
import cloud.nalet.chino.tv.data.PlaybackSettings
import cloud.nalet.chino.tv.data.api.AccountSettingsResponse
import cloud.nalet.chino.tv.data.api.ChinoApi
import cloud.nalet.chino.tv.data.api.InfoAudio
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The audio a title plays by the account's setting (change 16.C34): the
 * original is the language the play info marks, the file's default track
 * where it marks none, and what is playing keeps its track when another
 * answer comes. The player's own screen and ExoPlayer; its master has an
 * English track, the default, and a German one.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w960dp-h540dp-xhdpi")
class PlayerAccountAudioTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val screen by lazy { PlayerOnScreen(compose) }

    /** The audio the account keeps on the server. */
    @Volatile private var audio: String? = null

    private val server = java.lang.reflect.Proxy.newProxyInstance(
        ChinoApi::class.java.classLoader, arrayOf(ChinoApi::class.java),
    ) { _, method, _ ->
        check(method.name == "accountSettings") { "not asked here: ${method.name}" }
        AccountSettingsResponse(audioLanguage = audio)
    } as ChinoApi

    private val settings by lazy {
        val prefs = compose.activity.getSharedPreferences("player-audio", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        PlaybackSettings(
            api = server,
            kept = KeptPlayback(prefs),
            device = MutableStateFlow(DeviceSettings(AppSettings(), PlaybackChoices())),
            scope = CoroutineScope(Dispatchers.Unconfined),
            offered = { true },
            offeredNow = MutableStateFlow(true),
            accounts = { listOf("viewer") to "viewer" },
            activeAccounts = MutableStateFlow("viewer"),
            serverSubtitles = { emptyList() },
            tvLanguage = { "en" },
        )
    }

    @Before
    fun decoders() = screen.decoders()

    @After
    fun stop() = screen.stop()

    private fun read() = runBlocking { settings.refresh().join() }

    private fun play(setting: String?, marked: List<InfoAudio>): PlayerViewModel {
        audio = setting
        read()
        screen.infoAudio = marked
        screen.playbackSettings = settings
        val vm = screen.viewModel()
        screen.show { PlayerScreen(viewModel = vm) }
        return vm
    }

    private val germanOriginal = listOf(InfoAudio("eng"), InfoAudio("ger", original = true))

    @Test
    fun `original plays the track in the title's original language`() {
        play("original", germanOriginal)
        val player = screen.player()
        screen.waitFor("German") { player.audioLanguage() == "de" }
    }

    @Test
    fun `original plays the file's default track where none is marked`() {
        play("original", listOf(InfoAudio("eng"), InfoAudio("ger")))
        assertEquals("en", screen.player().audioLanguage())
    }

    @Test
    fun `the account's language plays, whatever the original is`() {
        play("de", listOf(InfoAudio("eng", original = true), InfoAudio("ger")))
        val player = screen.player()
        screen.waitFor("German") { player.audioLanguage() == "de" }
    }

    @Test
    fun `a reload whose play info fails keeps the original's audio`() {
        val vm = play("original", germanOriginal)
        val player = screen.player()
        screen.waitFor("German") { player.audioLanguage() == "de" }
        screen.infoFails = true
        val before = (vm.state.value as PlayerUiState.Ready).reloadKey
        compose.runOnIdle { vm.recoverFromError(2_400_000, httpStatus = 401) }
        val again = screen.player(after = player)
        screen.waitFor("the new load") { (vm.state.value as? PlayerUiState.Ready)?.reloadKey != before }
        screen.waitFor("German again") { again.audioLanguage() == "de" }
        assertEquals("ger", (vm.state.value as PlayerUiState.Ready).originalLanguage)
    }

    @Test
    fun `a subtitle list that arrives after the title started changes nothing for it`() {
        val vm = play("original", germanOriginal)
        val player = screen.player()
        assertEquals("off", (vm.state.value as PlayerUiState.Ready).subtitlePreference)
        screen.subtitleLanguages = listOf("en")
        val before = (vm.state.value as PlayerUiState.Ready).reloadKey
        compose.runOnIdle { vm.recoverFromError(2_400_000, httpStatus = 401) }
        screen.player(after = player)
        screen.waitFor("the new load") { (vm.state.value as? PlayerUiState.Ready)?.reloadKey != before }
        assertEquals("off", (vm.state.value as PlayerUiState.Ready).subtitlePreference)
    }

    @Test
    fun `a playing title keeps its audio and subtitles when another answer comes`() {
        val vm = play("de", emptyList())
        val player = screen.player()
        screen.waitFor("German") { player.audioLanguage() == "de" }
        val before = vm.state.value as PlayerUiState.Ready
        audio = "en"
        read()
        screen.waitFor("the answer taken up") { runBlocking { settings.now("viewer", emptyList()) }.preferredAudioLang == "en" }
        assertEquals(before, vm.state.value)
        assertEquals("de", player.audioLanguage())
        // A new load of the same title goes by what it started with.
        compose.runOnIdle { vm.recoverFromError(2_400_000, httpStatus = 401) }
        val again = screen.player(after = player)
        screen.waitFor("German again") { again.audioLanguage() == "de" }
        assertEquals("de", (vm.state.value as PlayerUiState.Ready).audioPreference)
    }
}
