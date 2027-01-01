package cloud.nalet.chino.tv.ui.player

import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.media3.common.C
import androidx.media3.common.Player
import cloud.nalet.chino.tv.data.api.InfoAudio
import cloud.nalet.chino.tv.data.api.SidecarSubtitle
import cloud.nalet.chino.tv.data.devices.StartOrder
import cloud.nalet.chino.tv.data.devices.StartWish
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Change 11.C56 in the player itself: the audio and subtitles the server kept
 * with a title's resume point are switched on over the settings, and what was
 * picked goes with every save of the place. What chino-api says and is told is
 * written as its JSON.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w960dp-h540dp-xhdpi")
class ResumePicks11C56Test {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private lateinit var screen: PlayerOnScreen

    @Before
    fun open() {
        screen = PlayerOnScreen(compose)
        screen.decoders()
        screen.sidecars = listOf(
            sidecar("en", "eng"),
            sidecar("de", "ger"),
            sidecar("de-sdh", "ger", label = "German SDH"),
        )
    }

    @After
    fun close() = screen.stop()

    private fun sidecar(id: String, lang: String, label: String = "") =
        SidecarSubtitle(id = id, lang = lang, label = label, url = "/api/v1/play/subs/$id.vtt", format = "webvtt")

    private val germanAndSdh = """{"audio":{"language":"de","commentary":false,"described":false},
        "subtitle":{"language":"de","sdh":true,"forced":false,"commentary":false}}"""

    private fun play(mode: PlayMode = PlayMode.Title("t1")): Pair<PlayerViewModel, Player> {
        val vm = screen.viewModel(mode = mode, startsPaused = true)
        screen.show { PlayerScreen(viewModel = vm) }
        return vm to screen.player()
    }

    private fun Player.subtitle(): String? = currentTracks.groups
        .filter { it.type == C.TRACK_TYPE_TEXT && it.isSelected }
        .map { sideLoadedId(it.getTrackFormat(0).id) }
        .singleOrNull()

    private fun Player.audioName(): String? = currentTracks.groups
        .firstOrNull { it.type == C.TRACK_TYPE_AUDIO && it.isSelected }
        ?.let { g -> (0 until g.length).firstOrNull { g.isTrackSelected(it) }?.let { g.getTrackFormat(it).label } }

    private fun Player.waitFor(audio: String, subtitle: String?) =
        screen.waitFor("audio $audio, subtitle $subtitle") { audioLanguage() == audio && subtitle() == subtitle }

    /** The tracks of the save the leaving app makes now. */
    private fun savedNow(vm: PlayerViewModel): JsonObject? {
        val before = screen.savedBodies.size
        vm.reportProgress(2_410, 7_200)
        screen.waitFor("a save") { screen.savedBodies.size > before }
        return Json.parseToJsonElement(screen.savedBodies.last()).jsonObject["tracks"]?.jsonObject
    }

    private fun json(text: String) = Json.parseToJsonElement(text).jsonObject

    @Test
    fun `11_C56 a title resumed at its saved place plays the kept audio and subtitles over the settings`() {
        screen.savedTracks = germanAndSdh
        val (vm, player) = play()
        player.waitFor("de", "side:de-sdh")
        assertEquals(json(germanAndSdh), savedNow(vm))
    }

    @Test
    fun `11_C56 a resume that names its second, and start over, play the kept picks`() {
        screen.savedTracks = germanAndSdh
        val (_, player) = play(PlayMode.Title("t1", fromStart = true))
        player.waitFor("de", "side:de-sdh")
        assertEquals(0L, player.currentPosition)
    }

    @Test
    fun `11_C56 kept off stays off, whatever the settings would turn on`() {
        screen.savedTracks = """{"subtitle":{"language":"off"}}"""
        screen.sidecars = listOf(sidecar("en", "eng"), sidecar("en-parts", "eng", label = "English (Forced)"))
        val (vm, player) = play()
        player.waitFor("en", "side:en-parts")
        assertEquals(json("""{"subtitle":{"language":"off"}}"""), savedNow(vm))
    }

    @Test
    fun `11_C56 a commentary is found by its kind, not by its place or name`() {
        screen.savedTracks = """{"audio":{"language":"en","commentary":true,"described":false}}"""
        screen.master = screen.master.replace(
            "#EXT-X-STREAM-INF",
            "#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"a\",NAME=\"Track 3\",LANGUAGE=\"en\",DEFAULT=NO,AUTOSELECT=YES," +
                "CHANNELS=\"2\",URI=\"audio.m3u8\"\n#EXT-X-STREAM-INF",
        )
        screen.infoAudio = Json { ignoreUnknownKeys = true }.decodeFromString<List<InfoAudio>>(
            """[{"language":"en","name":"English"},{"language":"de","name":"German"},
                {"language":"en","name":"Track 3","commentary":true}]""",
        )
        val (_, player) = play()
        screen.waitFor("the commentary") { player.audioName() == "Track 3" }
    }

    @Test
    fun `11_C56 a kept track the title has no longer leaves the settings, and the kept one as it was`() {
        val french = """{"audio":{"language":"fr","commentary":false,"described":false},
            "subtitle":{"language":"fr","sdh":false,"forced":false,"commentary":false}}"""
        screen.savedTracks = french
        val (vm, player) = play()
        player.waitFor("en", null)
        assertEquals(json(french), savedNow(vm))
    }

