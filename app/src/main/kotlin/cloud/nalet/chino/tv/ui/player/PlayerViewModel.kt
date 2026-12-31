package cloud.nalet.chino.tv.ui.player

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import cloud.nalet.chino.tv.data.AppContainer
import cloud.nalet.chino.tv.data.AppSettings
import cloud.nalet.chino.tv.data.PlaybackSettings
import cloud.nalet.chino.tv.data.PlayCaps
import cloud.nalet.chino.tv.data.ProgressSaves
import cloud.nalet.chino.tv.data.SettingsStore
import cloud.nalet.chino.tv.data.capsMaxHeight
import cloud.nalet.chino.tv.data.capsQueryWithEac3
import cloud.nalet.chino.tv.data.devices.StartOrder
import cloud.nalet.chino.tv.data.devices.Stands
import cloud.nalet.chino.tv.data.play.playAnswerOf
import cloud.nalet.chino.tv.data.api.ChinoApi
import cloud.nalet.chino.tv.data.api.InfoAudio
import cloud.nalet.chino.tv.data.api.PlayInfo
import cloud.nalet.chino.tv.data.api.ProgressBody
import cloud.nalet.chino.tv.data.api.QualityRung
import cloud.nalet.chino.tv.data.api.OpenedFor
import cloud.nalet.chino.tv.data.api.Segment
import cloud.nalet.chino.tv.data.api.SidecarSubtitle
import cloud.nalet.chino.tv.data.api.loadFailureOf
import cloud.nalet.chino.tv.data.auth.StreamTokenManager
import cloud.nalet.chino.tv.data.play.PlayReport
import cloud.nalet.chino.tv.data.play.PlaySession
import cloud.nalet.chino.tv.data.play.PlaySessions
import cloud.nalet.chino.tv.data.play.SessionState
import cloud.nalet.chino.tv.data.play.redactAddresses
import cloud.nalet.chino.tv.data.model.Trailer
import cloud.nalet.chino.tv.data.telemetry.Telemetry
import cloud.nalet.chino.tv.feedback.BugReporter
import cloud.nalet.chino.tv.feedback.bugFingerprint
import cloud.nalet.chino.tv.ui.settings.BugReportState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

sealed interface PlayerUiState {
    data object Preparing : PlayerUiState
    data class Ready(
        val masterUrl: String,
        val title: String,
        val resumePositionSec: Int,
        val segments: List<Segment>,
        // URLs have the stream token appended already so ExoPlayer can fetch
        // them without OIDC headers (matches the <track src> path on web).
        val sidecarSubtitles: List<SidecarSubtitle>,
        /** Every subtitle the player side-loads: the sidecars, then the text
         *  streams of the original file /play/info lists (SubtitleChoices.kt),
         *  each URL with the stream token. */
        val sideLoadedSubtitles: List<SideLoadedSubtitle> = emptyList(),
        /** Settings' subtitle language as this playback found it: a code, or
         *  "off". */
        val subtitlePreference: String = "off",
        /** The audio setting as this title found it: a code, or "orig". */
        val audioPreference: String = "orig",
        /** The language the title was made in, as /play/info marks an audio
         *  track of it; null where it marks none. */
        val originalLanguage: String? = null,
        /** The audio tracks /play/info marks as original, by their names in
         *  the master: those Original picks among. */
        val originalTracks: Set<String> = emptySet(),
        /** The server's subtitle languages (BCP 47, its order): what the menu
         *  lists after the viewer's; none from an older server. */
        val serverSubtitleLanguages: List<String> = emptyList(),
        // Series parent id (the item the user originally entered from) so we
        // know where to ask for the next episode. Null for movies and extras.
        val parentSeriesId: String?,
        /** chino-stream's transcode decision + ladder. Null on pre-probe
         *  failure, and for an extra, which has none. */
        val playInfo: PlayInfo?,
        /** [playInfo]'s audio tracks, or the last load's that had some: their
         *  kinds (11.C56). */
        val markedAudio: List<InfoAudio> = emptyList(),
        /** The q the master is asked with: "auto" or a rung's name ("v1") for
         *  a packaged title, "high" / "medium" / "low" on the fly. "auto" for
         *  an extra, whose master is asked with no q: its whole ladder. */
        val currentQuality: String,
        /** Scrub-preview thumbnail cues parsed from the trickplay VTT. Empty
         *  when the item isn't packaged (no sprite tree) or the fetch failed —
         *  the scrubber then degrades to segment-stripes-only. */
        val trickplayCues: List<TrickplayCue> = emptyList(),
        /** `…/play/trickplay` base — sprite filenames from the cues hang off
         *  this with `?stream=<token>` appended. Empty when no cues. */
        val trickplayBaseUrl: String = "",
        /** The bare `?stream=` token, appended to each sprite URL so Coil can
         *  fetch the sheet without OIDC headers (same auth the master uses). */
        val streamToken: String = "",
        /** Which load of the title this is, another for each [prepare]:
         *  PlayerScreen keys the playback on it, so a load builds a player of
         *  its own, at the same address too. */
        val reloadKey: Int,
        /** The TV's audio output takes 5.1 as this prepare found it
         *  ([PlayCaps.surround]): a language's 5.1 track starts where the
         *  master has one. Else its stereo one does (SurroundAudio.kt). */
        val surroundAudio: Boolean = false,
        /** The intro segment we pre-skipped at prepare-time because the user
         *  arrived here via binge auto-play-next. Non-null only on the first
         *  prepare of a binge-chained episode; clears on switchQuality reload
         *  so the "Skipped intro" pill doesn't re-appear after the user picks
         *  a different quality. PlayerScreen renders an undo pill and primes
         *  handledKeys with this segment so the normal SkipIntro countdown
         *  doesn't re-fire on top of the pre-skip. */
        val preSkippedIntro: Segment? = null,
        /** The player is built paused: a rebuild for a token signed anew
         *  while the viewer had paused. Play goes on from there. */
        val startPaused: Boolean = false,
    ) : PlayerUiState

    /** The play stopped for good: why, and what separates the cases for the
     *  people who fix things ([details]: the answer's status, the engine's
     *  code; null where nothing answered). [PlayerViewModel.tryAgain] starts
     *  it once more. */
    data class Error(val cause: StopCause, val details: String? = null) : PlayerUiState

    /** An extra that is not there to play: its title or the extra is gone,
     *  the viewer's rating cap hides the title, or the master answered 404.
     *  [link] is the title's trailer link, when it has one. */
    data class NotAvailable(val link: Trailer?) : PlayerUiState

    /** The play session was stopped, [by] "admin" (whose [name], where the
     *  server says it) or "self", another device of the account. Nothing
     *  starts it again. */
    data class StreamStopped(val by: String, val name: String?) : PlayerUiState
}

/**
 * Owns the lifecycle around an HLS play session:
 *  1. Mint a `?stream=` token (cached, shared with library posters).
 *  2. Fetch the previous resume position via /v1/items/{id}/progress and seek
 *     there silently on start (auto-resume always — matches chino-web b6a9437,
 *     which dropped the "Continue watching?" dialog). "Play from start" from
 *     the Detail screen sets [PlayMode.Title.fromStart] to skip the lookup
 *     entirely.
 *  3. While ExoPlayer is rolling, the PlayerScreen calls [reportProgress] every
 *     10 s and on dispose so chino-api's progress table stays current.
 *  4. Optional [reportTelemetry] for play/pause/seek/error events — chino-api
 *     forwards each batch to the cluster log aggregator.
 * What it plays is its [mode], and each of those requests is made only when
 * the mode asks for it ([PlayMode.requests]). An extra asks for none: it
 * plays the master its title's detail names (loadExtra) from the start, with
 * one trailer_play ([reportStarted]) for all its telemetry.
 */
