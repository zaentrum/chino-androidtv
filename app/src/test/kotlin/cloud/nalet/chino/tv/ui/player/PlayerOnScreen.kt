package cloud.nalet.chino.tv.ui.player

import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil
import androidx.media3.ui.PlayerView
import androidx.test.ext.junit.rules.ActivityScenarioRule
import cloud.nalet.chino.tv.data.LocalServer
import cloud.nalet.chino.tv.data.PlayCaps
import cloud.nalet.chino.tv.data.PlaybackSettings
import cloud.nalet.chino.tv.data.ProgressSaves
import cloud.nalet.chino.tv.data.SettingsStore
import cloud.nalet.chino.tv.data.api.ChinoApi
import cloud.nalet.chino.tv.data.api.Episode
import cloud.nalet.chino.tv.data.api.NextEpisodeResponse
import cloud.nalet.chino.tv.data.api.Season
import cloud.nalet.chino.tv.data.api.SeriesEpisodes
import cloud.nalet.chino.tv.data.api.FeedbackResponse
import cloud.nalet.chino.tv.data.api.InfoAudio
import cloud.nalet.chino.tv.data.api.PlayInfo
import cloud.nalet.chino.tv.data.api.ProgressBody
import cloud.nalet.chino.tv.data.api.ProgressResponse
import cloud.nalet.chino.tv.data.api.RetrofitFactory
import cloud.nalet.chino.tv.data.api.QualityRung
import cloud.nalet.chino.tv.data.api.Segment
import cloud.nalet.chino.tv.data.api.SegmentsResponse
import cloud.nalet.chino.tv.data.api.SidecarSubtitle
import cloud.nalet.chino.tv.data.api.StreamTokenResponse
import cloud.nalet.chino.tv.data.api.SubtitlesResponse
import cloud.nalet.chino.tv.data.auth.ActiveChoice
import cloud.nalet.chino.tv.data.auth.StreamTokenManager
import cloud.nalet.chino.tv.data.devices.StartOrder
import cloud.nalet.chino.tv.data.devices.Stands
import cloud.nalet.chino.tv.data.model.Item
import cloud.nalet.chino.tv.data.model.ItemsPage
import cloud.nalet.chino.tv.data.play.PlaySessions
import cloud.nalet.chino.tv.data.telemetry.Telemetry
import cloud.nalet.chino.tv.feedback.BugReporter
import cloud.nalet.chino.tv.feedback.FilePendingReportStore
import cloud.nalet.chino.tv.ui.theme.ChinoTvTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.serialization.encodeToString
import okhttp3.OkHttpClient
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.MediaCodecInfoBuilder
import org.robolectric.shadows.ShadowMediaCodecList
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch

internal typealias PlayerRule = AndroidComposeTestRule<ActivityScenarioRule<ComponentActivity>, ComponentActivity>

private const val MASTER = """#EXTM3U
#EXT-X-VERSION:7
#EXT-X-INDEPENDENT-SEGMENTS
#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="a",NAME="English",LANGUAGE="en",DEFAULT=YES,AUTOSELECT=YES,CHANNELS="2",URI="audio.m3u8"
#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="a",NAME="German",LANGUAGE="de",DEFAULT=NO,AUTOSELECT=YES,CHANNELS="2",URI="audio.m3u8"
#EXT-X-STREAM-INF:BANDWIDTH=2000000,RESOLUTION=1280x720,CODECS="avc1.64001f,mp4a.40.2",AUDIO="a"
video.m3u8
"""

private val MEDIA = buildString {
    append("#EXTM3U\n#EXT-X-VERSION:7\n#EXT-X-TARGETDURATION:6\n#EXT-X-PLAYLIST-TYPE:VOD\n#EXT-X-MAP:URI=\"init.mp4\"\n")
    repeat(1_200) { append("#EXTINF:6.0,\nseg_$it.m4s\n") }
    append("#EXT-X-ENDLIST\n")
}

/**
 * The player's own screen for a test, with its own ExoPlayer and view model,
 * against a chino-api that answers in the test and a server on the loopback
 * that has a two-hour title's playlists - a video, an English and a German
 * audio track - and none of its segments: the player knows its tracks and
 * stands where it was started, and nothing plays by itself.
 */
