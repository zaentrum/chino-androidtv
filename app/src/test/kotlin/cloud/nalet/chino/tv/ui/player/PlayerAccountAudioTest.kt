package cloud.nalet.chino.tv.ui.player

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.media3.common.C
import androidx.media3.common.Player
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

    /** A commentary first, then the plain track of its language, each with
     *  a 5.1 companion, and a German dub that is the file's default. */
    private val withCommentary = screen.let {
        fun rendition(name: String, language: String, channels: Int, default: String = "NO") =
            "#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"a\",NAME=\"$name\",LANGUAGE=\"$language\"," +
                "DEFAULT=$default,AUTOSELECT=YES,CHANNELS=\"$channels\",URI=\"audio.m3u8\""
        listOf(
            "#EXTM3U",
            "#EXT-X-VERSION:7",
            "#EXT-X-INDEPENDENT-SEGMENTS",
            rendition("English · Commentary", "en", 2),
            rendition("English 5.1", "en", 6),
            rendition("English", "en", 2),
            rendition("German", "de", 2, default = "YES"),
            "#EXT-X-STREAM-INF:BANDWIDTH=2000000,RESOLUTION=1280x720,CODECS=\"avc1.64001f,mp4a.40.2\",AUDIO=\"a\"",
            "video.m3u8",
            "",
        ).joinToString("\n")
    }

    private val plainMarked = listOf(
        InfoAudio("eng", name = "English · Commentary"),
        InfoAudio("eng", original = true, name = "English 5.1"),
        InfoAudio("eng", original = true, name = "English"),
        InfoAudio("ger", name = "German"),
    )

    /** The NAME of the audio rendition a player plays. */
    private fun Player.audioName(): String? = currentTracks.groups
        .firstOrNull { it.type == C.TRACK_TYPE_AUDIO && it.isSelected }
        ?.getTrackFormat(0)?.label

    @Test
    fun `original plays the plain track though a commentary of its language comes first`() {
        screen.master = withCommentary
        val vm = play("original", plainMarked)
        val player = screen.player()
        // Stereo out: of the two marked ones the stereo one.
        screen.waitFor("the plain track") { player.audioName() == "English" }
        // A new load whose play info fails keeps to it.
        screen.infoFails = true
        val before = (vm.state.value as PlayerUiState.Ready).reloadKey
        compose.runOnIdle { vm.recoverFromError(2_400_000, httpStatus = 401) }
        val again = screen.player(after = player)
        screen.waitFor("the new load") { (vm.state.value as? PlayerUiState.Ready)?.reloadKey != before }
        screen.waitFor("the plain track again") { again.audioName() == "English" }
    }

    @Test
    fun `a new load that marks more tracks has Original pick among them`() {
        // A TV: Media3 holds no other device to the output's channels.
        org.robolectric.Shadows.shadowOf(compose.activity.getSystemService(android.app.UiModeManager::class.java))
            .setCurrentModeType(android.content.res.Configuration.UI_MODE_TYPE_TELEVISION)
        // Stereo out: the master has no 5.1 track, and the stereo one is marked.
        screen.master = withCommentary.lines().filterNot { "English 5.1" in it }.joinToString("\n")
        val vm = play("original", plainMarked.filterNot { it.name == "English 5.1" })
        val player = screen.player()
        screen.waitFor("the plain track") { player.audioName() == "English" }
        // The output changed: the next load is served the 5.1 one too.
        screen.surround = true
        screen.master = withCommentary
        screen.infoAudio = plainMarked
        compose.runOnIdle { vm.recoverFromError(2_400_000, httpStatus = 401) }
        val again = screen.player(after = player)
        screen.waitFor("the 5.1 track") { again.audioName() == "English 5.1" }
    }

    @Test
    fun `a commentary picked in the menu plays with Original set`() {
        screen.master = withCommentary
        play("original", plainMarked)
        val player = screen.player()
        screen.waitFor("the plain track") { player.audioName() == "English" }
        screen.ok("Audio track")
        screen.ok("English · Commentary")
        screen.waitFor("the commentary") { player.audioName() == "English · Commentary" }
    }

    @Test
    fun `a language of the viewer's own is not held to the original's marks`() {
        screen.master = withCommentary
        play("de", plainMarked)
        val player = screen.player()
        screen.waitFor("German") { player.audioName() == "German" }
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