class PlayerViewModel(
    private val api: ChinoApi,
    private val streamTokens: StreamTokenManager,
    private val settingsStore: SettingsStore,
    private val telemetry: Telemetry,
    /** Bug-report funnel for fatal player errors — fire-and-forget, session-
     *  deduped by fingerprint, all failures swallowed (see [reportPlayerErrorBug]). */
    private val bugReporter: BugReporter,
    /** What plays. A title's [PlayMode.Title.fromStart] (Detail's "Play from
     *  start", the route's `fromStart=true`) has prepare() ignore any saved
     *  resume position and start at 0:00; its [PlayMode.Title.resumeSec]
     *  (Zap's ?resume= channel-surf handoff), when >0, resumes at that second
     *  without the server progress lookup. Its [PlayMode.Title.fromBinge] has
     *  prepare() pre-skip the intro segment (if one is detected near 0:00) so
     *  a binge auto-play-next chain doesn't dump the user back at 00:00 just
     *  to fire the SkipIntro countdown again; PlayerScreen shows a brief undo
     *  pill so the user can BACK to revisit. Only the auto-play-next nav path
     *  sets it; manual prev/next/detail entry leaves it false so the intro
     *  plays normally. */
    val mode: PlayMode,
    /** Application-lifetime scope for terminal POSTs (progress / watched) so
     *  the OkHttp call isn't cancelled when the user backs out of the player
     *  and viewModelScope dies. Without this the library refresh-on-resume
     *  reads stale data because the save lost the cancellation race. */
    private val appScope: kotlinx.coroutines.CoroutineScope,
    /** Where the progress saves are counted until answered: the title page,
     *  back from the player, waits for them before it reads the position. */
    private val progressSaves: ProgressSaves,
    /** Shared with the ExoPlayer data source — used for binge pre-warm
     *  fetches that hit chino-stream's master.m3u8 (HMAC stream-token auth,
     *  no bearer required). */
    private val streamHttpClient: okhttp3.OkHttpClient,
    /** The connected server's base URL (already trailing-slash-trimmed),
     *  sourced from the runtime ServerConfig rather than BuildConfig so the
     *  player follows a user-configured server. */
    private val baseUrl: String,
    /** The caps a play sends and whether the audio output takes 5.1, as it
     *  is routed when asked ([AppContainer.playCaps]): read at every
     *  prepare, off the main thread. */
    private val playCaps: () -> PlayCaps,
    /** The server's subtitle languages, asked once a session
     *  ([cloud.nalet.chino.tv.data.SubtitleLanguages]). */
    private val subtitleLanguages: suspend () -> List<String> = { emptyList() },
    /** Whether the server takes bug reports ([cloud.nalet.chino.tv.data.ServerFeatures]). */
    private val takesReports: suspend () -> Boolean = { false },
    /** Who is active as the player opens: the account the title plays for.
     *  Blocking, so it is read off the main thread. */
    playsFor: () -> String?,
    /** A clock that runs on while the TV sleeps: how long ago the links
     *  were signed anew is told by it. Tests pass their own. */
    private val clock: () -> Long = { android.os.SystemClock.elapsedRealtime() },
    /** The settings the account keeps (change 16.C34); null goes by the TV's
     *  own [settingsStore] alone. */
    private val playbackSettings: PlaybackSettings? = null,
    /** The app's play sessions: a title and an extra play in one (the
     *  specification's "A play session"). None in a test that brings none. */
    private val sessions: PlaySessions? = null,
    /** The start of another device this screen was opened for: until it lets
     *  the title play, nothing here does, and no place is saved. */
    internal val order: StartOrder? = null,
    /** The player this one is again, where a start that came to nothing took
     *  its place: it stands where that one stood. */
    again: Stands? = null,
    /** It is built paused: nothing plays until the person says so. */
    startsPaused: Boolean = false,
) : ViewModel() {

    private val itemId: String = mode.itemId

    /** It waits for the start it was opened for to let the title play. */
    internal val held: Boolean get() = order?.let { !it.going } == true

    /** Another device has the title now: nothing is said or saved of it. */
    @Volatile
    private var givenUp = false

    private val _moved = MutableStateFlow(false)

    /** Another device took the title over: the screen leaves without a word. */
    val moved: StateFlow<Boolean> = _moved.asStateFlow()

    /** The session this screen plays in, for the start to take over with. */
    internal val playSession: PlaySession? get() = play

    /** The title's place as this screen stands in it: the player's. */
    internal val titleKey: Pair<String, String?> get() = itemId to (mode as? PlayMode.Extra)?.extraId

    /** The account the title plays for, read once as the player opens: its
     *  progress and its watched mark go out under it, with its bearer, also
     *  where they are sent after another account was chosen (change P.C16 of
     *  the specification); where it could not be read then, the account
     *  active as each is sent. */
    private val playsForAccount = OpenedFor(appScope, playsFor)

    /** The id of the account the title plays for. */
    suspend fun accountId(): String? = playsForAccount.account()?.accountId

    /** What the mode asks the server for: nothing is asked that it does not. */
    val requests: PlayRequests = mode.requests

    private val _state = MutableStateFlow<PlayerUiState>(PlayerUiState.Preparing)
    val state: StateFlow<PlayerUiState> = _state.asStateFlow()

    /** The settings of the account the title plays for: its switches and its
     *  countdown, as they are now. Audio and subtitles are read once, into
     *  [PlayerUiState.Ready]: what is playing keeps its tracks. */
    val settings: StateFlow<AppSettings> = (
        playbackSettings?.let { playback ->
            flow { emitAll(playback.of(playsForAccount.account()?.accountId)) }
        } ?: settingsStore.flow
        ).stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = AppSettings(),
    )

    /** The audio and subtitle settings the title plays by, from its first
     *  prepare on. */
    private var trackSettings: AppSettings? = null

    /** The audio tracks marked as original, held for the loads after: a reload
     *  must not change the audio because its play info failed, or came late.
     *  Where the first load marked some, a later one that marks some says
     *  them anew: the master's tracks and their names follow the caps. */
    private var originalAudio: List<InfoAudio>? = null

    private fun originalAudio(info: PlayInfo?): List<InfoAudio> {
        val marked = info?.audioTracks.orEmpty().filter { it.original }
        val held = originalAudio
        return (if (held == null || held.isNotEmpty() && marked.isNotEmpty()) marked else held)
            .also { originalAudio = it }
    }

    private suspend fun trackSettings(serverLanguages: List<String>): AppSettings = trackSettings ?: (
        runCatching {
            playbackSettings?.now(playsForAccount.account()?.accountId, serverLanguages)
                ?: settingsStore.flow.first()
        }.getOrDefault(AppSettings())
        ).also { trackSettings = it }

    // Per-play-session identifier — pinned to the parent process session so
    // telemetry rolls up to one "app launch" view even across multiple plays.
    private val sessionId: String = telemetry.sessionId

    /**
     * How this title plays, measured as chino-web measures it and reported
     * to chino-api in batches ([Telemetry.queue]): the first frame, the
     * stalls, the bandwidth and segment timings, the renditions, the fatal
     * errors (PlaybackQuality.kt). It lives across the players this screen
     * builds - a quality switch or a recovery builds another - and each one
     * feeds it through QoeAnalytics. None where the mode sends none of the
     * player's events (an extra).
     */
    internal val quality: PlaybackQuality? = if (requests.telemetry) {
        PlaybackQuality(
            now = { android.os.SystemClock.elapsedRealtime() },
            // Under the account the title plays for, as its saves: queued
            // under it, never flushed as another account.
            send = { kind, payload -> telemetry.queue(kind, itemId, payload) { playsForAccount.account() } },
        )
    } else {
        null
    }

    /** The automatic reports of this play's errors (PlayerErrorReport.kt). */
    private val errorReports = PlayerErrorReports(bugReporter, viewModelScope)

    /** A look at the player on the screen, about once a second. */
    fun lookAtPlayer(positionMs: Long, ready: Boolean, playWhenReady: Boolean) =
        errorReports.look(positionMs, ready, playWhenReady)

    /** The title on the screen played to its end. */
    fun playedToEnd() = errorReports.ended()

    /** Technical string of the most recent fatal player error — the exact
     *  description the auto report ships. The terminal
     *  error UI's manual "Report this problem" row re-files it through
     *  [fileTerminalErrorBug] so the ticket carries the engine diagnostics,
     *  not the user-facing one-liner. */
    private var lastTechnicalError: String? = null

    /** Lifecycle of the terminal-error manual report — reuses the Settings
     *  panel's [BugReportState] so the inline body (sending line / "Filed bug
     *  #id" / plain-language failure) reads identically across the two
     *  manual-report surfaces. */
    private val _errorReport = MutableStateFlow<BugReportState>(BugReportState.Idle)
    val errorReport: StateFlow<BugReportState> = _errorReport.asStateFlow()

    private val _reportsTaken = MutableStateFlow(false)

    /** Whether the server takes bug reports: the error screen offers to send
     *  one only then. */
    val reportsTaken: StateFlow<Boolean> = _reportsTaken.asStateFlow()

    /** An extra's title's trailer link, offered should its master answer 404. */
    private var link: Trailer? = null

    /** An extra's trailer_play has gone out. */
    private var started = false

    /** Who decides the subtitles, and the one on (SubtitleChoices.kt): kept
     *  across the players this screen builds, so a reload switches the same
     *  one on and the viewer's pick - their Off included - holds. */
    val subtitleSession = SubtitleSession()

    /** The speed, the volume, the mute and the audio track the viewer set:
     *  kept across the players this screen builds, as the subtitles are. */
    val choices = PlayChoices()

    /** The server has said what was picked for the title, or there is nothing
     *  to ask (11.C56). */
    private var picksAsked = !mode.takesStoredPicks

    /** The play info's audio tracks, held for a load whose play info failed:
     *  what says a track's kind (11.C56). */
    private var markedAudio: List<InfoAudio> = emptyList()

    /** The loads of the title so far ([PlayerUiState.Ready.reloadKey]). */
    private var loads = 0

    /** A step down the player made by itself, said once the stream it moved
     *  to has loaded: what it says ([stepDownNotice]), null when nothing. */
    private val _qualityNotice = MutableStateFlow<String?>(null)
    val qualityNotice: StateFlow<String?> = _qualityNotice.asStateFlow()

    /** The step down on its way, until its stream has loaded. */
    private var stepDown: StepDown? = null

    /** The title played its original as it is at high (a direct stream, a
     *  stream copy) this session: after a step down its high is the
     *  "Original" again (namedQualities). */
    private var originalAtHigh = false

    /** The notice has been shown. */
    fun qualityNoticeShown() {
        _qualityNotice.value = null
    }

    /** The play session this screen plays in; none where the app keeps none. */
    private var play: PlaySession? = null

    private var playWatch: kotlinx.coroutines.Job? = null

    /** The player went on to the next title's screen, which holds the session
     *  now: this one says and ends nothing of it any more. */
    private var handedOn = false

    private val _playingElsewhere = MutableStateFlow<PlayingElsewhere?>(null)

    /** The streams in the way, while the dialog asks about them. */
    val playingElsewhere: StateFlow<PlayingElsewhere?> = _playingElsewhere.asStateFlow()

    private val _reloads = MutableStateFlow(0)

    /** Counts up where the screen prepares its player again where it stands:
     *  its links are signed anew as they are asked for. */
    val reloads: StateFlow<Int> = _reloads.asStateFlow()

    /** The screen was left and not shown again. */
    private var away = false

    /** When ([clock]) the player was last prepared again for a session's
     *  sake, and the asking about a refused link that runs now. */
    private var reloadedAt: Long? = null
    private var refusal: kotlinx.coroutines.Job? = null

    /** The links that wait for the server to check the session. */
    private val heldLinks = java.util.concurrent.atomic.AtomicInteger()

    init {
        viewModelScope.launch { _reportsTaken.value = runCatching { takesReports() }.getOrDefault(false) }
        prepare(
            quality = null,
            atSec = again?.let { (it.positionMs / 1000).toInt() } ?: order?.wish?.positionSec,
            paused = held || startsPaused || again?.paused == true,
        )
    }

    /**
     * Loads everything we need for playback in parallel. `quality` overrides
     * the server's default rung; pass null on first prepare and the q to
     * reload with on a quality switch or a fallback. [atSec] is where a
     * reload goes on — the playhead of the player it replaces. Without it the
     * start is looked up ([startSec]): the Zap handoff, Play from start, else
     * the saved progress (a reload must not ask for that: the save it would
     * read is still in flight, and Play from start or a Zap scene would apply
     * again). [refusedToken]: the token the server just refused, forgotten
     * before a new one is asked for; [paused]: the player is built paused.
     */
    fun prepare(quality: String?, atSec: Int? = null, refusedToken: String? = null, paused: Boolean = false) {
        _state.value = PlayerUiState.Preparing
        errorReports.preparing()
        // Whatever was said of the stream before is not said of this one.
        _qualityNotice.value = null
        val session = session()
        viewModelScope.launch {
            val prepared = try {
                // Nothing is asked of a stream before its play session is open,
                // or known not to be: it waits while streams are in the way.
                if (session != null) {
                    // A new stream is asked for: it takes its place again -
                    // not while the app is hidden, but as it is back.
                    if (!away) session.resume()
                    when (val settled = session.settled()) {
                        is SessionState.Stopped, SessionState.Missing -> {
                            onSession(settled)
                            return@launch
                        }
                        SessionState.Closed, SessionState.Moved -> return@launch
                        else -> Unit
                    }
                }
                val sessionPass = session?.pass()
                // Never the token the server just refused, whatever its
                // expiry says.
                refusedToken?.let { withContext(Dispatchers.IO) { streamTokens.refused(it) } }
                // An extra's links are built as its detail is read: a trailer
                // is minutes long, so the margin of a play is enough.
                val extraToken = if (mode is PlayMode.Extra) {
                    sessionPass ?: withContext(Dispatchers.IO) { streamTokens.validFor(SESSION_MARGIN_MS) }
                } else {
                    null
                }
                // What the TV decodes and where its audio goes now: eac3 where
                // it plays E-AC-3, decoded or passed through (CodecCaps).
                val caps = withContext(Dispatchers.IO) { playCaps() }
                val capsParam = caps.query
                // An extra plays the master its title's detail names: the
                // detail is read first, the one request an extra makes
                // (loadExtra). One the detail does not name says so, and
                // nothing more is asked.
                val extra = (mode as? PlayMode.Extra)?.let { m ->
                    when (val loaded = loadExtra(api, baseUrl, extraToken.orEmpty(), capsParam, m.itemId, m.extraId)) {
                        is ExtraLoad.Found -> loaded
                        is ExtraLoad.NotAvailable -> {
                            link = loaded.link
                            errorReports.gaveUp()
                            // Nothing plays: no stream is held for it.
                            session?.close()
                            _state.value = PlayerUiState.NotAvailable(loaded.link)
                            return@launch
                        }
                    }
                }
                link = extra?.link
                // Fan-out all six prepare-time API calls in parallel — they're
                // independent and slow ones (segments, subtitles) used to gate
                // playback startup on the longest single call (~11s observed
                // on the BRAVIA). Now max(individual) ≈ 2-3s. Each only as the
                // mode asks for it (requests): an extra asks for none of them.
                // A reload's, Zap's or Play from start's own second; else the
                // saved progress decides (startFrom, below).
                val explicitStart = startSec(mode, atSec)
                val (item, saved, segments, rawSubs, served, serverLanguages) = coroutineScope {
                    // An extra's detail is read above.
                    val itemDef = async { if (extra != null) null else runCatching { api.getItem(itemId) }.getOrNull() }
                    // When the user clicked "Play from start", skip the
                    // resume-position lookup entirely — the saved progress
                    // is stale by intent. Saves a round-trip too.
                    // The same answer holds what was picked for the title
                    // (11.C56), asked for also where the second is known: a
                    // start over, a Resume that names it.
                    val progressDef = async {
                        val answer = if (explicitStart == null || !picksAsked) {
                            runCatching { api.getProgress(itemId) }.getOrNull()
                        } else {
                            null
                        }
                        if (!picksAsked && answer != null) {
                            picksAsked = true
                            answer.tracks?.let(choices::restores)
                        }
                        explicitStart ?: answer?.positionSec ?: 0
                    }
                    val segDef = async {
                        if (!requests.segments) emptyList()
                        else runCatching { api.itemSegments(itemId).segments }.getOrDefault(emptyList())
                    }
                    val subDef = async {
                        if (!requests.subtitles) emptyList()
                        else runCatching { api.itemSubtitles(itemId).subtitles }.getOrDefault(emptyList())
                    }
                    val infoDef = async {
                        if (!requests.playInfo) null
                        else runCatching {
                            api.playInfo(itemId, caps = capsParam.ifEmpty { null }, quality = quality, stream = sessionPass)
                        }.getOrNull()
                    }
                    // The server's subtitle languages: once a session, none
                    // where it cannot say (an older server, no answer).
                    val languagesDef = async {
                        if (!requests.subtitles) emptyList() else runCatching { subtitleLanguages() }.getOrDefault(emptyList())
                    }
                    PrepareBundle(
                        item = itemDef.await(),
                        resume = progressDef.await(),
                        segments = segDef.await(),
                        rawSubs = subDef.await(),
                        info = infoDef.await(),
                        serverLanguages = languagesDef.await(),
                    )
                }
                // Audio and subtitles as the settings have them now, asking
                // nothing and read once a title: what comes on by itself is
                // decided with them (SubtitleChoices.kt).
                val trackPrefs = trackSettings(serverLanguages)
                // The server's resume point - none for a title the viewer
                // finished - resumed as chino-web's player does (startFrom). Its
                // length is /play/info's, chino-web's too, else the catalog's.
                val resume = explicitStart ?: startFrom(
                    savedSec = saved,
                    durationSec = ((served?.durationMs ?: item?.durationMs ?: 0L) / 1000L).toInt(),
                )
                val parentSeriesId = item?.parentId
                // Episode title compose (web parity): "{Series} — S01E02 · {Episode}".
                // Only for episodes (parentId present + a season/episode number).
                // The series title isn't on the episode payload, so fetch the
                // parent series item for it; while unknown, fall back to
                // "S01E02 · {Episode}". Movies / non-episodes: the bare title.
                // An extra: its title's and its own, "Sintel · Trailer".
                val title = extra?.title ?: composeTitle(item, parentSeriesId)
                // The server's default on the first prepare; a reload's own q,
                // but high for a packaged q the title is no longer served for.
                // An extra's master is its whole ladder: its quality menu pins a
                // variant in the player (variantMenu), with no reload.
                val resolvedQuality = if (extra != null) AUTO else playQuality(quality, served)
                if (served != null && playsOriginal(served.mode, resolvedQuality)) originalAtHigh = true
                // Its qualities named once, as this device's menu shows them:
                // an older server's high by the frame it encodes for these caps.
                val info = served?.let { namedQualities(it, capsMaxHeight(capsParam), original = originalAtHigh) }
                // Binge entry: pre-skip the intro/recap chain ONLY when it
                // begins right at the head (small tolerance for analyzer
                // drift — segmenters often stamp the start a few hundred ms
                // in). Shows with a cold open before the title sequence have
                // intro.startMs in the 20-60 s range; pre-skipping those
                // would also skip the cold open, robbing the viewer of actual
                // show content. In that case we leave the normal countdown
                // pills to handle the segments when the playhead reaches
                // them.
                //
                // Walks forward through adjacent intro/recap segments so a
                // "Previously on…" recap followed by the title intro skips
                // past BOTH in a single jump — without this the user lands
                // mid-show on the recap, plays for a frame, then sees a
                // second SkipIntro countdown. Adjacent = gap ≤ 2 s.
                //
                // Only applies on the very first prepare of a binge-chained
                // episode (quality == null) — switchQuality reloads shouldn't
                // re-skip because the user already saw the pill and decided.
                val fromBinge = (mode as? PlayMode.Title)?.fromBinge == true
                val preSkip: Segment? = if (fromBinge && quality == null) {
                    val sortedByStart = segments.sortedBy { it.startMs }
                    val head = sortedByStart.firstOrNull { seg ->
                        (seg.kind.equals("intro", ignoreCase = true) ||
                            seg.kind.equals("recap", ignoreCase = true)) &&
                            seg.startMs < 2_000L &&
                            (seg.endMs / 1000L).toInt() > resume
                    }
                    head?.let { first ->
                        var furthest = first
                        for (next in sortedByStart.dropWhile { it !== first }.drop(1)) {
                            val isSkippable = next.kind.equals("intro", ignoreCase = true) ||
                                next.kind.equals("recap", ignoreCase = true)
                            if (!isSkippable) break
                            if (next.startMs > furthest.endMs + 2_000L) break
                            if (next.endMs > furthest.endMs) furthest = next
                        }
                        furthest
                    }
                } else null
                val effectiveResume = preSkip?.let { (it.endMs / 1000L).toInt() } ?: resume
                // The links are built once and asked for until the play ends:
                // signed with a token that outlasts what is left to play
                // (sessionLifeMs), a new one where the kept one would not.
                // In a play session it is the session's pass, which the player
                // asks anew of every address as it goes (PlaySigning).
                val token = sessionPass ?: extraToken ?: withContext(Dispatchers.IO) {
                    streamTokens.validFor(sessionLifeMs(served?.durationMs ?: item?.durationMs, effectiveResume * 1000L))
                }
                // Append the stream token to each sidecar URL — chino-stream's
                // proxySidecarSubtitle handler authenticates via the same
                // `?stream=<token>` (or `?token=`) the master.m3u8 uses, so
                // ExoPlayer can fetch the VTT without OIDC headers.
                val base = baseUrl
                val tokenizedSubs = rawSubs.map { s ->
                    val absUrl = if (s.url.startsWith("http")) s.url else base + s.url.removePrefix("/api")
                    val sep = if ('?' in absUrl) '&' else '?'
                    // The sidecar /play/subs/{id}.vtt route is under the SAME
                    // StreamMiddleware as the segments — it authorises on the
                    // `?stream=` query param (NOT `?token=`). Sending `token=`
                    // here 401'd, so the side-sub track failed to load and the
                    // menu showed 0/0 even though the merge succeeded.
                    s.copy(url = "$absUrl${sep}stream=$token")
                }
                // The original file's text streams, as /play/info lists them:
                // each extracted by chino-stream at its index, under the same
                // stream token.
                val sideLoaded = sideLoadedSubtitles(tokenizedSubs, info?.subtitleTracks.orEmpty()) { index ->
                    "$base/v1/items/$itemId/play/subtitles/$index.vtt?stream=$token"
                }
                // Trickplay scrub-preview cues — only packaged items have the
                // sprite tree (the analyzer emits it alongside the CMAF). For
                // anything else the fetch would 404, so skip it and let the
                // scrubber degrade to segment-stripes-only. Body read on IO;
                // a 404 / parse failure just yields an empty cue list.
                val trickplayCues = if (requests.trickplay && info?.mode.equals("packaged", ignoreCase = true)) {
                    withContext(Dispatchers.IO) {
                        runCatching {
                            api.trickplayVtt(itemId, stream = token).use { body ->
                                parseTrickplayVtt(body.string())
                            }
                        }.getOrDefault(emptyList())
                    }
                } else emptyList()
                val trickplayBase =
                    if (trickplayCues.isNotEmpty()) "$base/v1/items/$itemId/play/trickplay" else ""
                // What the quality reports say of how it plays.
                this@PlayerViewModel.quality?.let { report ->
                    report.mode = playMode(info?.mode)
                    report.quality = resolvedQuality
                }
                // A step down is said once its stream is at hand, by the name
                // the quality menu gives it ("Medium (720p)"); any other load -
                // a pick in the menu, a reload - says nothing, and takes a
                // notice still up with it.
                _qualityNotice.value = stepDownNoticeFor(stepDown, resolvedQuality, info)
                stepDown = null
                PlayerUiState.Ready(
                    masterUrl = extra?.masterUrl ?: buildString {
                        append("$base/v1/items/$itemId/play/master.m3u8?stream=$token")
                        if (capsParam.isNotEmpty()) append("&caps=$capsParam")
                        append("&q=$resolvedQuality")
                    },
                    title = title,
                    // Always auto-resume — matches chino-web b6a9437 which
                    // dropped the Continue-watching? dialog. The seek happens
                    // inside ExoPlayback.factory; if resume is 0 we start at
                    // the head, otherwise mid-stream.
                    resumePositionSec = effectiveResume,
                    preSkippedIntro = preSkip,
                    segments = segments,
                    sidecarSubtitles = tokenizedSubs,
                    sideLoadedSubtitles = sideLoaded,
                    subtitlePreference = trackPrefs.preferredSubLang,
                    audioPreference = trackPrefs.preferredAudioLang,
                    originalLanguage = originalAudio(info).firstOrNull()?.language,
                    originalTracks = originalAudio(info).mapNotNullTo(mutableSetOf()) { it.name },
                    serverSubtitleLanguages = serverLanguages,
                    parentSeriesId = parentSeriesId,
                    playInfo = info,
                    markedAudio = info?.audioTracks.orEmpty().ifEmpty { markedAudio }.also { markedAudio = it },
                    currentQuality = resolvedQuality,
                    trickplayCues = trickplayCues,
                    trickplayBaseUrl = trickplayBase,
                    streamToken = token,
                    reloadKey = loads++,
                    surroundAudio = caps.surround,
                    startPaused = paused,
                )
            } catch (e: Exception) {
                // A player that was left stopped nothing.
                if (e is kotlinx.coroutines.CancellationException) throw e
                lastTechnicalError = e.message ?: e::class.java.simpleName
                // Asked for the same again.
                again = Again(quality = quality, atSec = atSec)
                // The status alone, as for a stream: the exception's own words
                // are the report's.
                val cause = stopCauseOf(e)
                val status = (e as? retrofit2.HttpException)?.let { "HTTP ${it.code()}" }
                errorReports.gaveUp()
                PlayerUiState.Error(cause, details = status.takeIf { cause != StopCause.NoAnswer })
            }
            // Stopped, or not to be seen, while it was prepared: that stays.
            val held = session?.state?.value
            if (held !is SessionState.Stopped && held != SessionState.Missing) _state.value = prepared
            errorReports.prepared()
        }
    }

    /** What "try again" on the stop prepares: the q and the second the play
     *  stopped at - null, as in [prepare], where it had not begun. A token
     *  the server refused is forgotten by then ([recoverFromError]). */
    private data class Again(val quality: String? = null, val atSec: Int? = null)

    private var again = Again()

    /**
     * "try again" on the stop: the title is prepared once more, where it
     * stopped and at its quality, and plays. What was tried before counts no
     * more, and a report sent of the last stop is not one of the next.
     * Nothing where the play has not stopped, or where it can't help
     * ([StopCause.canTryAgain]).
     */
    fun tryAgain() {
        val stop = _state.value as? PlayerUiState.Error ?: return
        if (!stop.cause.canTryAgain) return
        recovery = PlaybackRecovery()
        lastTechnicalError = null
        _errorReport.value = BugReportState.Idle
        prepare(quality = again.quality, atSec = again.atSec)
    }

    /**
     * Builds the player title. For an episode (has a parentId AND a
     * season/episode number) compose "{Series} — S01E02 · {Episode}" with
     * 2-digit zero-padded season/episode, matching chino-web. The series
     * title isn't carried on the episode payload, so resolve it by fetching
     * the parent series item; while that's unknown (fetch failed / blank) fall
     * back to "S01E02 · {Episode}". Movies and non-episode items keep their
     * plain title.
     */
    private suspend fun composeTitle(
        item: cloud.nalet.chino.tv.data.model.Item?,
        parentSeriesId: String?,
    ): String {
        val epTitle = item?.title.orEmpty()
        val season = item?.seasonNumber
        val episode = item?.episodeNumber
        if (parentSeriesId == null || season == null || episode == null) return epTitle
        // S03E18–21 for a file that holds several episodes: the file plays.
        val code = cloud.nalet.chino.tv.data.model.episodeCode(season, episode, item.episodeEnd)
        val prefix = if (epTitle.isNotBlank()) "$code · $epTitle" else code
        val seriesTitle = runCatching { api.getItem(parentSeriesId).title }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?: return prefix
        return "$seriesTitle — $prefix"
    }

    private data class PrepareBundle(
        val item: cloud.nalet.chino.tv.data.model.Item?,
        val resume: Int,
        val segments: List<Segment>,
        val rawSubs: List<SidecarSubtitle>,
        val info: PlayInfo?,
        val serverLanguages: List<String>,
    )

    /**
     * Reload the player at a different quality rung, at [atSec] — the
     * playhead PlayerScreen reads off the player it is about to replace.
     */
    fun switchQuality(rung: String, atSec: Int) {
        val cur = _state.value as? PlayerUiState.Ready ?: return
        if (cur.currentQuality == rung) return
        reportTelemetry("quality_switch", mapOf("from" to cur.currentQuality, "to" to rung))
        // The next player's rendition is the viewer's pick.
        quality?.manualPick()
        prepare(quality = rung, atSec = atSec)
    }

    /**
     * Resolves the next episode id: chino-api's next-episode of the parent
     * series after THIS episode (`?after=`, as chino-web's player asks — not
     * the episode the user last touched, which can be another one). Returns
     * null for movies (no series to chain from) and at the end of a series.
     *
     * Defensive on null parentSeriesId: if the current item is an episode
     * whose Episode record didn't carry parent_id, we ALSO try its series
     * episodes list (resolved through getItem's parent_id field on episodes
     * we've already loaded). Worst case returns null and auto-play-next
     * is a no-op. Null without asking where the mode has no up next.
     */
    suspend fun resolveNextEpisode(): String? {
        if (!requests.nextUp) return null
        val ready = _state.value as? PlayerUiState.Ready ?: return null
        val lookupId = ready.parentSeriesId ?: itemId
        val viaApi = runCatching { api.nextEpisode(lookupId, after = itemId).next?.id }.getOrNull()
        if (!viaApi.isNullOrBlank()) return viaApi
        // Fallback: when /next-episode returns nothing (e.g. season ended),
        // fetch episodes for the parent series and pick the next-index
        // candidate manually. Only meaningful when we know the parent — for
        // movies / standalone items there's no chain.
        val parent = ready.parentSeriesId ?: return null
        return runCatching {
            val seasons = api.seriesEpisodes(parent).seasons
            val flat = seasons.flatMap { it.episodes }
            val idx = flat.indexOfFirst { it.id == itemId }
            flat.getOrNull(idx + 1)?.id
        }.getOrNull()
    }

    /** Mirror of [resolveNextEpisode] for the previous-episode chevron. chino-api
     *  has no /previous-episode endpoint, so this is purely client-side via the
     *  series episode list. Returns null on the first episode and on standalone
     *  movies, and without asking where the mode has no up next. */
    suspend fun resolvePrevEpisode(): String? {
        if (!requests.nextUp) return null
        val ready = _state.value as? PlayerUiState.Ready ?: return null
        val parent = ready.parentSeriesId ?: return null
        return runCatching {
            val seasons = api.seriesEpisodes(parent).seasons
            val flat = seasons.flatMap { it.episodes }
            val idx = flat.indexOfFirst { it.id == itemId }
            if (idx > 0) flat[idx - 1].id else null
        }.getOrNull()
    }

    /** What to auto-play when the current item finishes. For a series item it's
     *  the next episode; for a movie / standalone item it's the top "more like
     *  this" recommendation the viewer has not watched (the player has no
     *  episode chain, so we continue into a related title; chino-web's player
     *  goes on from episodes only). Null when nothing is queued, and without
     *  asking where the mode has no up next. */
    suspend fun resolveNextUp(): String? {
        if (!requests.nextUp) return null
        val ready = _state.value as? PlayerUiState.Ready ?: return null
        if (ready.parentSeriesId != null) return resolveNextEpisode()
        // Movie / standalone — chain into the first recommendation not
        // watched yet (skip self): two finished films that recommend each
        // other once looped (nextSimilar).
        return runCatching { nextSimilar(api.similar(itemId, limit = 8).items, itemId) }.getOrNull()
    }

    /** Whether auto-advance may leave this title: it has played (AdvanceGuard). */
    internal val advanceGuard = AdvanceGuard(now = { android.os.SystemClock.elapsedRealtime() })

    /** Binge pre-warm — fire one GET against the next episode's master.m3u8
     *  while the current episode is still rolling. chino-stream's Master()
     *  handler kicks `warmTranscode` in a goroutine on every hit, so by the
     *  time the auto-play countdown elapses (or the user clicks Next), the
     *  first segment + init are already on disk. Eliminates the 0:00 freeze
     *  the user reported between episodes. Mirrors chino-web's
     *  PlayerPage.tsx:1146 — runs at most once per nextId per session,
     *  caller gates by tracking which ids have been warmed.
     *
     *  Uses streamHttpClient (no bearer; HMAC `?stream=` authorises the
     *  master path) and appScope so it survives backing out of the player
     *  before the response lands. We discard the body. Nothing where the
     *  mode does not prewarm. */
    fun prewarmMaster(nextId: String) {
        if (!requests.prewarm) return
        val session = play
        appScope.launch {
            runCatching {
                // In a play session, with its pass; none is asked for while a
                // session that was open is not.
                val token = session?.pass()
                    ?: if (session?.hadSession == true) return@launch else streamTokens.valid()
                val capsParam = playCaps().query
                val base = baseUrl
                val url = buildString {
                    append("$base/v1/items/$nextId/play/master.m3u8?stream=$token")
                    if (capsParam.isNotEmpty()) append("&caps=$capsParam")
                    append("&q=high")
                }
                val req = okhttp3.Request.Builder().url(url).build()
                streamHttpClient.newCall(req).execute().use { /* discard body */ }
            }
        }
    }

    /**
     * Promotes a runtime ExoPlayer / HLS error to the Ready→Error transition
     * so PlayerScreen can render a recovery message instead of leaving the
     * surface black + frozen. Called from the Player.Listener.onPlayerError
     * path in PlayerScreen; idempotent on already-Error state. [positionMs]
     * is where the play stopped, and where [tryAgain] starts it; null: where
     * it was started.
     */
    fun reportPlaybackError(
        code: String,
        message: String?,
        type: String? = null,
        httpStatus: Int? = null,
        failedUrl: String? = null,
        positionMs: Long? = null,
    ) {
        val extra = buildMap<String, String> {
            put("code", code)
            put("msg", redactAddresses(message ?: ""))
            type?.takeIf { it.isNotBlank() }?.let { put("type", it) }
            httpStatus?.let { put("http_status", it.toString()) }
            failedUrl?.takeIf { it.isNotBlank() }?.let { put("url", redactAddresses(it.substringBefore('?'))) }
        }
        if (requests.telemetry) telemetry.event("playback_error", extra = extra)
        // The player gives up: a stall it was in ends there.
        quality?.stop("error")
        errorReports.gaveUp()
        if (_state.value !is PlayerUiState.Error && _state.value !is PlayerUiState.NotAvailable) {
            // The title's own playlist gone (404) is a title that isn't there;
            // a 401 that ends the play is on a token just signed anew
            // (recoverFromError): the server doesn't take the sign-in.
            val cause = stopCauseOf(code, httpStatus, failedUrl)
            // An extra's: gone, or under the viewer's rating cap — not
            // available, as when its detail no longer names it.
            if (cause == StopCause.Removed && mode is PlayMode.Extra) {
                _state.value = PlayerUiState.NotAvailable(link)
                return
            }
            (_state.value as? PlayerUiState.Ready)?.let { cur ->
                again = Again(
                    quality = cur.currentQuality,
                    atSec = positionMs?.let { (it / 1000L).toInt() } ?: cur.resumePositionSec,
                )
            }
            _state.value = PlayerUiState.Error(
                cause,
                details = httpStatus?.let { "HTTP $it" } ?: code.takeIf { cause != StopCause.NoAnswer },
            )
        }
    }

    /** What a bug report says it is about: the title, and the extra played. */
    private val reportContext: Map<String, String>
        get() = buildMap {
            put("itemId", itemId)
            (mode as? PlayMode.Extra)?.let { put("extraId", it.extraId) }
        }

    /**
     * The automatic report's part of a player error, apart from
     * [reportPlaybackError] (telemetry + error page) on purpose: EVERY error
     * the player is past goes in too, so a flaky rung lands on the backlog
     * even when the viewer saw no error page. [before] is the play as it
     * failed, [recovery] what was answered. One report per trouble, sent once
     * it is known how it ended (PlayerErrorReport.kt). No screenshot on TV:
     * PixelCopy of the video SurfaceView plane comes out black.
     */
    private fun reportPlayerErrorBug(
        error: androidx.media3.common.PlaybackException,
        before: PlayerUiState.Ready?,
        recovery: Recovery,
        positionSec: Long,
        playWhenReady: Boolean,
    ) {
        val description = buildString {
            append(error.errorCodeName)
            error.message?.let { append(" — ").append(it) }
            append('\n')
            append(error.stackTraceToString())
        }.take(8 * 1024)
        // Stash for the stop's manual "report this problem".
        lastTechnicalError = description
        val context = buildMap {
            putAll(reportContext)
            put("positionSec", positionSec.toString())
            put("screen", "player")
            before?.let {
                put("quality", it.currentQuality)
                streamMode(mode, it.playInfo)?.let { served -> put("mode", served) }
            }
        }
        errorReports.error(
            error.errorCodeName, description, context, decoderFacts(error), stepName(recovery), playWhenReady,
        )
    }

    /** A step of the recovery as a report lists it, with its try at the spot. */
    private fun stepName(r: Recovery): String = when (r) {
        is Recovery.StepDown -> "step_down ${r.quality}"
        is Recovery.Reload -> "reload ${recovery.reloadsTried}"
        Recovery.RetryInPlace -> "in_place ${recovery.inPlaceTried}"
        Recovery.SignAnew -> "sign_anew"
        Recovery.Wait -> "wait"
        Recovery.GiveUp -> "give_up"
    }

    /**
     * Manual report from the terminal error UI's "Report this problem" row —
     * the user-visible counterpart of [reportPlayerErrorBug]'s silent auto
     * report (web parity: PlayerPage's "Report a bug" button on the fatal
     * overlay). Files directly through BugReporter.reportManual with the same
     * technical string the auto report shipped (a failed prepare's own, which
     * never hit onPlayerError; else the stop's details or its cause) and
     * maps the outcome onto [errorReport] exactly like the Settings picker,
     * so the error screen can show the inline "Filed bug #N" / failure line.
     * Recovery logic is untouched — this only runs once the state is already
     * terminally Error.
     */
    fun fileTerminalErrorBug() {
        if (_errorReport.value is BugReportState.Sending) return
        val stop = state.value as? PlayerUiState.Error ?: return
        val description = lastTechnicalError ?: stop.details ?: stop.cause.name
        if (requests.telemetry) telemetry.event("bug_report_manual", extra = mapOf("screen" to "player"))
        _errorReport.value = BugReportState.Sending
        viewModelScope.launch {
            val outcome = try {
                val resp = bugReporter.reportManual(
                    title = "Playback failed",
                    description = description,
                    context = mapOf("screen" to "player") + reportContext,
                )
                BugReportState.Filed(id = resp.id, duplicate = resp.duplicate)
            } catch (e: Exception) {
                BugReportState.Failed(
                    when ((e as? retrofit2.HttpException)?.code()) {
                        429 -> "Too many reports right now — try again in a few minutes."
                        503 -> "Bug reporting isn't set up on this server."
                        else -> "Couldn't send the report. Check your connection and try again."
                    },
                )
            }
            // Said on the stop it is of: after a try again it is not the
            // next one's.
            if (_state.value === stop) _errorReport.value = outcome
        }
    }

    /** Persists the current position. Called periodically by PlayerScreen
     *  AND once more in onDispose when the user leaves the player. Uses
     *  appScope so the terminal save survives ViewModel.onCleared() — the
     *  in-flight POST would otherwise be cancelled before OkHttp dispatched
     *  it, leaving the resume position stale on the next library refresh.
     *  Nothing where the mode keeps no progress. The save, counted until it
     *  is answered ([ProgressSaves]); null where none was sent. */
    fun reportProgress(positionSec: Int, durationSec: Int): kotlinx.coroutines.Job? {
        if (!requests.progress || positionSec <= 0 || held || givenUp) return null
        // Named as the save leaves, not once it goes out: the session may have
        // ended by then.
        val session = play
        val body = ProgressBody(
            positionSec = positionSec,
            durationSec = durationSec,
            session = session?.lastId,
            tracks = choices.sent.takeIf { it.audio != null || it.subtitle != null },
        )
        return progressSaves.send(appScope) {
            runCatching {
                val account = playsForAccount.account() ?: return@runCatching
                api.postProgress(itemId, body, account)
            }.onFailure { e ->
                // Refused: another device has taken the title over.
                if (e is retrofit2.HttpException && e.code() == 410 && playAnswerOf(e)?.moved == true) session?.movedAway()
            }
        }
    }

    /** Another device takes the title over: its session is let go of, not
     *  ended, and nothing is said or saved of the title after this. */
    fun giveUp() {
        givenUp = true
        play?.drop()
    }

    /** The account's audio tracks of the title, with those a TV whose output
     *  takes 5.1 is told of: what a start's track is looked up in. */
    suspend fun surroundAudioTracks(): List<InfoAudio> = runCatching {
        val caps = withContext(Dispatchers.IO) { capsQueryWithEac3(playCaps().query) }
        api.playInfo(itemId, caps = caps.ifEmpty { null }, quality = "high").audioTracks
    }.getOrDefault(emptyList())

    /** Held while a player of this screen is up, closed with its last save:
     *  a page that resumes as the player goes reads the position after it. */
    fun holdSaves(): ProgressSaves.Hold = progressSaves.hold()

    /** Marks this item watched on chino-api so the green "watched" badge
     *  appears on its poster and continue-watching substitutes the next
     *  episode. Fire-and-forget; idempotent — chino-api just bumps the
     *  watched_at timestamp on a second call. Called from PlayerScreen
     *  when the user enters the credits segment OR crosses 95 % of the
     *  duration, whichever fires first. A `markedWatched` flag in
     *  PlayerScreen guards against the two paths firing twice in the
     *  same session. Nothing where the mode marks nothing watched. */
    fun reportWatched() {
        if (!requests.watched || held || givenUp) return
        // Counted as the saves are: a page resuming reads after it.
        progressSaves.send(appScope) {
            runCatching {
                val account = playsForAccount.account() ?: return@runCatching
                api.postWatched(itemId, account)
            }
        }
    }

    /** Fire-and-forget telemetry — never blocks playback. Auto-stamps device /
     *  app / network context via the shared Telemetry singleton. Nothing
     *  where the mode sends none of the player's events. */
    fun reportTelemetry(kind: String, payload: Map<String, String> = emptyMap()) {
        if (!requests.telemetry) return
        telemetry.event(kind, itemId = itemId, extra = payload)
    }

    /** Playback has begun. An extra's one event, once however often it plays:
     *  trailer_play with the extra's id and local, as chino-web reports a
     *  trailer this server plays. A title's play is one of the player's own
     *  events. */
    fun reportStarted() {
        val extra = mode as? PlayMode.Extra ?: return
        if (started) return
        started = true
        telemetry.event("trailer_play", itemId = extra.itemId, extra = mapOf("extra_id" to extra.extraId, "local" to "true"))
    }

    /** The title's trailer link opened instead of an extra not there, as
     *  Detail reports its link. */
    fun reportLinkLaunch() = telemetry.event("trailer_launch", itemId = itemId)

    /** The app went to the background while the player was up: a stall ends
     *  there, a start not made yet was hidden, and the quality reports go. */
    fun onHidden() {
        quality?.hidden()
        telemetry.flush()
    }

    /** The player screen closed: a stall ends there, the quality reports go,
     *  and the play session ends. */
    override fun onCleared() {
        quality?.stop("exit")
        errorReports.left()
        telemetry.flush()
        leaveSession()
        super.onCleared()
    }

    /** The screen is left - another one over it, or the app in the background
     *  (the remote's Home): no stream is held meanwhile. */
    fun onLeft() {
        away = true
        if (!handedOn) play?.park()
    }

    /** The screen is shown again. A player that is up takes its place only as
     *  it plays ([reportPlay]); one still being prepared takes it now. */
    fun onShown() {
        away = false
        if (!handedOn && _state.value !is PlayerUiState.Ready) play?.resume()
    }

    /** The player is left for good, or the person cancels: the session ends. */
    fun leaveSession() {
        if (!handedOn) play?.close()
    }

    /** What the player does, for the session's beats; [moved] where it was
     *  put to another place. */
    fun reportPlay(report: PlayReport, moved: Boolean = false) {
        // A screen that was left takes no place back, whatever its player
        // still says of itself.
        if (handedOn || away) return
        play?.report(report, moved)
    }

    /** The next title's screen plays on in this session: it is handed to it. */
    fun handOn() {
        val session = play ?: return
        val state = session.state.value
        if (state !is SessionState.Open && state != SessionState.Parked) return
        handedOn = true
        playWatch?.cancel()
        sessions?.handOn(session)
    }

    /** [url] as the player is to ask it now: in its play session, with the
     *  session's pass. Blocking while the session is not there to ask with,
     *  so never on the main thread. */
    fun signed(url: String): String = play?.sign(url, streamTokens::valid) ?: url

    /** The account's stream token, held for [passNow] from when a session
     *  is not to be had: the screen must not wait for one. */
    @Volatile
    private var accountToken: String? = null

    /** The pass the screen builds an address of its own with: the session's,
     *  the account's token while none is held, else [built], the one the
     *  play's links were built with - a session's, maybe, that has ended. */
    fun passNow(built: String): String {
        val session = play ?: return built
        if (session.state.value == SessionState.None) return accountToken?.takeIf { it.isNotEmpty() } ?: built
        return session.pass() ?: built
    }

    /** **stop** on one of the streams in the way. */
    fun stopOther(id: String) {
        val session = play ?: return
        val shown = _playingElsewhere.value ?: return
        if (shown.stopping != null) return
        _playingElsewhere.value = shown.copy(stopping = id, failure = null)
        viewModelScope.launch {
            val failure = runCatching { session.stopOther(id) }.exceptionOrNull()
            if (failure is kotlinx.coroutines.CancellationException) throw failure
            _playingElsewhere.update { it?.copy(stopping = null, failure = failure?.let(::loadFailureOf)) }
        }
    }

    /** The session this screen plays in: the one the player before it handed
     *  on, else a new one for what plays. */
    private fun session(): PlaySession? {
        val sessions = sessions ?: return null
        play?.takeIf { it.state.value != SessionState.Closed }?.let { return it }
        val extraId = (mode as? PlayMode.Extra)?.extraId
        val handed = sessions.takeHanded()
        // One started for another device opens its own: it names what it takes
        // over.
        val taken = handed?.takeIf {
            order == null && (it.state.value is SessionState.Open || it.state.value == SessionState.Parked)
        }
        if (taken == null) handed?.close()
        val session = taken?.also { it.show(itemId, extraId, atOnce = true) }
            ?: sessions.play(itemId, extraId, hidden = away, from = order?.takeIf { it.over == null }?.wish?.session) {
                playsForAccount.account()
            }
        play = session
        playWatch?.cancel()
        playWatch = viewModelScope.launch { session.state.collect(::onSession) }
        return session
    }

    /** What the screen shows of where its session stands. */
    private fun onSession(state: SessionState) {
        if (handedOn) return
        when (state) {
            // Only before the title plays: nothing is up to be stopped.
            is SessionState.Busy -> _playingElsewhere.value = PlayingElsewhere(state.maxStreams, state.sessions)
            is SessionState.Stopped -> {
                _playingElsewhere.value = null
                _state.value = PlayerUiState.StreamStopped(state.by, state.name)
            }
            // The account may not see the title: it isn't there.
            SessionState.Missing -> {
                _playingElsewhere.value = null
                _state.value = if (mode is PlayMode.Extra) {
                    PlayerUiState.NotAvailable(link)
                } else {
                    PlayerUiState.Error(StopCause.Removed)
                }
            }
            SessionState.None -> {
                _playingElsewhere.value = null
                viewModelScope.launch {
                    accountToken = withContext(Dispatchers.IO) { runCatching(streamTokens::valid).getOrNull() }
                }
            }
            is SessionState.Open, SessionState.Closed -> _playingElsewhere.value = null
            SessionState.Opening, SessionState.Parked -> Unit
            SessionState.Moved -> {
                _playingElsewhere.value = null
                givenUp = true
                _moved.value = true
            }
        }
    }

    /** A link of the player's was refused as its session's end: asks the
     *  session, and prepares the player again where it may play. Asked from
     *  the thread that loads it, and once for the links refused together. */
    fun onLinkRefused() {
        viewModelScope.launch {
            if (refusal?.isActive != true) refusal = reloadAfter { it.check() }
        }
    }

    /** A link waits, or no more, for the server to check the session. */
    fun onLinkHeld(held: Boolean) {
        heldLinks.addAndGet(if (held) 1 else -1)
    }

    /** Once [ask] has said where the session stands, the player is prepared
     *  again where it may play: at once, and then no sooner than
     *  [SESSION_RELOAD_GAP_MS] after that. */
    private fun reloadAfter(ask: suspend (PlaySession) -> SessionState): kotlinx.coroutines.Job? {
        val session = play ?: return null
        return viewModelScope.launch {
            val state = ask(session)
            if (state !is SessionState.Open && state != SessionState.None) return@launch
            reloadedAt?.let { kotlinx.coroutines.delay((SESSION_RELOAD_GAP_MS - (clock() - it)).coerceAtLeast(0L)) }
            reloadedAt = clock()
            _reloads.value += 1
        }
    }

    /** What has been tried about trouble at the current spot of the title —
     *  kept across the reloads it starts (see [PlaybackRecovery]), until the
     *  viewer tries again. */
    private var recovery = PlaybackRecovery()

    /** When ([clock]) the links of this play were last signed anew; null
     *  while they never were. */
    private var signedAnewAt: Long? = null

    /**
     * A player error at [positionMs]: what to do about it, by how the title
     * is served (PlaybackRecovery; an extra is packaged, [streamMode]). An
     * on-the-fly title steps down its ladder (high→medium→low: the transcode
     * still warming the high rung while medium has been cached for hours),
     * by the names the menu shows, to a rung of the same name where no other
     * is left, and is tried in place at its last; a
     * packaged one is tried again in place, then rebuilt at its quality —
     * never put on the on-the-fly ladder. A step down or a reload is started
     * here and goes on at the position; retrying in place and giving up are
     * the screen's to do.
     *
     * A 401 on the media ([httpStatus]) is the stream token, not the stream:
     * a new token is signed and the player rebuilt with it where it stood, at
     * its quality, saying nothing - paused where it was paused, [playing]
     * false ([Recovery.SignAnew]). The same link is never asked for again.
     * A 401 on a token just signed anew ([signsAnew]) ends the play.
     */
    fun recoverFromError(positionMs: Long, httpStatus: Int? = null, playing: Boolean = true): Recovery {
        val cur = _state.value as? PlayerUiState.Ready ?: return Recovery.GiveUp
        if (httpStatus == 401) {
            return if (play?.pass() != null) onPassRefused(positionMs) else onTokenRefused(cur, positionMs, playing)
        }
        val r = recovery.onError(streamMode(mode, cur.playInfo), cur.currentQuality, positionMs, shownQualities(cur.playInfo))
        carryOut(r, cur, positionMs, cause = "error", playing = playing)
        return r
    }

    /**
     * A mid-stream stall at [positionMs] — buffering for a while without an
     * error (the BRAVIA's "stutters every few minutes but never errors").
     * An on-the-fly title steps down as on an error; a packaged one that is
     * fetching with nothing buffered is left to it, else it is nudged in
     * place and rebuilt at its quality after that. A player built anew for
     * it is paused where [playing] is false.
     */
    fun recoverFromStall(positionMs: Long, loading: Boolean, bufferedAheadMs: Long, playing: Boolean = true): Recovery {
        val cur = _state.value as? PlayerUiState.Ready ?: return Recovery.Wait
        // Its requests are held until the session is there to ask with, or
        // until the server can check it: no quality answers that.
        val held = play?.state?.value
        if (held == SessionState.Opening || held == SessionState.Parked || heldLinks.get() > 0) return Recovery.Wait
        val r = recovery.onStall(
            streamMode(mode, cur.playInfo), cur.currentQuality, positionMs, loading, bufferedAheadMs, shownQualities(cur.playInfo),
        )
        if (r != Recovery.Wait) errorReports.step("stall_${stepName(r)}", playing)
        carryOut(r, cur, positionMs, cause = "stall", playing = playing)
        return r
    }

    /**
     * A player error, as the player screen hands it on: read
     * ([readPlayerError]), recovered from ([recoverFromError]; a master's
     * 404 is given up at once), its automatic report filed and the error
     * page put up as [playerErrorSteps] says. [positionMs] and
     * [playWhenReady] are the player's as it failed. True where the screen
     * prepares the same player again where it stands.
     */
    fun onPlayerError(error: androidx.media3.common.PlaybackException, positionMs: Long, playWhenReady: Boolean): Boolean {
        // A session's end is none of the stream's troubles: no report is
        // filed, and nothing steps down.
        if (sessionRefusalOf(error) == SESSION_ENDED) {
            onLinkRefused()
            return false
        }
        val reading = readPlayerError(error, playWhenReady)
        val before = _state.value as? PlayerUiState.Ready
        val recovery = if (reading.manifestMissing) {
            Recovery.GiveUp
        } else {
            recoverFromError(positionMs, reading.httpStatus, reading.playing)
        }
        val steps = playerErrorSteps(error, reading, recovery)
        if (steps.fileReport) {
            reportPlayerErrorBug(error, before, recovery, positionSec = positionMs / 1000L, playWhenReady)
        } else {
            // A token signed anew is no fault of its own.
            errorReports.step(stepName(recovery), playWhenReady)
        }
        steps.stop?.let { reportPlaybackError(it.code, it.message, it.type, it.httpStatus, it.failedUrl, positionMs) }
        return steps.prepareInPlace
    }

    /** A 401 on a session's pass: another session is opened, and the player
     *  is prepared where it stands - built anew for none of it. */
    private fun onPassRefused(positionMs: Long): Recovery {
        val now = clock()
        if (!signsAnew(signedAnewAt?.let { now - it })) return Recovery.GiveUp
        signedAnewAt = now
        reportTelemetry("stream_token_renew", mapOf("position_sec" to (positionMs / 1000L).toString()))
        reloadAfter { it.renew() }
        return Recovery.SignAnew
    }

    private fun onTokenRefused(cur: PlayerUiState.Ready, positionMs: Long, playing: Boolean): Recovery {
        val now = clock()
        val atSec = (positionMs / 1000L).toInt()
        if (!signsAnew(signedAnewAt?.let { now - it })) {
            // Not taken either: forgotten, so what asks next gets another.
            cur.streamToken.takeIf { it.isNotEmpty() }?.let { refused ->
                appScope.launch(Dispatchers.IO) { streamTokens.refused(refused) }
            }
            return Recovery.GiveUp
        }
        signedAnewAt = now
        reportTelemetry("stream_token_renew", mapOf("position_sec" to atSec.toString()))
        prepare(
            quality = cur.currentQuality,
            atSec = atSec,
            refusedToken = cur.streamToken.takeIf { it.isNotEmpty() },
            paused = !playing,
        )
        return Recovery.SignAnew
    }

    private fun carryOut(r: Recovery, cur: PlayerUiState.Ready, positionMs: Long, cause: String, playing: Boolean) {
        val atSec = (positionMs / 1000L).toInt()
        when (r) {
            is Recovery.StepDown -> {
                stepDown = StepDown(
                    quality = r.quality,
                    fromOriginal = playsOriginal(streamMode(mode, cur.playInfo), cur.currentQuality),
                    stalled = cause == "stall",
                    previous = qualityLabel(cur.currentQuality, cur.playInfo),
                )
                if (requests.telemetry) {
                    telemetry.event(
                        "quality_fallback",
                        extra = mapOf("from" to cur.currentQuality, "to" to r.quality, "cause" to cause),
                    )
                }
                prepare(quality = r.quality, atSec = atSec, paused = !playing)
            }
            is Recovery.Reload -> {
                reportTelemetry(
                    "playback_reload",
                    mapOf("quality" to r.quality, "cause" to cause, "position_sec" to atSec.toString()),
                )
                prepare(quality = r.quality, atSec = atSec, paused = !playing)
            }
            Recovery.RetryInPlace ->
                reportTelemetry("playback_retry", mapOf("cause" to cause, "position_sec" to atSec.toString()))
            Recovery.SignAnew, Recovery.Wait, Recovery.GiveUp -> Unit
        }
    }

    companion object {
        fun factory(
            container: AppContainer,
            mode: PlayMode,
            order: StartOrder? = null,
            again: Stands? = null,
            startsPaused: Boolean = false,
        ) = viewModelFactory {
            initializer {
                PlayerViewModel(
                    order = order,
                    again = again,
                    startsPaused = startsPaused,
                    api = container.chinoApi,
                    streamTokens = container.streamTokenManager,
                    settingsStore = container.settings,
                    telemetry = container.telemetry,
                    bugReporter = container.bugReporter,
                    mode = mode,
                    appScope = container.appScope,
                    progressSaves = container.progressSaves,
                    streamHttpClient = container.streamHttpClient,
                    baseUrl = container.baseUrl,
                    playCaps = container::playCaps,
                    subtitleLanguages = container.subtitleLanguages::get,
                    takesReports = container.serverFeatures::feedback,
                    playsFor = { container.accountStore.snapshotBlocking().activeAccount?.id },
                    playbackSettings = container.playbackSettings,
                    sessions = container.playSessions,
                )
            }
        }
    }
}