    @Test
    fun `11_C56 a pick is saved at once while paused, with what was picked and nothing else`() {
        val (vm, player) = play()
        player.waitFor("en", null)
        assertNull("no default is sent", savedNow(vm))
        val before = screen.savedBodies.size
        screen.ok("Audio track")
        screen.ok("German")
        screen.waitFor("a save of the pick") { screen.savedBodies.size > before }
        val audio = """{"language":"de","commentary":false,"described":false}"""
        assertEquals(json("""{"audio":$audio}"""), json(screen.savedBodies.last())["tracks"])
        val after = screen.savedBodies.size
        screen.ok("Subtitles")
        screen.ok("off")
        screen.waitFor("a save of off") { screen.savedBodies.size > after }
        assertEquals(json("""{"audio":$audio,"subtitle":{"language":"off"}}"""), json(screen.savedBodies.last())["tracks"])
    }

    @Test
    fun `11_C56 the kept picks hold on a player built anew at another quality`() {
        screen.savedTracks = germanAndSdh
        val (vm, player) = play()
        player.waitFor("de", "side:de-sdh")
        vm.switchQuality("medium", atSec = 2_400)
        screen.player(after = player).waitFor("de", "side:de-sdh")
    }

    @Test
    fun `11_C56 a pick of a track in no known language is told to the server as und`() {
        screen.master = screen.master.replace("NAME=\"German\",LANGUAGE=\"de\"", "NAME=\"Commentary\"")
        screen.sidecars = listOf(sidecar("x", "", label = "Signs"))
        val (_, player) = play()
        player.waitFor("en", null)
        val before = screen.savedBodies.size
        screen.ok("Audio track")
        screen.ok("Commentary")
        screen.waitFor("a save of the audio") { screen.savedBodies.size > before }
        val audio = """{"language":"und","commentary":false,"described":false}"""
        assertEquals(json("""{"audio":$audio}"""), json(screen.savedBodies.last())["tracks"])
        val after = screen.savedBodies.size
        screen.ok("Subtitles")
        screen.ok("more languages")
        screen.ok("Signs")
        screen.waitFor("a save of the subtitle") { screen.savedBodies.size > after }
        val subtitle = """{"language":"und","sdh":false,"forced":false,"commentary":false}"""
        assertEquals(
            json("""{"audio":$audio,"subtitle":$subtitle}"""),
            json(screen.savedBodies.last())["tracks"],
        )
    }

    @Test
    fun `11_C56 the next episode starts from the settings and is sent no pick of the one before`() {
        screen.episodes = listOf("e1", "e2")
        screen.subtitleLanguages = listOf("de")
        var current by mutableStateOf(screen.viewModel(mode = PlayMode.Title("e1"), startsPaused = true))
        screen.show { key(current) { PlayerScreen(viewModel = current) } }
        val first = screen.player()
        first.waitFor("en", null)
        screen.ok("Audio track")
        screen.ok("German")
        first.waitFor("de", null)
        screen.ok("Subtitles")
        screen.ok("German")
        first.waitFor("de", "side:de")
        val next = screen.viewModel(mode = PlayMode.Title("e2", fromBinge = true), startsPaused = true)
        compose.runOnIdle { current = next }
        screen.player(after = first).waitFor("en", null)
        assertNull(savedNow(next))
    }

    @Test
    fun `11_C56 a server without tracks leaves the settings and is sent none`() {
        screen.savedTracks = null
        val (vm, player) = play()
        player.waitFor("en", null)
        assertEquals(2_400_000L, player.currentPosition)
        assertNull(savedNow(vm))
    }

    @Test
    fun `11_C56 the kept script of a language is the one found, and a pick says which`() {
        screen.sidecars = listOf(
            sidecar("hans", "chi", label = "简体中文"),
            sidecar("hant", "chi", label = "繁體中文"),
        )
        screen.subtitleLanguages = listOf("zh")
        screen.savedTracks = """{"subtitle":{"language":"zh-Hant","sdh":false,"forced":false,"commentary":false}}"""
        val (vm, player) = play()
        player.waitFor("en", "side:hant")
        val before = screen.savedBodies.size
        screen.ok("Subtitles")
        screen.ok("Chinese (Simplified)")
        screen.waitFor("a save of the pick") { screen.savedBodies.size > before }
        val picked = """{"subtitle":{"language":"zh-Hans","sdh":false,"forced":false,"commentary":false}}"""
        assertEquals(json(picked), json(screen.savedBodies.last())["tracks"])
        assertEquals(json(picked), savedNow(vm))
    }

    @Test
    fun `11_C56 a start from another device keeps the tracks it names over the kept ones`() {
        screen.master = screen.master
            .replaceFirst("URI=\"audio.m3u8\"", "URI=\"a0/audio.m3u8\"")
            .replaceFirst("URI=\"audio.m3u8\"", "URI=\"a1/audio.m3u8\"")
        screen.savedTracks = germanAndSdh
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        val order = StartOrder(
            StartWish("t1", audio = "a0"), "", SystemClock.elapsedRealtime() + 60_000, SystemClock::elapsedRealtime, scope,
        )
        val vm = screen.viewModel(order = order)
        screen.show { PlayerScreen(viewModel = vm) }
        // The audio it names; the subtitles, which it names none of, as kept.
        screen.player().waitFor("en", "side:de-sdh")
        scope.cancel()
    }
}