@OptIn(ExperimentalTestApi::class)
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal class PlayerOnScreen(private val compose: PlayerRule) {
    private val appScope = CoroutineScope(SupervisorJob())

    /** What the server answers a master with. */
    @Volatile var masterStatus = 200

    /** How /play/info says the title is served. */
    @Volatile var servedMode = "transcode"

    /** The audio tracks /play/info lists. */
    @Volatile var infoAudio = emptyList<InfoAudio>()

    /** Whether the TV's audio output takes surround, as each load finds it. */
    @Volatile var surround = false

    /** The server's subtitle languages, as the player is given them. */
    @Volatile var subtitleLanguages = emptyList<String>()

    /** The title's sidecar subtitles. */
    @Volatile var sidecars = emptyList<SidecarSubtitle>()

    /** The master's answer. */
    @Volatile var master = MASTER

    /** /play/info fails. */
    @Volatile var infoFails = false

    /** The account's settings; null plays by the TV's own. */
    var playbackSettings: PlaybackSettings? = null

    /** Where the viewer left off. */
    @Volatile var savedSec = 2_400

    /** The title's segments. */
    @Volatile var segments = emptyList<Segment>()

    /** How often the title after this one was asked for. */
    @Volatile var nextAsked = 0

    /** What happens before that is answered. */
    @Volatile var whenNextAsked: () -> Unit = {}

    /** The episodes of the series the title is one of, in order; none where it
     *  is a film. */
    @Volatile var episodes = emptyList<String>()

    /** The bug reports sent, as their JSON. */
    val reports = CopyOnWriteArrayList<String>()

    /** The places saved, in seconds. */
    val saved = CopyOnWriteArrayList<Int>()

    /** What chino-api kept of the title's picks, as its JSON; null sends none. */
    @Volatile var savedTracks: String? = null

    /** The bodies of the saves, as the app's JSON writes them. */
    val savedBodies = CopyOnWriteArrayList<String>()

    /** What the master's answer waits for; null while it doesn't. */
    @Volatile var masterHeld: CountDownLatch? = null

    val server = LocalServer { _, path ->
        when {
            path.contains("master.m3u8") -> {
                masterHeld?.await()
                masterStatus to master
            }
            path.contains(".m3u8") -> 200 to MEDIA
            else -> null
        }
    }

    @Volatile private var minted = 0

    /** What asking for a stream token throws; null while it is given. */
    @Volatile var tokenFails: Exception? = null

    /** What asking for a stream token waits for; null while it doesn't. */
    @Volatile var tokenHeld: CompletableDeferred<Unit>? = null

    private val api = java.lang.reflect.Proxy.newProxyInstance(
        ChinoApi::class.java.classLoader, arrayOf(ChinoApi::class.java),
    ) { _, method, args ->
        when (method.name) {
            "getItem" -> Item(
                id = args[0] as String,
                title = "A title",
                kind = if (episodes.isEmpty()) "movie" else "episode",
                parentId = "a-series".takeIf { episodes.isNotEmpty() && args[0] != "a-series" },
                durationMs = 7_200_000,
            )
            "nextEpisode" -> {
                whenNextAsked()
                val after = episodes.getOrNull(episodes.indexOf(args[1] as String) + 1)
                NextEpisodeResponse(next = after?.let { Item(id = it, title = "A title", kind = "episode") })
            }
            "seriesEpisodes" -> SeriesEpisodes(listOf(Season(1, episodes.map { Episode(id = it, title = "A title") })))
            "getProgress" -> RetrofitFactory.json.decodeFromString<ProgressResponse>(
                """{"position_sec":$savedSec""" + (savedTracks?.let { ""","tracks":$it""" } ?: "") + "}",
            )
            "postProgress" -> {
                saved += (args[1] as ProgressBody).positionSec
                savedBodies += RetrofitFactory.json.encodeToString(ProgressBody.serializer(), args[1] as ProgressBody)
                Unit
            }
            "playInfo" -> if (infoFails) throw java.io.IOException("no play info") else PlayInfo(
                durationMs = 7_200_000,
                mode = servedMode,
                qualities = listOf(
                    QualityRung(name = "high", label = "High (1080p)", height = 1080),
                    QualityRung(name = "medium", label = "Medium (720p)", height = 720),
                    QualityRung(name = "low", label = "Low (480p)", height = 480),
                ),
                defaultQuality = "high",
                audioTracks = infoAudio,
            )
            "itemSegments" -> SegmentsResponse(segments)
            "itemSubtitles" -> SubtitlesResponse(sidecars)
            "similar" -> {
                nextAsked += 1
                whenNextAsked()
                ItemsPage(listOf(Item(id = "t2", title = "Another title", kind = "movie")))
            }
            "postTelemetry" -> Unit
            "submitFeedbackParts" -> {
                reports += okio.Buffer().also { (args[0] as okhttp3.RequestBody).writeTo(it) }.readUtf8()
                FeedbackResponse(id = 12)
            }
            "hashCode" -> 0
            "equals" -> false
            "toString" -> "the server"
            else -> throw IllegalStateException("not answered: ${method.name}")
        }
    } as ChinoApi

    private val tokens = StreamTokenManager(
        activeChoice = { ActiveChoice("viewer", 0) },
        mint = {
            tokenHeld?.await()
            tokenFails?.let { throw it }
            minted += 1
            StreamTokenResponse(token = "token-$minted", expiresAt = Instant.now().plusSeconds(21_600).toString())
        },
    )

    /** The TV decodes the title's video and audio, as Media3 asks it. */
    fun decoders() {
        fun decoder(name: String, mime: String) = MediaCodecInfoBuilder.newBuilder()
            .setName(name)
            .setCapabilities(
                MediaCodecInfoBuilder.CodecCapabilitiesBuilder.newBuilder()
                    .setMediaFormat(MediaFormat().apply { setString(MediaFormat.KEY_MIME, mime) })
                    .apply {
                        if (mime == MediaFormat.MIMETYPE_VIDEO_AVC) {
                            setColorFormats(intArrayOf(MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible))
                        }
                    }
                    .setProfileLevels(
                        arrayOf(
                            MediaCodecInfo.CodecProfileLevel().apply {
                                profile = if (mime == MediaFormat.MIMETYPE_VIDEO_AVC) {
                                    MediaCodecInfo.CodecProfileLevel.AVCProfileHigh
                                } else {
                                    MediaCodecInfo.CodecProfileLevel.AACObjectLC
                                }
                                level = if (mime == MediaFormat.MIMETYPE_VIDEO_AVC) MediaCodecInfo.CodecProfileLevel.AVCLevel51 else 0
                            },
                        ),
                    )
                    .build(),
            )
            .build()
        ShadowMediaCodecList.addCodec(decoder("test.avc.decoder", MediaFormat.MIMETYPE_VIDEO_AVC))
        ShadowMediaCodecList.addCodec(decoder("test.aac.decoder", MediaFormat.MIMETYPE_AUDIO_AAC))
        MediaCodecUtil.clearDecoderInfoCache()
    }

    /** The view model of a player opened for [itemId], as its route makes one. */
    fun viewModel(
        itemId: String = "t1",
        sessions: PlaySessions? = null,
        mode: PlayMode = PlayMode.Title(itemId),
        account: String = "viewer",
        order: StartOrder? = null,
        again: Stands? = null,
        startsPaused: Boolean = false,
    ) = PlayerViewModel(
        order = order,
        again = again,
        startsPaused = startsPaused,
        sessions = sessions,
        api = api,
        streamTokens = tokens,
        settingsStore = SettingsStore(compose.activity),
        telemetry = Telemetry(compose.activity) { null },
        bugReporter = BugReporter(api, emptyMap(), FilePendingReportStore(compose.activity.cacheDir)),
        mode = mode,
        appScope = appScope,
        progressSaves = ProgressSaves(),
        streamHttpClient = OkHttpClient(),
        baseUrl = server.origin,
        playCaps = { PlayCaps(query = "", surround = surround) },
        takesReports = { true },
        playsFor = { account },
        clock = { 1_000_000L },
        playbackSettings = playbackSettings,
        subtitleLanguages = { subtitleLanguages },
    )

    /** Shows [content] in the app's theme. */
    fun show(content: @Composable () -> Unit) {
        compose.setContent { ChinoTvTheme { content() } }
    }

    /** Runs the main thread until [done]: what the view model and the
     *  player do off it comes back to it. */
    fun waitFor(what: String, done: () -> Boolean) {
        val end = System.nanoTime() + 20_000_000_000
        while (!done()) {
            check(System.nanoTime() < end) { "not in 20 s: $what" }
            shadowOf(Looper.getMainLooper()).idle()
            compose.mainClock.advanceTimeByFrame()
            Thread.sleep(5)
        }
        compose.waitForIdle()
    }

    /** As [waitFor], with no frame drawn meanwhile: the screen sees what is
     *  there at the end. For a clock that doesn't advance by itself. */
    fun waitWithoutFrames(what: String, done: () -> Boolean) {
        val end = System.nanoTime() + 20_000_000_000
        while (!done()) {
            check(System.nanoTime() < end) { "not in 20 s: $what" }
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
    }

    private fun playerView(): PlayerView? {
        fun find(view: View): PlayerView? = view as? PlayerView
            ?: (view as? ViewGroup)?.let { group -> (0 until group.childCount).firstNotNullOfOrNull { find(group.getChildAt(it)) } }
        return find(compose.activity.window.decorView)
    }

    /** The player on the screen, once it is another than [after] and knows
     *  its tracks. */
    fun player(after: Player? = null): Player {
        waitFor("a player with its tracks") {
            val p = playerView()?.player
            p != null && p !== after && p.audioLanguage() != null
        }
        return checkNotNull(playerView()?.player)
    }

    val playerIsUp: Boolean get() = playerView()?.player != null

    /** Moves the remote's focus to the control named [name]. */
    fun focus(name: String) {
        val named = hasText(name) or hasContentDescription(name)
        compose.onNode((named or hasAnyDescendant(named)) and SemanticsMatcher.keyIsDefined(SemanticsActions.RequestFocus))
            .performSemanticsAction(SemanticsActions.RequestFocus)
        compose.waitForIdle()
    }

    /** The remote's [key] on what has the focus. */
    fun press(key: Key) {
        compose.onRoot().performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    /** OK on the control named [name]. */
    fun ok(name: String) {
        focus(name)
        press(Key.DirectionCenter)
    }

    fun stop() {
        tokenHeld?.complete(Unit)
        masterHeld?.countDown()
        appScope.cancel()
        server.stop()
        ShadowMediaCodecList.reset()
        MediaCodecUtil.clearDecoderInfoCache()
    }
}

/** The language of the audio track a player plays; null before it knows. */
internal fun Player.audioLanguage(): String? = currentTracks.groups
    .firstOrNull { it.type == C.TRACK_TYPE_AUDIO && it.isSelected }
    ?.let { g -> (0 until g.length).firstOrNull { g.isTrackSelected(it) }?.let { g.getTrackFormat(it).language } }
