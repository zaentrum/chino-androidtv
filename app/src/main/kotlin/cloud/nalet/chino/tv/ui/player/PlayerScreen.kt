package cloud.nalet.chino.tv.ui.player

import cloud.nalet.chino.tv.ui.theme.ChinoFg
import cloud.nalet.chino.tv.ui.theme.rememberItemFocus
import cloud.nalet.chino.tv.ui.theme.focusStyle
import cloud.nalet.chino.tv.ui.theme.FocusKind
import cloud.nalet.chino.tv.ui.theme.ChinoFocus
import cloud.nalet.chino.tv.ui.theme.ChinoButton
import cloud.nalet.chino.tv.ui.theme.ChinoAccent
import cloud.nalet.chino.tv.ui.theme.ChinoBg
import cloud.nalet.chino.tv.ui.theme.ChinoMuted
import cloud.nalet.chino.tv.ui.theme.ChinoSurface
import cloud.nalet.chino.tv.ui.theme.ChinoBorder
import cloud.nalet.chino.tv.ui.theme.ChinoText
import cloud.nalet.chino.tv.ui.theme.ChoiceNote
import cloud.nalet.chino.tv.ui.theme.ChoiceRow
import cloud.nalet.chino.tv.ui.theme.focusFirstOf
import cloud.nalet.chino.tv.data.devices.AskAnswer
import cloud.nalet.chino.tv.data.devices.DeviceAsk
import cloud.nalet.chino.tv.data.devices.Leaving
import cloud.nalet.chino.tv.data.devices.StartControls
import cloud.nalet.chino.tv.data.devices.StartOrder
import cloud.nalet.chino.tv.data.devices.StartWish
import cloud.nalet.chino.tv.data.devices.carryOut
import cloud.nalet.chino.tv.data.play.SessionState
import cloud.nalet.chino.tv.ui.devices.DeviceList
import cloud.nalet.chino.tv.ui.devices.statusLine
import cloud.nalet.chino.tv.R
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.Spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.upstream.DefaultAllocator
import androidx.media3.ui.PlayerView
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import cloud.nalet.chino.tv.KeyEventBus
import cloud.nalet.chino.tv.data.api.Segment
import cloud.nalet.chino.tv.data.model.Trailer
import cloud.nalet.chino.tv.ui.trailer.launchTrailerLink
import cloud.nalet.chino.tv.ui.trailer.trailerLinkLabel
import com.composables.icons.lucide.ChevronDown
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.SkipForward
import com.composables.icons.lucide.Youtube
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Full-screen playback. UX matches chino-web's PlayerPage:
 *  - Auto-resume: seeks to the saved progress on start, no dialog (chino-web b6a9437)
 *  - Auto-hide controls; remote activity re-shows them for 4s
 *  - Subtitle + quality pickers reached via the chrome's bottom-bar buttons.
 *  - Title overlay top-left
 *  - Progress reported every 10s + on dispose
 *  - Telemetry batched for chino-api log aggregator
 * A title's extra — its trailer — plays here too (PlayMode.Extra), with the
 * same chrome, menus and remote: from the start, with no progress, segments,
 * previews or up next, and it closes at its end (onClose).
 */

/** How long a mid-stream rebuffer must persist before the player does something
 *  about it (PlaybackRecovery: an on-the-fly title drops a quality rung, a
 *  packaged one is retried in place). The playback buffer is huge (4 min), so
 *  entering STATE_BUFFERING means it fully drained; 12 s of continued stall past
 *  that is clearly the current rung out-running what the server's storage can
 *  serve under contention — the BRAVIA 4K-high "stutters every few minutes but never
 *  errors" case. */
private const val REBUFFER_FALLBACK_MS = 12_000L

/** Kinds the manual "Skip …" pill handles. Post-credits previews are excluded —
 *  they get the "Next episode ▶" card instead (see [isPostCreditsPreview]). */
private val SKIPPABLE_MANUAL_KINDS = setOf("intro", "recap", "credits")

/** The kinds that offer something in the corner: those, and a teaser. */
private val SHOWN_KINDS = SKIPPABLE_MANUAL_KINDS + "preview"

@Composable
fun PlayerScreen(
    viewModel: PlayerViewModel,
    onPlayNext: ((String) -> Unit)? = null,
    // Pops the player and lands on the library/home root. Full-screen playback
    // hides the persistent nav rail, so the chrome carries its own explicit
    // Home affordance next to Back (chino-web parity). Optional so existing
    // call sites / previews compile; when null the Home button is hidden.
    onHome: (() -> Unit)? = null,
    // Leaves the player, back to where it was opened from, as BACK does from
    // a playing one: the remote's Stop, and the end of the media where the
    // mode closes at its end (an extra, back to its title —
    // PlayMode.closesAtEnd).
    onClose: (() -> Unit)? = null,
    // Whether this is still the screen on top. One that was left stays
    // composed while it fades: it looks for no next title then, and builds no
    // player for a title that is prepared only now.
    isOnTop: () -> Boolean = { true },
) {
    val state by viewModel.state.collectAsState()
    val elsewhere by viewModel.playingElsewhere.collectAsState()
    // A player that is up has the remote's keys to itself (ExoPlayback).
    if (state !is PlayerUiState.Ready) StopKey(onClose)
    val context = LocalContext.current
    // The control bar's focus, kept while a quality's pick rebuilds the
    // player: the focus comes back to the quality button there too.
    val barFocus = remember { ControlBarFocus() }
    // What another of the person's devices asks of this TV: taken by this
    // screen, done by the player that is up in it.
    val up = remember { UpPlayer() }
    val askedPlayers = remember(context) { (context.applicationContext as cloud.nalet.chino.tv.ChinoTvApp).container.askedPlayers }
    TakesAsks(askedPlayers, up, viewModel, onClose, isOnTop)
    // The play session ends as the screen is left - the remote's Home too -
    // and is taken again as the title plays.
    val screen = LocalLifecycleOwner.current
    DisposableEffect(screen, viewModel) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) viewModel.onLeft()
            if (event == Lifecycle.Event.ON_START) viewModel.onShown()
        }
        screen.lifecycle.addObserver(observer)
        onDispose {
            screen.lifecycle.removeObserver(observer)
            viewModel.onLeft()
        }
    }
    val dispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
    // Opened for another device's start: the title is loaded and held under
    // the loader until it may play.
    val order = viewModel.order
    var pending by remember(order) { mutableStateOf(order != null && order.over?.done != true) }
    if (order != null) {
        val started = remember(order) { startedPlayer(viewModel, up) }
        LaunchedEffect(order) {
            carryOut(order, started) { viewModel.playSession }
            if (order.result().done) pending = false
        }
        // Gone before the start was done: somebody here left it.
        DisposableEffect(order) { onDispose { order.left() } }
    }
    // Another device took the title over, as a beat, a place's save or a
    // request for the stream was told: the player leaves without a word.
    val moved by viewModel.moved.collectAsState()
    LaunchedEffect(moved) {
        if (moved) {
            up.pause()
            viewModel.giveUp()
            onClose?.invoke() ?: dispatcher?.onBackPressed()
        }
    }
    // As many streams play as the account may: asked before anything plays.
    // Not under a start: whoever asked for it is told.
    elsewhere?.takeUnless { pending }?.let { asking ->
        PlayingElsewhereDialog(
            elsewhere = asking,
            onStop = viewModel::stopOther,
            onCancel = {
                viewModel.leaveSession()
                onClose?.invoke() ?: dispatcher?.onBackPressed()
            },
        )
        return
    }
    // Under a start nothing of the player is read out, or shown.
    Box(modifier = if (pending) Modifier.clearAndSetSemantics {} else Modifier) {
    when (val s = state) {
        PlayerUiState.Preparing -> Centered("Preparing…")
        is PlayerUiState.StreamStopped -> StreamStoppedScreen(
            by = s.by,
            name = s.name,
            onBack = { onClose?.invoke() ?: dispatcher?.onBackPressed() },
        )
        is PlayerUiState.Error -> {
            val report by viewModel.errorReport.collectAsState()
            val reportsTaken by viewModel.reportsTaken.collectAsState()
            PlayerStopScreen(
                cause = s.cause,
                details = s.details,
                onTryAgain = viewModel::tryAgain,
                // onClose leaves once: the screen is still pressed while
                // it fades.
                onBack = { onClose?.invoke() ?: dispatcher?.onBackPressed() },
                report = report,
                onReport = viewModel::fileTerminalErrorBug.takeIf { reportsTaken },
            )
        }
        is PlayerUiState.NotAvailable -> NotAvailableScreen(
            link = s.link,
            onOpenLink = { link ->
                viewModel.reportLinkLaunch()
                launchTrailerLink(context, link)
            },
        )
        // Another load starts anew, also where it is done before "Preparing…"
        // was drawn.
        is PlayerUiState.Ready -> key(s.reloadKey) {
            if (remember { isOnTop() }) {
                ExoPlayback(s, viewModel, onPlayNext, onHome, onClose, isOnTop, barFocus, up)
            } else {
                Centered("Preparing…")
            }
        }
    }
    }
    if (pending && order != null) StartingHere(order)
}

/** Over a player that is being started: the loader alone. A key of the remote
 *  ends the start (AskedPlayers.takesKey); a screen reader says "loading", and
 *  its select ends it too. */
@Composable
private fun StartingHere(order: StartOrder) {
    val loading = stringResource(R.string.remote_loading)
    Box(
        modifier = Modifier.fillMaxSize().background(Color.Black).semantics(mergeDescendants = true) {
            contentDescription = loading
            liveRegion = LiveRegionMode.Polite
            onClick {
                order.press()
                true
            }
        },
    ) {
        BufferingIndicator()
    }
    BackHandler { order.press() }
}

/** The remote's Stop while no player is up: the title is prepared, has
 *  stopped, or isn't available. */
@Composable
private fun StopKey(onClose: (() -> Unit)?) {
    val close by rememberUpdatedState(onClose)
    DisposableEffect(Unit) {
        val handler: (android.view.KeyEvent) -> Boolean = { closesOnStop(it, close) }
        KeyEventBus.register(handler)
        onDispose { KeyEventBus.clear(handler) }
    }
}

/** Whether [e] is the remote's Stop, which is the player's then: its press
 *  leaves by [onClose], once however long it is held. */
private fun closesOnStop(e: android.view.KeyEvent, onClose: (() -> Unit)?): Boolean {
    if (e.keyCode != android.view.KeyEvent.KEYCODE_MEDIA_STOP || onClose == null) return false
    if (e.action == android.view.KeyEvent.ACTION_DOWN && e.repeatCount == 0) onClose()
    return true
}

/**
 * An extra that is not there to play: "trailer not available", and the
 * title's trailer link when it has one — opened in the YouTube app where it
 * is one of its. BACK leaves the player, as from the error screen.
 */
@Composable
private fun NotAvailableScreen(link: Trailer?, onOpenLink: (Trailer) -> Unit) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(link) { if (link != null) runCatching { focus.requestFocus() } }
    Column(
        modifier = Modifier.fillMaxSize().background(Color.Black).padding(64.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(24.dp, Alignment.CenterVertically),
    ) {
        Text(
            // A heading, in the mono face: lowercase.
            text = "trailer not available",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.SemiBold,
            color = ChinoFg,
        )
        if (link != null) {
            ChinoButton(
                onClick = { onOpenLink(link) },
                modifier = Modifier.focusRequester(focus),
            ) {
                androidx.tv.material3.Icon(Lucide.Youtube, contentDescription = null, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text(text = trailerLinkLabel(link))
            }
        }
    }
}

@Composable
private fun ExoPlayback(
    ready: PlayerUiState.Ready,
    viewModel: PlayerViewModel,
    onPlayNext: ((String) -> Unit)?,
    onHome: (() -> Unit)?,
    onClose: (() -> Unit)?,
    isOnTop: () -> Boolean,
    barFocus: ControlBarFocus,
    up: UpPlayer,
) {
    val context = LocalContext.current
    val appContainer = remember(context) { (context.applicationContext as cloud.nalet.chino.tv.ChinoTvApp).container }
    // One player at a time (OnePlayer.kt): this screen's is built once the
    // one before it is released, the previous episode's too, whose screen
    // is still up when auto play next opens this one (issue 19).
    val onePlayer = appContainer.onePlayer
    // The player's .sup sidecars on disk, its own until it is released
    // (SupFiles.kt).
    val sidecarFiles = remember(ready.masterUrl, ready.reloadKey) { SupSidecarCache.of(context).session() }
    // Key the ExoPlayer factory on (masterUrl + reloadKey) so switchQuality
    // tears down + rebuilds the player with the new ?q= URL. The ViewModel
    // bumps reloadKey on every prepare() that follows a switchQuality call.
    val player = remember(ready.masterUrl, ready.reloadKey) {
        // What this player says of how it plays, for the quality reports
        // (QoeAnalytics): its events, and its data source's segment timings.
        val qoe = viewModel.quality?.let { QoeAnalytics(it) }
        // OkHttp over the AppContainer's stream client, shared with every
        // segment fetch (streamDataSourceFactory, StreamPlayer.kt).
        val httpFactory = streamDataSourceFactory(appContainer).apply { qoe?.let { setTransferListener(it) } }
        // In a play session every address is asked with the pass that holds
        // as it is asked, and the session's refusals are answered there
        // (PlaySigning).
        val signing = SessionDataSource.Factory(
            httpFactory,
            viewModel::signed,
            ended = viewModel::onLinkRefused,
            held = viewModel::onLinkHeld,
        )
        // The subtitles, side-loaded (SubtitleChoices.kt): the sidecars of
        // /v1/items/{id}/subtitles, then the text streams of the original
        // file /play/info lists, each at the WebVTT chino-stream extracts of
        // it. The MIME type picks the decoder (PGS and the other picture
        // formats their own: a .sup file's is SupParser, SupSubtitles.kt);
        // the language is all a picture subtitle says of itself. The menu
        // knows each by its id ("side:…", "emb:…"). FORCED
        // and the deaf and hard of hearing as chino-api, the file or the
        // name say: the subtitle rule reads them, Media3 is told to ignore
        // them. A file's default flag is not passed on: it counts for nothing.
        val sideSubs = ready.sideLoadedSubtitles.map { sub ->
            MediaItem.SubtitleConfiguration.Builder(android.net.Uri.parse(sub.url))
                .setId(sub.id)
                .setMimeType(sub.mimeType)
                .setLanguage(sub.language)
                .setLabel(sub.label)
                .setSelectionFlags(if (sub.forced) C.SELECTION_FLAG_FORCED else 0)
                .setRoleFlags(if (sub.sdh) C.ROLE_FLAG_DESCRIBES_MUSIC_AND_SOUND else 0)
                .build()
        }
        // chino-stream's retry rules: a segment's 404 is retried with a
        // backoff, a master's fails at once (StreamLoadErrorPolicy).
        val retryPolicy = StreamLoadErrorPolicy()
        // The HLS master + the side-loaded subtitle tracks on one MediaItem.
        val mediaItem = MediaItem.Builder()
            .setUri(ready.masterUrl)
            .setMimeType(MimeTypes.APPLICATION_M3U8)
            .setSubtitleConfigurations(sideSubs)
            .build()
        // Big playback buffer to ride out the server's storage read-latency
        // spikes (the "lags every ~5 min" rebuffering): chino-stream segment
        // serves stall up to ~17s under storage contention, and the 50s ExoPlayer default drains
        // before the stall clears. Mirror chino-web's PlayerPage hls.js config
        // (maxBufferLength 300 / backBuffer 60) — buffer up to 4 min ahead, but
        // cap by BYTES (160 MiB) so a 4K HEVC stream on the BRAVIA can't OOM the
        // app (largeHeap is on; 160 MiB ≈ 50-60s of 4K, still 3x the worst stall).
        val loadControl = DefaultLoadControl.Builder()
            .setAllocator(DefaultAllocator(true, 64 * 1024))
            .setBufferDurationsMs(
                30_000,   // minBufferMs — keep loading until ≥30s buffered
                240_000,  // maxBufferMs — up to 4 min ahead for low-bitrate streams
                2_500,    // bufferForPlaybackMs — start fast
                5_000,    // bufferForPlaybackAfterRebufferMs
            )
            .setTargetBufferBytes(160 * 1024 * 1024) // hard memory ceiling (4K guard)
            .setPrioritizeTimeOverSizeThresholds(false) // honour the byte ceiling
            .setBackBuffer(30_000, true)             // 30s back-buffer for instant rewind
            .build()
        // Use DefaultMediaSourceFactory (NOT a bare HlsMediaSource.Factory) so the
        // side-loaded subtitleConfigurations are actually MERGED into the timeline.
        // A bare HlsMediaSource silently ignores them — which is why side-loaded
        // subs (the existing WebVTT sidecars, and PGS) never appeared on TV. The
        // factory applies the same OkHttp data source + 404 retry policy to the
        // HLS source AND the per-subtitle SingleSampleMediaSources it creates.
        // The sidecars are the subtitles: the master reaches Media3 without the
        // SUBTITLES renditions they already have (withoutDuplicateSubtitles),
        // so no language is listed twice. A side-loaded subtitle is fetched
        // only once it is switched on: Media3 parses none of them as the
        // playback starts (experimentalParseSubtitlesDuringExtraction off;
        // the text renderer decodes them, StreamRenderersFactory), so a file
        // with forty subtitle streams costs chino-stream one extraction, the
        // one watched. Were a subtitle parsed as it loads (that switch on),
        // it would have the parsers the text renderer decodes with
        // (SubtitleParsers: a .sup file's PGS too). Where the TV's output
        // is stereo a 5.1 default hands the DEFAULT to its stereo twin
        // (withStereoDefault): the player starts on the stereo track, the 5.1
        // one is in the audio menu.
        val sidecars = ready.sidecarSubtitles
        val surround = ready.surroundAudio
        // A .sup sidecar reaches Media3 as the place of its file on disk,
        // never as its bytes (SupSidecarDataSource): a film's PGS dialogue
        // is tens of megabytes.
        val supUris = sideSubs.filter { it.mimeType == MimeTypes.APPLICATION_PGS }.mapTo(HashSet()) { it.uri }
        val playDataSourceFactory = SupSidecarDataSource.Factory(
            MasterRewritingDataSource.Factory(signing) { master ->
                withoutDuplicateSubtitles(master, sidecars).let { if (surround) it else withStereoDefault(it) }
            },
            sidecarFiles,
        ) { it in supUris }
        val mediaSourceFactory =
            androidx.media3.exoplayer.source.DefaultMediaSourceFactory(playDataSourceFactory)
                .setLoadErrorHandlingPolicy(retryPolicy)
                .setSubtitleParserFactory(SubtitleParsers())
                .experimentalParseSubtitlesDuringExtraction(false)
        // A packaged ladder starts on its first variant, the one
        // chino-stream warmed when the master was fetched (streamPlayerBuilder).
        // Built once the player before it is released (OnePlayer).
        onePlayer.next(release = ExoPlayer::release) {
            val originals = originalTracksToPlay(ready.audioPreference, ready.originalTracks)
            streamPlayerBuilder(context, mediaSourceFactory, originals).setLoadControl(loadControl).build()
        }.also {
            // Of a language's tracks Media3 picks the 5.1 one where the output
            // takes 5.1, else the stereo one; the other is the viewer's to
            // pick (SurroundAudio.kt). Without a DEFAULT among them (another
            // language than the master's default) Media3 would weigh a
            // hardware AAC decoder above E-AC-3 passed through before it
            // counts channels: the surround codecs are preferred instead.
            it.trackSelectionParameters = it.trackSelectionParameters.buildUpon().apply {
                if (surround) {
                    setPreferredAudioMimeTypes(MimeTypes.AUDIO_E_AC3_JOC, MimeTypes.AUDIO_E_AC3, MimeTypes.AUDIO_AC3)
                } else {
                    setMaxAudioChannelCount(2)
                }
                // The subtitle on is the player's rule's or the viewer's
                // (SubtitleChoices.kt), never Media3's: text starts off, and
                // a DEFAULT or a FORCED flag switches nothing on by itself.
                setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                setIgnoredTextSelectionFlags(C.SELECTION_FLAG_DEFAULT or C.SELECTION_FLAG_FORCED)
            }.build()
            qoe?.let { listener -> it.addAnalyticsListener(listener) }
            // A new source of the playback, its master asked for now.
            viewModel.quality?.sourceRequested()
            // At the resume position; paused where it rebuilds a paused play.
            startPlayer(it, mediaItem, ready)
        }
    }

    // The title's audio, from the settings as the play began: a setting that
    // arrives meanwhile is the next title's. setPreferredAudioLanguage trips
    // ExoPlayer's automatic track selector to pick the closest-matching audio
    // track - Media3 normalises 2- and 3-letter ISO codes, so "en" matches a
    // track tagged "eng". "orig" asks for the language the title was made
    // in, as /play/info marks it (change 12.C10) - and of that language the
    // tracks it marks, by their names (the player's track selector,
    // OriginalAudio.kt); where it marks none, the preference and any override
    // are cleared and the file's default track plays. A track picked in the
    // audio menu sets a hard override (setOverrideForType) which wins, for
    // what is playing only.
    LaunchedEffect(player, ready.audioPreference, ready.originalLanguage) {
        val params = player.trackSelectionParameters.buildUpon()
        val original = ready.audioPreference == "orig" || ready.audioPreference.isBlank()
        if (original) params.clearOverridesOfType(C.TRACK_TYPE_AUDIO)
        params.setPreferredAudioLanguage(audioLanguageToPlay(ready.audioPreference, ready.originalLanguage))
        player.trackSelectionParameters = params.build()
    }

    // bannerMessage is the shared transient confirmation toast — used by both
    // the subtitle panel and the audio panel after a track is picked.
    var bannerMessage by remember { mutableStateOf<String?>(null) }
    var showSubtitlePanel by remember { mutableStateOf(false) }
    var showAudioPanel by remember { mutableStateOf(false) }
    var showQualityPanel by remember { mutableStateOf(false) }
    var showInfoOverlay by remember { mutableStateOf(false) }
    var showSpeedPanel by remember { mutableStateOf(false) }
    // The other devices, and the list that moves this title to one.
    var showDevicesPanel by remember { mutableStateOf(false) }
    val remoteDevices = remember(appContainer) { appContainer.remoteDevices }
    val (itemKey, extraKey) = viewModel.titleKey
    val devicesShown = playerDevices(remoteDevices.state, remoteDevices.state.value, itemKey, extraKey)
    val devicesOpen = showDevicesPanel && devicesShown.offered
    LaunchedEffect(devicesShown.offered) { if (!devicesShown.offered) showDevicesPanel = false }
    // The speed, the app's own volume (independent of the remote's) and the
    // mute are the view model's (PlayChoices): a rebuild takes this screen
    // with it, and the player it builds is given them again here.
    val choices = viewModel.choices
    LaunchedEffect(player, choices.volume, choices.muted) {
        player.volume = if (choices.muted) 0f else choices.volume
    }
    LaunchedEffect(player, choices.speed) {
        player.playbackParameters = androidx.media3.common.PlaybackParameters(choices.speed)
    }
    // "Skipped intro" undo pill — visible only on a fresh binge entry where
    // PlayerViewModel pre-skipped the intro. Self-clears after the pill's
    // timeout OR when the user presses BACK to undo. Keyed on masterUrl so a
    // mid-session quality reload doesn't re-pop the pill.
    var skippedIntroPill by remember(ready.masterUrl) {
        mutableStateOf(ready.preSkippedIntro != null)
    }
    var tracks by remember { mutableStateOf<List<SubtitleTrack>>(emptyList()) }
    var audioTracks by remember { mutableStateOf<List<AudioTrack>>(emptyList()) }
    // The subtitle menu of the tracks the player has (SubtitleChoices.kt):
    // the viewer's language and the server's first, the rest behind "more
    // languages" - where the server names no language, the viewer's own on
    // top: the subtitle setting's, the audio setting's unless Original, the
    // TV's.
    val tvLanguage = deviceLanguage(androidx.compose.ui.platform.LocalConfiguration.current.locales[0])
    val own = remember(ready.audioPreference, tvLanguage) { ownLanguages(ready.audioPreference, tvLanguage) }
    val subtitleMenu = remember(tracks, ready.subtitlePreference, ready.serverSubtitleLanguages, own) {
        subtitleMenu(tracks.map { it.info }, ready.subtitlePreference, ready.serverSubtitleLanguages, own)
    }
    // What comes on by itself (autoSubtitle): the viewer's preferred
    // subtitle language when the audio is in another language and the menu
    // lists it - decided as the playback starts and again when the audio's
    // language changes, until the viewer picks in the menu (SubtitleSession,
    // the view model's: it holds past a reload, whose player switches the
    // same subtitle on again). Where no listed one is on, the
    // foreign-language parts of the audio that plays are, the viewer's Off or
    // not. Read off the player's own tracks each time they change, so a
    // rebuilt player's are the ones it acts on.
    LaunchedEffect(player, tracks, audioTracks) {
        if (tracks.isEmpty() && audioTracks.isEmpty()) return@LaunchedEffect
        // The audio track the viewer picked, on a player built anew: switched
        // on first, and the subtitle decided once it plays. The order changes
        // nothing in the end - the subtitle is decided again when the audio's
        // language changes, and a pick in the menu holds either way - it only
        // spares a subtitle for the language the new player started on, shown
        // for a moment.
        if (restoreAudio(player, audioTracks, choices.audio)) return@LaunchedEffect
        val session = viewModel.subtitleSession
        val audioLanguage = audioTracks.firstOrNull { it.selected }?.language
        if (session.playerDecides(audioLanguage)) {
            val auto = autoSubtitle(subtitleMenu, audioLanguage, ready.subtitlePreference)
            // The parts are not chosen: they follow the audio by themselves.
            session.playerChose(auto?.takeUnless { it.forced }?.id)
            if (auto != null) {
                viewModel.reportTelemetry(if (auto.forced) "subtitle_forced" else "subtitle_auto", mapOf("label" to auto.label))
            }
        }
        selectSubtitle(player, tracks, session.on(subtitleMenu, audioLanguage))
    }
    // The listed subtitle that is on; the foreign-language parts are none.
    val listedOn = tracks.firstOrNull { track -> track.selected && subtitleMenu.all.any { it.id == track.id } }?.id
    // The subtitles button, where there is something for it: a listed
    // subtitle, or a second audio track, whose title's menu holds "off" alone
    // (docs/chino, subtitles: states).
    val offersSubtitles = subtitleMenu.all.isNotEmpty() || audioTracks.size > 1
    // For the remote's subtitles key, whose handler is set up once.
    val subtitlesOffered by rememberUpdatedState(offersSubtitles)
    // The picture size of the video format Media3 plays (width to height) —
    // on Auto, the rung ExoPlayer has stepped to; null until the first frame.
    var playingSize by remember(player) { mutableStateOf<Pair<Int, Int>?>(null) }
    // The master's video variants as Media3 read them: the quality menu of a
    // mode without /play/info (an extra, variantMenu), and the one its menu
    // pinned (its name), AUTO while the player adapts.
    var videoVariants by remember(player) { mutableStateOf<List<VideoVariant>>(emptyList()) }
    var pinnedVariant by remember(player) { mutableStateOf(AUTO) }
    var controllerVisible by remember { mutableStateOf(true) }
    // Shared with the Player.Listener block below so the preparing/buffering
    // overlay reflects current state in real time. MutableState backing so
    // the listener (running off-main on ExoPlayer's handler) can set without
    // a separate snapshotFlow.
    val sawFirstFrameState = remember { mutableStateOf(false) }
    val bufferingState = remember { mutableStateOf(true) }
    // Timestamp a MID-STREAM rebuffer began (0 = not rebuffering). Distinct from
    // the listener's bufferingStartTs (telemetry only) because the sustained-
    // rebuffer watchdog below reads it from a Compose coroutine to start the
    // stall recovery. Reset when the player rebuilds for a new item/rung.
    val rebufferSinceMs = remember(player) { mutableStateOf(0L) }
    // Set by the listener on STATE_ENDED; a LaunchedEffect below auto-advances
    // to the next episode (series) or the top recommendation (movie). guarded
    // by autoAdvanced so the end-of-media path and the credits countdown can't
    // both fire onPlayNext. Both reset when the player rebuilds for a new item.
    val endedState = remember(player) { mutableStateOf(false) }
    var autoAdvanced by remember(player) { mutableStateOf(false) }
    // Auto-advance leaves a title only once it has played (AdvanceGuard): one
    // that ends, or reaches its credits, right after it starts stays where it
    // is, and says so (auto_play_next_held). And never one that was left: its
    // countdown runs on while it fades.
    fun mayAutoAdvance(): Boolean {
        if (!isOnTop()) return false
        val guard = viewModel.advanceGuard
        if (guard.mayAdvance()) return true
        viewModel.reportTelemetry("auto_play_next_held", mapOf("played_ms" to guard.playedMs().toString()))
        return false
    }

    // The app going to the background while the player is up - the
    // activity's stop, not the screen's, which leaving it stops too
    // (PlayerInTheBackground, issue 24): the quality reports say so (a stall
    // ends, a start not made yet was hidden) and go, the player pauses and
    // the place is saved. And the place saved every 10 s while the app is in
    // front.
    PlayerInTheBackground(
        player = player,
        onHidden = viewModel::onHidden,
        save = { pos, dur -> viewModel.reportProgress(pos, dur) },
    )

    // What the play session's beats say of the player: every second where it
    // stands, and at once as something changes ([moved], to another place).
    // The person's other devices show it (section 14.7).
    val report by rememberUpdatedState<(Boolean) -> Unit> { moved ->
        val at = player.currentPosition
        // The listed one that is on; the foreign-language parts are none.
        val listed = tracks.firstOrNull { track -> track.selected && subtitleMenu.all.any { it.id == track.id } }
        viewModel.reportPlay(
            cloud.nalet.chino.tv.data.play.PlayReport(
                paused = stateOf(player) == "paused",
                positionSec = (at / 1000L).toInt(),
                height = player.videoFormat?.height?.takeIf { it > 0 },
                loading = player.playbackState == Player.STATE_BUFFERING,
                durationSec = player.duration.takeIf { it != C.TIME_UNSET && it > 0 }?.let { (it / 1000L).toInt() },
                rate = player.playbackParameters.speed,
                audio = audioTracks.firstOrNull { it.selected }?.let { audioName(player, it) },
                tracksKnown = tracks.isNotEmpty() || audioTracks.isNotEmpty(),
                // "" is one whose name no other player would know: said as
                // nothing, never as none.
                subtitle = listed?.let { subtitleName(player, it) ?: "" },
                part = skippableAt(ready.segments, at, onPlayNext != null)?.kind?.lowercase(),
            ),
            moved,
        )
    }
    // And a play session that refused a link loads the player again where it
    // stands.
    LaunchedEffect(player) {
        while (true) {
            report(false)
            delay(1_000)
        }
    }
    val reloadsAtStart = remember(player) { viewModel.reloads.value }
    LaunchedEffect(player) {
        viewModel.reloads.collect { if (it > reloadsAtStart) player.prepare() }
    }

    // Track the player's tracks list so the side panel always has the latest set.
    DisposableEffect(player) {
        // Held while this player is up and until its last save is answered:
        // the title page, resuming as the player goes, reads the position
        // after that save, never the one before it.
        val saves = viewModel.holdSaves()
        // Stamps for the buffering durations. The first frame is the quality
        // reports' (QoeAnalytics): once a playback, from the screen's start.
        var sawFirstFrame = false
        var bufferingStartTs = 0L
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                viewModel.reportTelemetry(if (isPlaying) "play" else "pause")
                // An extra's one event, trailer_play.
                if (isPlaying) viewModel.reportStarted()
                // What auto-advance waits for: the title has played.
                viewModel.advanceGuard.playing(isPlaying)
            }
            // Pressed to play: a session that was let go is taken again.
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                report(false)
            }
            override fun onPlaybackParametersChanged(parameters: androidx.media3.common.PlaybackParameters) {
                report(false)
            }
            override fun onRenderedFirstFrame() {
                viewModel.advanceGuard.firstFrame()
            }
            override fun onTracksChanged(t: Tracks) {
                tracks = collectSubtitleTracks(t)
                audioTracks = collectAudioTracks(t)
                videoVariants = collectVideoVariants(t)
                report(false)
            }
            override fun onVideoSizeChanged(videoSize: androidx.media3.common.VideoSize) {
                // The selected format's size is the variant's RESOLUTION,
                // which /play/info's rungs carry; the decoded size else.
                val format = player.videoFormat
                playingSize = if (format != null && format.width > 0 && format.height > 0) {
                    format.width to format.height
                } else {
                    (videoSize.width to videoSize.height).takeIf { it.first > 0 && it.second > 0 }
                }
            }
            override fun onPlaybackStateChanged(state: Int) {
                when (state) {
                    Player.STATE_BUFFERING -> {
                        bufferingStartTs = System.currentTimeMillis()
                        bufferingState.value = true
                        // Arm the sustained-rebuffer watchdog only AFTER the
                        // first frame — initial startup buffering shouldn't drop
                        // quality (that's just the cold-transcode latency).
                        if (sawFirstFrame) rebufferSinceMs.value = System.currentTimeMillis()
                    }
                    Player.STATE_READY -> {
                        bufferingState.value = false
                        rebufferSinceMs.value = 0L
                        if (bufferingStartTs > 0) {
                            viewModel.reportTelemetry(
                                "buffering_end",
                                mapOf("duration_ms" to (System.currentTimeMillis() - bufferingStartTs).toString()),
                            )
                            bufferingStartTs = 0L
                        }
                        if (!sawFirstFrame) {
                            sawFirstFrame = true
                            sawFirstFrameState.value = true
                        }
                    }
                    Player.STATE_ENDED -> {
                        viewModel.reportTelemetry("playback_complete")
                        viewModel.playedToEnd()
                        rebufferSinceMs.value = 0L
                        endedState.value = true
                    }
                    Player.STATE_IDLE -> rebufferSinceMs.value = 0L
                }
                report(false)
            }
            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo,
                reason: Int,
            ) {
                // Only count user-initiated seeks; auto-skip/auto-play-next
                // discontinuities have their own dedicated events.
                if (reason == Player.DISCONTINUITY_REASON_SEEK) {
                    viewModel.reportTelemetry(
                        "seek",
                        mapOf(
                            "from_sec" to (oldPosition.positionMs / 1000L).toString(),
                            "to_sec" to (newPosition.positionMs / 1000L).toString(),
                        ),
                    )
                    report(true)
                }
            }
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                // Recover before bothering the viewer with an error screen
                // (PlayerViewModel.onPlayerError, PlaybackRecovery): an
                // on-the-fly title drops a rung of its ladder — chino-stream's
                // high rung is often the only one still warming when
                // medium/low have been cached for hours — and a packaged one
                // is tried again where it stands, then rebuilt at its
                // quality. A 401 is the stream token, which the play
                // outlived: signed anew and rebuilt where it stands, at its
                // quality, paused where it was paused. A master's 404 is
                // given up at once. The error UI only once that is spent.
                // Position and playWhenReady are read here on the player's
                // looper. ExoPlayer keeps the playhead through an error:
                // prepare() loads again from there.
                if (viewModel.onPlayerError(error, player.currentPosition, player.playWhenReady)) player.prepare()
            }
        }
        player.addListener(listener)
        viewModel.reportTelemetry("mount")
        // What the screen does of its player as the player goes - its last
        // save, "unmount" - once, ahead of the release: as this screen goes,
        // or as the next player is about to be built, where that comes first
        // (OnePlayer: the next episode's screen starts while this one is
        // still up).
        onePlayer.beforeRelease(player) {
            val pos = (player.currentPosition / 1000L).toInt()
            val dur = (player.duration.takeIf { it != C.TIME_UNSET } ?: 0).let { (it / 1000L).toInt() }
            saves.closeAfter(viewModel.reportProgress(pos, dur))
            viewModel.reportTelemetry(
                "unmount",
                mapOf(
                    "position_sec" to pos.toString(),
                    "duration_sec" to dur.toString(),
                    "saw_first_frame" to sawFirstFrame.toString(),
                ),
            )
            player.removeListener(listener)
            // A player that is gone stalls no more: nothing recovers it.
            rebufferSinceMs.value = 0L
        }
        onDispose {
            onePlayer.release(player)
            sidecarFiles.release()
            // A player released while it played: its time counts until now.
            viewModel.advanceGuard.playing(false)
        }
    }

    // Whether the film went on after an error, for its report.
    WatchErrorOutcome(player, viewModel::lookAtPlayer)

    // Sustained-rebuffer watchdog. onPlayerError only covers a HARD failure
    // (decode error, segment retry exhausted); the BRAVIA's "stutters every few
    // minutes but keeps recovering" is a SOFT failure — the 4-min buffer
    // drains, playback stalls in STATE_BUFFERING, and the slow segment
    // eventually lands so no PlaybackException ever fires. When a mid-stream
    // rebuffer persists past REBUFFER_FALLBACK_MS the player recovers
    // (PlaybackRecovery): an on-the-fly title drops a rung — smaller segments
    // keep ahead of storage contention — and a packaged one is left to load
    // while it is fetching, else nudged where it stands (a seek to the
    // playhead restarts its renderers on what is buffered) and rebuilt at its
    // quality after that. A drop or a rebuild makes a new player and with it a
    // new watchdog; otherwise it looks again REBUFFER_FALLBACK_MS later while
    // the stall lasts.
    LaunchedEffect(player) {
        while (true) {
            delay(1_000)
            val since = rebufferSinceMs.value
            if (since <= 0L || System.currentTimeMillis() - since < REBUFFER_FALLBACK_MS) continue
            val pos = player.currentPosition
            val recovery = viewModel.recoverFromStall(
                positionMs = pos,
                loading = player.isLoading,
                bufferedAheadMs = player.bufferedPosition - pos,
                playing = player.playWhenReady,
            )
            when (recovery) {
                Recovery.RetryInPlace -> player.seekTo(pos)
                is Recovery.StepDown -> viewModel.reportTelemetry(
                    "rebuffer_quality_fallback",
                    mapOf("stall_ms" to (System.currentTimeMillis() - since).toString()),
                )
                is Recovery.Reload, Recovery.SignAnew, Recovery.Wait, Recovery.GiveUp -> Unit
            }
            // A seek within BUFFERING reports no state change: re-arm by hand.
            if (rebufferSinceMs.value > 0L) rebufferSinceMs.value = System.currentTimeMillis()
        }
    }

    // Binge-mode segment handling. Polls every 500ms; each segment is acted
    // on at most once per session via handledKeys. When a segment matches, we
    // arm `pendingSkip` and surface a countdown pill — that gives the user a
    // chance to BACK out before the seek/navigate actually fires.
    //
    // Same poll loop also handles "mark watched": fires reportWatched() the
    // first time the playhead enters a credits segment OR crosses 95 % of
    // duration, whichever comes first. Guarded by markedWatched so we only
    // POST once per playback session (chino-api is idempotent on the
    // server-side too, but no point burning round-trips).
    val settings by viewModel.settings.collectAsState()
    // Pre-mark any intro segment we already pre-skipped at prepare-time
    // (binge entry) so the segment poll loop doesn't fire a redundant
    // SkipIntro countdown for the same range — the user already opened
    // PAST it and saw the undo pill below.
    val handledKeys = remember(ready.masterUrl) {
        mutableSetOf<String>().apply {
            ready.preSkippedIntro?.let { add("${it.kind}:${it.startMs}") }
        }
    }
    var pendingSkip by remember(ready.masterUrl) { mutableStateOf<PendingSkip?>(null) }
    val markedWatched = remember(ready.masterUrl) { mutableSetOf<String>() }
    // Tracks which next-episode ids we've already pre-warmed this session so
    // the poll loop fires at most one fetch per chained-into next item. Keyed
    // on masterUrl so a new episode load gets a fresh set.
    val prewarmedNext = remember(ready.masterUrl) { mutableSetOf<String>() }

    LaunchedEffect(player, ready.segments, settings, onPlayNext) {
        while (true) {
            delay(500)
            // Held for a start, nothing is skipped, marked or counted down.
            if (viewModel.held) continue
            // Watched-marking: fires regardless of whether the item has
            // segments. Two trigger conditions, whichever lands first per
            // session — entering a credits segment, or crossing the 95 %
            // duration line. The 95 % threshold handles items without
            // segment metadata (most movies, anything not packaged).
            if ("watched" !in markedWatched) {
                val posMs = player.currentPosition
                val durMs = player.duration.takeIf { it != C.TIME_UNSET } ?: 0L
                val inCredits = ready.segments.any { seg ->
                    seg.kind.equals("credits", ignoreCase = true) && posMs in seg.startMs until seg.endMs
                }
                val pastThreshold = durMs > 0 && posMs >= (durMs * 95) / 100
                if (inCredits || pastThreshold) {
                    markedWatched += "watched"
                    viewModel.reportWatched()
                }
            }
            // Binge pre-warm — once per next-episode id per session. Fires
            // when the playhead enters a credits segment OR crosses into the
            // last 30 s of the file (fallback for items without segment
            // metadata). One async fetch warms chino-stream's transcoder for
            // the next id so the cut-over isn't a 0:00 freeze.
            if (onPlayNext != null && "prewarm" !in prewarmedNext) {
                val posMs = player.currentPosition
                val durMs = player.duration.takeIf { it != C.TIME_UNSET } ?: 0L
                val PREWARM_WINDOW_MS = 30_000L
                val inOrNearCredits = ready.segments.any { seg ->
                    seg.kind.equals("credits", ignoreCase = true) &&
                        posMs >= seg.startMs - PREWARM_WINDOW_MS && posMs < seg.endMs
                } || (durMs > 0 && posMs >= durMs - PREWARM_WINDOW_MS)
                if (inOrNearCredits) {
                    prewarmedNext += "prewarm" // claim slot first; resolve is suspending
                    val next = viewModel.resolveNextUp()
                    if (next != null) {
                        viewModel.prewarmMaster(next)
                        viewModel.reportTelemetry("binge_prewarm", mapOf("next_item" to next))
                    }
                }
            }
            if (ready.segments.isEmpty()) continue
            if (pendingSkip != null) continue
            val posMs = player.currentPosition
            val active = ready.segments.firstOrNull { seg ->
                posMs in seg.startMs until seg.endMs &&
                    "${seg.kind}:${seg.startMs}" !in handledKeys
            } ?: continue
            val key = "${active.kind}:${active.startMs}"
            val cd = settings.countdownSec.coerceAtLeast(1)
            // A post-credits preview (a next-episode teaser mislabelled as a
            // recap, or an explicit `preview`) is NOT skippable content — it
            // plays with a "Next episode ▶" card over it. With auto-play-next
            // on, the card counts down and jumps; with it off, only the manual
            // card below appears (no auto-jump). Either way it must NOT trip the
            // recap-skip branch, hence the !isPreview guard there.
            val isPreview = isPostCreditsPreview(active, ready.segments)
            when {
                isPreview && settings.autoPlayNext && onPlayNext != null ->
                    pendingSkip = PendingSkip.PreviewNext(key, cd)
                active.kind.equals("intro", ignoreCase = true) && settings.autoSkipIntro ->
                    pendingSkip = PendingSkip.SkipIntro(key, active.endMs, cd)
                // Recap segments ("Previously on…") share the autoSkipIntro
                // setting because both are content the viewer has already
                // seen. Separate user setting can be added later if anyone
                // wants different behaviour for the two.
                active.kind.equals("recap", ignoreCase = true) && !isPreview && settings.autoSkipIntro ->
                    pendingSkip = PendingSkip.SkipRecap(key, active.endMs, cd)
                active.kind.equals("credits", ignoreCase = true) && settings.autoPlayNext && onPlayNext != null ->
                    pendingSkip = PendingSkip.PlayNext(key, cd)
            }
        }
    }

    // A jump out of the part takes its card away, whoever jumps - the remote
    // or another device. It isn't handled: a jump back counts anew. The title
    // playing on past the part is no jump.
    DisposableEffect(player, ready.masterUrl, ready.segments) {
        val listener = object : Player.Listener {
            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo,
                reason: Int,
            ) {
                val key = pendingSkip?.key ?: return
                val inPart = ready.segments.any { seg ->
                    "${seg.kind}:${seg.startMs}" == key && newPosition.positionMs in seg.startMs until seg.endMs
                }
                if (!inPart) pendingSkip = null
            }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }

    // Countdown ticker + action firing. KEY is pendingSkip?.key (stable for
    // the same segment-instance) so updates to secLeft don't cancel-and-
    // restart the coroutine on every tick — the previous LaunchedEffect-on-
    // pendingSkip version never reached the fire-the-action branch because
    // each setState reset the loop. A null key (skip cancelled / completed)
    // tears the coroutine down cleanly.
    // While the title is paused, by the person or another device, it stands
    // and goes on from the second it stood at; a title that loads is still set
    // to play. The player of the moment: a rebuild runs under the count.
    val countingPlayer by rememberUpdatedState(player)
    LaunchedEffect(pendingSkip?.key) {
        val initial = pendingSkip ?: return@LaunchedEffect
        var remaining = initial.secLeft
        while (remaining > 0) {
            delay(1_000)
            if (!countingPlayer.playWhenReady) continue
            remaining -= 1
            pendingSkip = pendingSkip?.withSecLeft(remaining) ?: return@LaunchedEffect
        }
        // Reached zero — fire the action. Not in a player that was left: it
        // saves its place as it goes, which a skip now would move.
        if (!isOnTop()) return@LaunchedEffect
        handledKeys += initial.key
        when (initial) {
            is PendingSkip.SkipIntro -> {
                countingPlayer.seekTo(initial.endMs)
                viewModel.reportTelemetry("auto_skip_intro")
            }
            is PendingSkip.SkipRecap -> {
                countingPlayer.seekTo(initial.endMs)
                viewModel.reportTelemetry("auto_skip_recap")
            }
            is PendingSkip.PlayNext -> {
                val next = if (mayAutoAdvance()) viewModel.resolveNextUp() else null
                if (next != null && onPlayNext != null && !autoAdvanced) {
                    autoAdvanced = true
                    viewModel.reportTelemetry("auto_play_next", mapOf("next" to next))
                    onPlayNext(next)
                }
            }
            is PendingSkip.PreviewNext -> {
                val next = if (mayAutoAdvance()) viewModel.resolveNextUp() else null
                if (next != null && onPlayNext != null && !autoAdvanced) {
                    autoAdvanced = true
                    viewModel.reportTelemetry("auto_play_next_preview", mapOf("next" to next))
                    onPlayNext(next)
                }
            }
        }
        pendingSkip = null
    }

    // End-of-media auto-advance. Covers items with no credits segment and the
    // case where the user skipped the credits (auto-skip or BACK) and the
    // playhead reaches the end: play the next episode, or — for a movie — the
    // top recommendation. Gated on the Auto-play-next setting and guarded so it
    // never double-fires with the credits countdown above. An extra closes
    // instead, back to its title.
    LaunchedEffect(endedState.value) {
        if (endedState.value && viewModel.mode.closesAtEnd) {
            onClose?.invoke()
            return@LaunchedEffect
        }
        if (endedState.value && !autoAdvanced && settings.autoPlayNext && onPlayNext != null && mayAutoAdvance()) {
            val next = viewModel.resolveNextUp()
            if (next != null) {
                autoAdvanced = true
                viewModel.reportTelemetry("auto_play_next_on_end", mapOf("next" to next))
                onPlayNext(next)
            }
        }
    }

    // BACK cancels a pending skip — user explicitly opted out. Sits at lower
    // priority than the subtitle-panel BackHandler so the panel-close path
    // still wins when both are active.
    BackHandler(enabled = pendingSkip != null) {
        val p = pendingSkip
        if (p != null) {
            handledKeys += p.key
            viewModel.reportTelemetry("auto_skip_cancelled", mapOf("kind" to p.kind))
            pendingSkip = null
        }
    }

    // Closes a side panel when open; takes priority over the activity's
    // default back-press (which would otherwise finish PlayerScreen and exit
    // playback). Two separate BackHandlers so each only fires when its panel
    // is open — the LIFO dispatcher in Compose hits the most-recently-
    // composed enabled one first, but since the two are mutually exclusive
    // (open-one-at-a-time guard above), order doesn't matter.
    BackHandler(enabled = showSubtitlePanel) { showSubtitlePanel = false }
    BackHandler(enabled = showAudioPanel) { showAudioPanel = false }
    BackHandler(enabled = showQualityPanel) { showQualityPanel = false }
    BackHandler(enabled = showInfoOverlay) { showInfoOverlay = false }
    BackHandler(enabled = showSpeedPanel) { showSpeedPanel = false }
    BackHandler(enabled = devicesOpen) { showDevicesPanel = false }
    // BACK while the "Skipped intro" pill is up undoes the pre-skip: seek back
    // to 0 and dismiss. Higher priority than the activity's exit-player BACK
    // because this is a transient, scoped affordance — the user's first BACK
    // press during the dwell window should obviously go to "watch the intro"
    // rather than "exit playback". After the pill dismisses, BACK exits as
    // usual.
    // A menu or the info open: BACK closes that first.
    BackHandler(
        enabled = skippedIntroPill &&
            !(showSubtitlePanel || showAudioPanel || showQualityPanel || showSpeedPanel || showInfoOverlay || devicesOpen),
    ) {
        skippedIntroPill = false
        player.seekTo(0L)
        viewModel.reportTelemetry("binge_intro_undo")
    }

    // Activity-level key intercept via KeyEventBus — dispatchKeyEvent runs
    // before any View in the focused-window chain, so we see media keys + DPAD
    // regardless of which View (PlayerView, a Compose focusable, etc.) holds
    // focus. Routes around the focus race that broke onPreviewKeyEvent and
    // View.OnKeyListener attempts.
    // Chrome auto-hide timer — declared before the key handler so the handler
    // can wake the chrome on any key press. lastInteractionTs is bumped from
    // both the key handler (for any remote button) and the control buttons'
    // onClick handlers (for direct interaction).
    var lastInteractionTs by remember { mutableStateOf(System.currentTimeMillis()) }
    val noteInteraction: () -> Unit = { lastInteractionTs = System.currentTimeMillis() }
    // DEBUG: stream every remote button to logcat so we can diagnose remote
    // keycode quirks (Sony BRAVIA buttons can map to different codes than
    // emulator/dev kits). Tag is unique so `adb logcat -s ChinoPlayKey:V`
    // filters to just these lines.
    // ── what the remote does, and another device asks ──────────────────
    // One way for both (section 14.7.6): the keys, the buttons, the menus
    // and the asks all come here.
    fun play() = player.play()
    fun pause() = player.pause()
    fun seekTo(ms: Long) = player.seekTo(ms)
    fun forward(source: String? = null) {
        val dur = player.duration.takeIf { it != C.TIME_UNSET } ?: Long.MAX_VALUE
        seekTo((player.currentPosition + 10_000L).coerceAtMost(dur))
        source?.let { viewModel.reportTelemetry("skip_forward", mapOf("source" to it)) }
    }
    fun back(source: String? = null) {
        seekTo((player.currentPosition - 10_000L).coerceAtLeast(0L))
        source?.let { viewModel.reportTelemetry("skip_back", mapOf("source" to it)) }
    }
    fun skip(segment: Segment) {
        val from = player.currentPosition
        // +250ms past the boundary mirrors chino-web (end_ms/1000 + 0.25)
        // so we land clear of the last segment frame.
        seekTo(segment.endMs + 250L)
        viewModel.reportTelemetry(
            "skip_segment",
            mapOf(
                "kind" to segment.kind.lowercase(),
                "from_sec" to (from / 1000L).toString(),
                "to_sec" to ((segment.endMs + 250L) / 1000L).toString(),
            ),
        )
    }
    fun pickSubtitle(entry: SubtitleEntry?) {
        // The viewer's from now on, for the rest of the playback: no listed
        // subtitle comes on by itself any more. After their Off the
        // foreign-language parts still do. One at a time: the pick replaces
        // what was on.
        viewModel.subtitleSession.viewerPicks(entry?.id)
        val audioLanguage = audioTracks.firstOrNull { it.selected }?.language
        selectSubtitle(player, tracks, viewModel.subtitleSession.on(subtitleMenu, audioLanguage))
        val label = if (entry == null) "Subtitles off" else "Subtitles: ${entry.label}"
        bannerMessage = label
        showSubtitlePanel = false
        viewModel.reportTelemetry("subtitle_select", mapOf("label" to label))
    }
    fun pickAudio(track: AudioTrack) {
        choices.picksAudio(track)
        val label = applyAudioSelection(player, track)
        bannerMessage = label
        showAudioPanel = false
        viewModel.reportTelemetry("audio_select", mapOf("label" to label))
    }

    // Who asked for what is on the screen, for as long as the controls show:
    // null where nobody did, empty where the ask named nobody. And the asks
    // that left the player paused, whose focus is play's.
    var askedBy by remember { mutableStateOf<String?>(null) }
    var pausedByAsk by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) {
        CarriedFrom.take(viewModel.mode.itemId, viewModel.accountId())?.let { askedBy = it }
    }

    suspend fun episode(ask: DeviceAsk, late: () -> Boolean, resolve: suspend () -> String?): AskAnswer? {
        val play = onPlayNext.takeIf { ready.parentSeriesId != null } ?: return AskAnswer.NOT_NOW
        val account = viewModel.accountId()
        var opened = false
        val open: (String) -> Unit = { next ->
            CarriedFrom.hold(ask.from.orEmpty(), next, account)
            play(next)
        }
        playEpisode(resolve, open) {
            opened = !late() && isOnTop()
            opened
        }
        return when {
            opened -> AskAnswer.done("loading", 0)
            late() -> null
            else -> AskAnswer.NOT_NOW
        }
    }
    val obey by rememberUpdatedState<suspend (DeviceAsk, () -> Boolean) -> AskAnswer?> obey@{ ask, late ->
        // A track the player doesn't have is refused; before it knows its
        // tracks there is no telling, and it is not now.
        fun noTrack() = if (player.currentTracks.isEmpty) AskAnswer.NOT_NOW else AskAnswer.refused("cannot_play")
        when (ask.what) {
            // A title at its end has nothing left to play.
            "play" -> if (player.playbackState == Player.STATE_ENDED) return@obey AskAnswer.NOT_NOW else play()
            "pause" -> pause()
            "seek" -> {
                val to = ask.positionSec ?: return@obey AskAnswer.NOT_NOW
                val dur = player.duration.takeIf { it != C.TIME_UNSET } ?: Long.MAX_VALUE
                seekTo((to * 1000L).coerceAtLeast(0L).coerceAtMost(dur))
            }
            "forward" -> forward("device")
            "back" -> back("device")
            // It names its part: a late one skips nothing else.
            "skip" -> {
                val segment = skippableAt(ready.segments, player.currentPosition, onPlayNext != null)
                    ?.takeIf { it.kind.equals(ask.part, ignoreCase = true) } ?: return@obey AskAnswer.NOT_NOW
                skip(segment)
                pendingSkip = null
            }
            "next" -> return@obey episode(ask, late, viewModel::resolveNextEpisode)
            "previous" -> return@obey episode(ask, late, viewModel::resolvePrevEpisode)
            "audio" -> pickAudio(
                audioTracks.firstOrNull { ask.track != null && audioName(player, it) == ask.track }
                    ?: return@obey noTrack(),
            )
            "subtitles" -> pickSubtitle(
                ask.track?.let { wanted ->
                    subtitleMenu.all.firstOrNull { entry ->
                        tracks.firstOrNull { it.id == entry.id }?.let { subtitleName(player, it) } == wanted
                    } ?: return@obey noTrack()
                },
            )
            else -> return@obey AskAnswer.refused("cannot_play")
        }
        // The controls show for it, as for the TV's own remote.
        askedBy = ask.from.orEmpty()
        noteInteraction()
        if (!player.playWhenReady) pausedByAsk++
        AskAnswer.done(stateOf(player), (player.currentPosition / 1000L).toInt())
    }
    // This title as it stands, to be started on another device; null without
    // a play session to take it over out of.
    fun leavingWish(): StartWish? {
        val session = (viewModel.playSession?.state?.value as? SessionState.Open)?.id ?: return null
        // The listed subtitle that is on; one no other player would know by
        // name is left out, so the device takes the person's own choice.
        val listed = tracks.firstOrNull { track -> track.selected && subtitleMenu.all.any { it.id == track.id } }
        val subtitle = listed?.let { subtitleName(player, it) }
        val known = tracks.isNotEmpty() || audioTracks.isNotEmpty()
        return StartWish(
            itemId = itemKey,
            extraId = extraKey,
            positionSec = (player.currentPosition / 1000L).toInt(),
            audio = audioTracks.firstOrNull { it.selected }?.let { audioName(player, it) },
            subtitle = subtitle,
            subtitleSaid = known && (listed == null || subtitle != null),
            paused = stateOf(player) == "paused",
            session = session,
        )
    }
    // What a start from another device works this player with: the tracks as
    // they are on the screen now.
    val knownTracks = tracks.isNotEmpty() || audioTracks.isNotEmpty()
    val menuNow = subtitleMenu
    val startControls = object : StartControls {
        override fun positionMs() = player.currentPosition.coerceAtLeast(0L)
        override fun durationMs() = player.duration.takeIf { it != C.TIME_UNSET && it > 0 }
        override fun play() = player.play()
        override fun pause() = player.pause()
        override fun seekTo(ms: Long) = player.seekTo(ms)
        override fun tracksKnown() = knownTracks
        override fun audio(track: String): Boolean {
            val wanted = audioTracks.firstOrNull { audioName(player, it) == track } ?: return false
            choices.picksAudio(wanted)
            applyAudioSelection(player, wanted)
            return true
        }
        override fun subtitles(track: String?): Boolean {
            val entry = track?.let { wanted ->
                menuNow.all.firstOrNull { entry ->
                    tracks.firstOrNull { it.id == entry.id }?.let { subtitleName(player, it) } == wanted
                } ?: return false
            }
            viewModel.subtitleSession.viewerPicks(entry?.id)
            val audioLanguage = audioTracks.firstOrNull { it.selected }?.language
            selectSubtitle(player, tracks, viewModel.subtitleSession.on(menuNow, audioLanguage))
            return true
        }
        override fun asked(from: String) {
            askedBy = from
            noteInteraction()
        }
    }
    SideEffect { up.start = startControls }
    DisposableEffect(player) {
        val does: suspend (DeviceAsk, () -> Boolean) -> AskAnswer? = { ask, late -> obey(ask, late) }
        up.obey = does
        up.positionSec = { (player.currentPosition / 1000L).toInt() }
        up.standing = {
            player.currentPosition.coerceAtLeast(0L) to (!player.playWhenReady || player.playbackState == Player.STATE_ENDED)
        }
        up.pause = { player.pause() }
        up.save = { ms ->
            val dur = player.duration.takeIf { it != C.TIME_UNSET } ?: 0L
            viewModel.reportProgress((ms / 1000L).toInt(), (dur / 1000L).toInt())
        }
        up.loaded = { player.playbackState == Player.STATE_READY || player.playbackState == Player.STATE_ENDED }
        onDispose {
            if (up.obey === does) {
                up.obey = null
                up.positionSec = { null }
                up.standing = { null }
                up.pause = {}
                up.save = { null }
                up.start = null
                up.loaded = { false }
            }
        }
    }

    val close by rememberUpdatedState(onClose)
    DisposableEffect(Unit) {
        val handler: (android.view.KeyEvent) -> Boolean = handler@{ e ->
            val phase = when (e.action) {
                android.view.KeyEvent.ACTION_DOWN -> "DOWN"
                android.view.KeyEvent.ACTION_UP -> "UP"
                else -> "MULTI"
            }
            val name = android.view.KeyEvent.keyCodeToString(e.keyCode).removePrefix("KEYCODE_")
            android.util.Log.d(
                "ChinoPlayKey",
                "$phase $name (${e.keyCode}) chrome=$controllerVisible repeat=${e.repeatCount}",
            )
            // From a key of the TV's own remote on, it is the person in front
            // of it who steers: who asked before is no longer said.
            if (e.action == android.view.KeyEvent.ACTION_DOWN) askedBy = null
            // Stop leaves the player whatever is open over it: a menu, the
            // info, a countdown, which BACK would close first.
            if (closesOnStop(e, close)) return@handler true
            // Wake chrome on any key (matches web: any keypress reveals controls)
            if (e.action == android.view.KeyEvent.ACTION_DOWN) noteInteraction()
            if (e.action == android.view.KeyEvent.ACTION_DOWN) {
                // Dedicated media keys always work — FF/REW skip ±10s, PLAY/
                // PAUSE/SPACE toggle playback regardless of where focus is.
                // Matches Android's standard media-key contract; the BRAVIA
                // remote's transport buttons (and Bluetooth keyboards) hit
                // these.
                when (e.keyCode) {
                    android.view.KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                        forward("ff_key")
                        return@handler true
                    }
                    android.view.KeyEvent.KEYCODE_MEDIA_REWIND -> {
                        back("rew_key")
                        return@handler true
                    }
                    android.view.KeyEvent.KEYCODE_MEDIA_PLAY -> { play(); return@handler true }
                    android.view.KeyEvent.KEYCODE_MEDIA_PAUSE -> { pause(); return@handler true }
                    android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
                    android.view.KeyEvent.KEYCODE_SPACE,
                    -> {
                        if (player.isPlaying) pause() else play()
                        return@handler true
                    }
                    // Dedicated subtitle / audio-track buttons on TV remotes.
                    // Sony BRAVIA may eat KEYCODE_CAPTIONS in firmware before
                    // it reaches us — if that happens the ChinoPlayKey logcat
                    // tag will be silent for the press and we'll need to find
                    // a vendor-specific code. KEYCODE_MEDIA_AUDIO_TRACK is the
                    // standard android.media key for an audio-track switcher
                    // remote button. Toggle: pressing the same button while
                    // its panel is open dismisses it.
                    android.view.KeyEvent.KEYCODE_CAPTIONS -> {
                        showSubtitlePanel = subtitlesOffered && !showSubtitlePanel
                        if (showSubtitlePanel) {
                            // One menu at a time.
                            showDevicesPanel = false
                            showAudioPanel = false
                            showQualityPanel = false
                            showSpeedPanel = false
                        }
                        noteInteraction()
                        return@handler true
                    }
                    android.view.KeyEvent.KEYCODE_MEDIA_AUDIO_TRACK -> {
                        showAudioPanel = !showAudioPanel
                        if (showAudioPanel) {
                            showDevicesPanel = false
                            showSubtitlePanel = false
                            showQualityPanel = false
                            showSpeedPanel = false
                        }
                        noteInteraction()
                        return@handler true
                    }
                }
                // CENTER + ENTER when chrome is HIDDEN → toggle play/pause
                // (web-equivalent "click on video"). When chrome is visible
                // we let the focused button consume the event - and the
                // focused row of an open menu, chrome or not: OK there picks.
                val menuShown = showSubtitlePanel || showAudioPanel || showQualityPanel || showSpeedPanel || showDevicesPanel
                if (!controllerVisible && !menuShown) {
                    when (e.keyCode) {
                        android.view.KeyEvent.KEYCODE_DPAD_CENTER,
                        android.view.KeyEvent.KEYCODE_ENTER,
                        -> {
                            if (player.isPlaying) pause() else play()
                            return@handler true
                        }
                    }
                }
                // DPAD_LEFT/RIGHT when chrome is HIDDEN → seek ±10s. With
                // chrome visible those keys navigate between focused buttons,
                // and an open menu keeps them.
                if (!controllerVisible && !menuShown) {
                    when (e.keyCode) {
                        android.view.KeyEvent.KEYCODE_DPAD_LEFT -> {
                            back()
                            return@handler true
                        }
                        android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> {
                            forward()
                            return@handler true
                        }
                    }
                }
            }
            // Don't consume — let the focused control handle the key.
            false
        }
        KeyEventBus.register(handler)
        onDispose { KeyEventBus.clear(handler) }
    }

    // Live position polling — drives the custom scrubber + time labels. The
    // 250ms cadence is the same as chino-web's requestAnimationFrame-throttled
    // playhead update; finer would burn CPU, coarser would make scrubbing feel
    // laggy. positionMs / durationMs are remembered MutableStates so reads are
    // O(1) for the scrubber composable.
    var positionMs by remember { mutableStateOf(0L) }
    var durationMs by remember { mutableStateOf(0L) }
    var bufferedMs by remember { mutableStateOf(0L) }
    var isPlaying by remember { mutableStateOf(false) }
    LaunchedEffect(player) {
        while (true) {
            positionMs = player.currentPosition
            durationMs = player.duration.takeIf { it != C.TIME_UNSET } ?: 0L
            bufferedMs = player.bufferedPosition
            isPlaying = player.isPlaying
            delay(250)
        }
    }
    // Chrome auto-hide: visible for 4s after the last interaction while
    // playing, 8s while paused. lastInteractionTs / noteInteraction are
    // declared earlier (above the key-event handler that needs them).
    // An open menu keeps it: the menu stands above the control bar, and its
    // rows have the remote's keys.
    val menuOpen = showSubtitlePanel || showAudioPanel || showQualityPanel || showSpeedPanel || devicesOpen
    LaunchedEffect(lastInteractionTs, isPlaying, menuOpen, devicesShown.moving) {
        controllerVisible = true
        // Kept while the title is on its way, too.
        if (menuOpen || devicesShown.moving) return@LaunchedEffect
        val gracePeriod = if (isPlaying) 4_000L else 8_000L
        delay(gracePeriod)
        controllerVisible = false
    }
    val playPauseFocusRequester = barFocus.playPause
    val chromeCoroutineScope = androidx.compose.runtime.rememberCoroutineScope()
    // When chrome reappears (visible flips false→true), park focus on the
    // play/pause button so DPAD_LEFT/RIGHT lands on a sensible default. Without
    // this the BRAVIA's last-focused-view (sometimes None) means the first
    // DPAD press goes into a void and the user thinks the remote is broken.
    // An open menu keeps the focus: the chrome coming back (the remote's
    // subtitles key opens the menu over hidden chrome) moved the focus to
    // play/pause, out of the menu - DOWN went nowhere and OK paused the title.
    // A menu that closes - a pick, BACK - takes its focused row with it: the
    // focus goes back to the menu's button, never to play/pause, where the
    // next OK would pause the title (ControlBarFocusEffect).
    val openMenu = when {
        showSubtitlePanel -> PlayerMenu.Subtitles
        showAudioPanel -> PlayerMenu.Audio
        showQualityPanel -> PlayerMenu.Quality
        showSpeedPanel -> PlayerMenu.Speed
        devicesOpen -> PlayerMenu.Devices
        else -> null
    }
    ControlBarFocusEffect(controlsVisible = controllerVisible, openMenu = openMenu, focus = barFocus)
    // Paused from another device: the TV's own remote goes on from play. An
    // open menu keeps the focus, as it does everywhere.
    LaunchedEffect(pausedByAsk) {
        if (pausedByAsk > 0 && openMenu == null) focusFirstOf(listOf(barFocus.playPause), frames = 4)
    }
    // "from …" shows as long as the controls do.
    LaunchedEffect(controllerVisible) {
        if (!controllerVisible) askedBy = null
    }
    val backDispatcher = androidx.activity.compose.LocalOnBackPressedDispatcherOwner.current
    // The subtitle moves up above the controls while they show and back down
    // when they hide, at their own pace: the spring their fade runs on
    // (PlayerChromeOverlay's fadeIn and fadeOut).
    val subtitlePlacement = remember { mutableStateOf<SubtitlePlacement?>(null) }
    var controlsTop by remember { mutableStateOf<Float?>(null) }
    val subtitleLift by animateFloatAsState(
        targetValue = if (controllerVisible) 1f else 0f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "subtitleLift",
    )
    LaunchedEffect(subtitlePlacement.value, controlsTop, subtitleLift) {
        subtitlePlacement.value?.let { placement ->
            placement.controlsTop = controlsTop
            placement.lift = subtitleLift
        }
    }
    // What is on screen, laid out, and of which subtitle: a picture rises by
    // its own bottom edge.
    DisposableEffect(player, subtitlePlacement.value) {
        val placement = subtitlePlacement.value
        val cues = object : Player.Listener {
            override fun onCues(cueGroup: androidx.media3.common.text.CueGroup) {
                placement?.cues = cueGroup.cues
            }

            override fun onTracksChanged(tracks: Tracks) {
                placement?.subtitle(selectedSubtitle(tracks))
            }
        }
        placement?.subtitle(selectedSubtitle(player.currentTracks))
        placement?.cues = player.currentCues.cues
        player.addListener(cues)
        onDispose { player.removeListener(cues) }
    }
    // While a menu is open - subtitles, audio, quality, speed - the line
    // moves out of its way, left of it or above it, at the controls' pace,
    // and back when it closes (SubtitlePlacement): the menu never hides the
    // line it changes. The menu's corner stays known while the line goes
    // back.
    var menuCorner by remember { mutableStateOf<androidx.compose.ui.geometry.Offset?>(null) }
    var lastMenuCorner by remember { mutableStateOf<androidx.compose.ui.geometry.Offset?>(null) }
    val subtitleAside by animateFloatAsState(
        targetValue = if (menuCorner != null) 1f else 0f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "subtitleAside",
    )
    LaunchedEffect(subtitlePlacement.value, lastMenuCorner, subtitleAside) {
        subtitlePlacement.value?.let { placement ->
            placement.menuLeft = lastMenuCorner?.x
            placement.menuTop = lastMenuCorner?.y
            placement.aside = subtitleAside
        }
    }
    val onMenuCorner: (androidx.compose.ui.geometry.Offset?) -> Unit = remember {
        { corner ->
            menuCorner = corner
            if (corner != null) lastMenuCorner = corner
        }
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            // A tap or a click in the player says the same as a key.
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        if (awaitPointerEvent(PointerEventPass.Initial).type == PointerEventType.Press) askedBy = null
                    }
                }
            },
    ) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                PlayerView(ctx).apply {
                    this.player = player
                    // Default PlayerControlView is replaced by our custom
                    // Compose chrome below — disable it so we own the input
                    // model and visual styling completely. The PlayerView's
                    // SurfaceView is still in use; we just stop it from
                    // drawing its own control bar.
                    useController = false
                    // Hide PlayerView's built-in white buffering spinner —
                    // we render our own Compose spinner + text below so the
                    // two don't collide in the same screen-centre area.
                    setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
                    // Keep the screen on while the player is mounted. Without
                    // this the BRAVIA's idle-detector kicks the screensaver
                    // in during long passive scenes (a 2 h film with quiet
                    // dialogue scenes triggers it well before the credits).
                    // Sets FLAG_KEEP_SCREEN_ON on the host window while this
                    // view is attached; clears automatically when the user
                    // backs out of the player. We bind to "mounted" not "is
                    // playing" deliberately — pausing for 30 s shouldn't make
                    // the screen blank either.
                    keepScreenOn = true
                    // The subtitles' one look (SubtitleStyle.kt), drawn by
                    // this view alone: no box, a file's styles off but its
                    // italics and ruby, the viewer's own caption settings
                    // where they are on; above the controls while they show.
                    subtitlePlacement.value = subtitleView?.applySubtitleLook()
                }
            },
            // A quality switch rebuilds the ExoPlayer instance (player is
            // remember(masterUrl, reloadKey)); the factory only runs once, so
            // without this the PlayerView keeps the OLD, released player and
            // the surface goes black after switching quality. Re-bind whenever
            // the player instance changes — mirrors chino-mobile's
            // PlayerScreen.android.kt update block.
            update = { v -> if (v.player !== player) v.player = player },
        )
        // Covers the gap between mount and the first decoded frame, and a
        // rebuffer mid-stream: the loader alone, no line over the picture.
        val isPreparing = !sawFirstFrameState.value || bufferingState.value
        if (isPreparing) BufferingIndicator()
        // The quality menu /play/info offers (null: nothing to pick) and the
        // rung that plays, by its menu label — Auto says it: "Auto · Medium (720p)".
        // A mode without /play/info (an extra) has its master's variants for
        // a menu, and the entry it is on is the variant pinned.
        val byPlayInfo = viewModel.requests.playInfo
        val menu = remember(ready.playInfo, videoVariants) {
            if (byPlayInfo) qualityMenu(ready.playInfo) else variantMenu(videoVariants)
        }
        val quality = if (byPlayInfo) ready.currentQuality else pinnedVariant
        val playing = playingSize?.let { (w, h) -> playingLabel(w, h, menu) }
        // Custom Compose chrome — replaces the default PlayerControlView.
        // Layout mirrors chino-web's PlayerPage: top bar (back + home + title),
        // bottom bar (scrubber row + button row). Auto-hides after the grace
        // period set in `lastInteractionTs` above. The mode badge was removed
        // from the chrome — the Mode/encoder detail now lives only in the
        // Playback-info overlay (Info button), matching chino-web.
        // Everything over the picture, inside the TV's safe area: the one
        // inset the player lays its controls, menus and messages out in; the
        // bands behind the controls paint out to the screen's edges.
        androidx.compose.runtime.CompositionLocalProvider(LocalMenuCorner provides onMenuCorner) {
        PlayerSafeArea(
            controlsVisible = controllerVisible,
            onBarTop = { controlsTop = it },
            top = {
                PlayerTopChrome(
                    title = ready.title,
                    onBack = { backDispatcher?.onBackPressedDispatcher?.onBackPressed() },
                    onHome = onHome,
                    onUserInteraction = noteInteraction,
                    from = askedBy,
                    loadingOn = devicesShown.loadingOn?.let { statusLine(it, connected = true, state = "loading") },
                )
            },
            bottom = {
                PlayerBottomChrome(
                    isPlaying = isPlaying,
                    positionMs = positionMs,
                    durationMs = durationMs,
                    bufferedMs = bufferedMs,
                    segments = ready.segments,
                    trickplayCues = ready.trickplayCues,
                    trickplayBaseUrl = ready.trickplayBaseUrl,
                    streamToken = viewModel.passNow(ready.streamToken),
                    onPreviewRefused = viewModel::onLinkRefused,
                    muted = choices.muted,
                    volume = choices.volume,
                    onPlayPause = {
                        if (player.isPlaying) pause() else play()
                    },
                    onToggleMute = { choices.muted = !choices.muted },
                    onVolumeChange = { v -> choices.muted = false; choices.volume = v },
                    onScrubberSeek = ::seekTo,
                    onAudio = if (audioTracks.size > 1) {
                        { showAudioPanel = true }
                    } else null,
                    onSubtitles = if (offersSubtitles) {
                        { showSubtitlePanel = true }
                    } else null,
                    // A button is marked while its menu is open, and the
                    // subtitles' while a listed one is on.
                    captionsOn = showSubtitlePanel || listedOn != null,
                    onQuality = if (menu != null) {
                        { showQualityPanel = true }
                    } else null,
                    onSpeed = {
                        showSpeedPanel = true
                        showAudioPanel = false
                        showSubtitlePanel = false
                        showQualityPanel = false
                    },
                    speedActive = showSpeedPanel || choices.speed != 1f,
                    qualityActive = showQualityPanel,
                    audioActive = showAudioPanel,
                    onInfo = { showInfoOverlay = true },
                    // Prev/next chevrons only for episodes (parentSeriesId != null),
                    // matching web which hides them on movies.
                    onPrevEpisode = if (onPlayNext != null && ready.parentSeriesId != null) {
                        { resolveAndPlayPrev(viewModel, onPlayNext, chromeCoroutineScope) }
                    } else null,
                    onNextEpisode = if (onPlayNext != null && ready.parentSeriesId != null) {
                        { resolveAndPlayNext(viewModel, onPlayNext, chromeCoroutineScope) }
                    } else null,
                    playPauseFocusRequester = playPauseFocusRequester,
                    onUserInteraction = noteInteraction,
                    menuButton = barFocus::button,
                    onDevices = if (devicesShown.offered) {
                        {
                            showDevicesPanel = true
                            showAudioPanel = false
                            showSubtitlePanel = false
                            showQualityPanel = false
                            showSpeedPanel = false
                        }
                    } else null,
                    devicesActive = devicesOpen,
                )
            },
        ) {
        // The messages over the picture, one under the other: a pick's
        // ("Subtitles: English"), and a step down the player made by itself,
        // what it did and why (docs/chino, playback) - long enough to read
        // from the sofa, from the stream's first frame on.
        val qualityNotice by viewModel.qualityNotice.collectAsState()
        val notice = qualityNotice?.takeIf { sawFirstFrameState.value }
        if (bannerMessage != null || notice != null) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(top = 80.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                bannerMessage?.let { label -> SubtitleBanner(label = label, onDismiss = { bannerMessage = null }) }
                notice?.let { SubtitleBanner(label = it, durationMs = 6_000, onDismiss = viewModel::qualityNoticeShown) }
            }
        }
        if (showSubtitlePanel) {
            SubtitlePanel(
                menu = subtitleMenu,
                selected = listedOn,
                onSelect = ::pickSubtitle,
            )
        }
        if (showAudioPanel) {
            AudioPanel(
                tracks = audioTracks,
                onSelect = ::pickAudio,
                onDismiss = { showAudioPanel = false },
            )
        }
        if (showQualityPanel && menu != null) {
            QualityPanel(
                rungs = menu,
                active = chosenQuality(menu, quality, ready.playInfo)?.name,
                playing = playing,
                onPick = { rung ->
                    showQualityPanel = false
                    if (!pickReloads(menu, quality, ready.playInfo, rung)) {
                        // The row it is on: nothing to load, not even the q
                        // a step down left that shares its name.
                    } else if (!byPlayInfo) {
                        // A variant of the master: pinned in this player,
                        // where it plays on — no reload.
                        pinnedVariant = rung
                        applyVariantSelection(player, rung)
                    } else {
                        // The reload goes on at this playhead (prepare's atSec);
                        // the progress save is only the usual one, not what the
                        // reload reads.
                        val pos = (player.currentPosition / 1000L).toInt()
                        val dur = (player.duration.takeIf { it != C.TIME_UNSET } ?: 0).let { (it / 1000L).toInt() }
                        if (pos > 0) viewModel.reportProgress(pos, dur)
                        viewModel.switchQuality(rung, atSec = pos)
                    }
                },
                onDismiss = { showQualityPanel = false },
            )
        }
        if (showSpeedPanel) {
            SpeedPanel(
                current = choices.speed,
                onPick = { rate ->
                    showSpeedPanel = false
                    choices.speed = rate
                    viewModel.reportTelemetry("speed_select", mapOf("rate" to rate.toString()))
                },
                onDismiss = { showSpeedPanel = false },
            )
        }
        if (devicesOpen) {
            val moveScope = chromeCoroutineScope
            val all by remoteDevices.state.collectAsState()
            DeviceList(
                state = all,
                about = null,
                inPlayer = true,
                onPick = { meant ->
                    showDevicesPanel = false
                    noteInteraction()
                    // As it stands at the press.
                    val wish = leavingWish()
                    moveScope.launch {
                        val there = remoteDevices.moveFromPlayer(meant, Leaving(itemKey, extraKey, ready.title, null)) { wish }
                        // It plays there: this player is done, whether or not
                        // the server's ask to hand over was heard.
                        if (there) {
                            up.pause()
                            viewModel.giveUp()
                            onClose?.invoke() ?: backDispatcher?.onBackPressedDispatcher?.onBackPressed()
                        }
                    }
                },
            )
        }
        // The pills in the corner - a countdown, skip, next episode, skipped
        // intro - stand where an open menu does, above the control bar: one
        // thing in that corner at a time, the menu while it is open.
        val cornerFree = !menuOpen
        if (cornerFree) pendingSkip?.let { p ->
            SkipCountdownPill(prompt = p)
        }
        // Manual Skip Intro / Skip Recap / Skip Credits control — web parity
        // (PlayerPage skipSegment). Visible whenever the playhead is inside an
        // intro/recap/credits segment, independent of the binge auto-skip
        // setting. Seeks to the segment end (+250ms, like web) and reports the
        // skip. Hidden while an auto-skip countdown for that same segment is on
        // screen so the two affordances don't stack in the same corner (web
        // replaces the plain button with the countdown card the same way). It's
        // focusable so DPAD users can reach it, but never calls requestFocus —
        // so it can't steal focus from the playback controls.
        val activeManualSeg = if (pendingSkip == null) {
            ready.segments.firstOrNull { seg ->
                positionMs in seg.startMs until seg.endMs && seg.kind.lowercase() in SHOWN_KINDS
            }
        } else null
        // A post-credits preview gets a "Next episode ▶" card (play the teaser,
        // jump on activate); intro/recap/credits keep the plain "Skip …" button.
        // The preview claims the segment first so a post-credits recap shows
        // "Next episode" rather than "Skip Recap".
        val previewSeg = activeManualSeg
            ?.takeIf { onPlayNext != null && isPostCreditsPreview(it, ready.segments) }
        val skipSeg = if (pendingSkip == null) {
            skippableAt(ready.segments, positionMs, onPlayNext != null)
        } else null
        if (previewSeg != null && cornerFree) {
            NextEpisodeButton(
                onPlay = {
                    noteInteraction()
                    chromeCoroutineScope.launch {
                        val next = viewModel.resolveNextUp()
                        if (next != null && onPlayNext != null) {
                            viewModel.reportTelemetry("play_next_preview", mapOf("next" to next))
                            onPlayNext(next)
                        }
                    }
                },
            )
        }
        if (skipSeg != null && cornerFree) {
            SkipSegmentButton(
                segment = skipSeg,
                onSkip = {
                    noteInteraction()
                    skip(skipSeg)
                },
            )
        }
        if (showInfoOverlay) {
            PlaybackInfoOverlay(
                info = ready.playInfo,
                quality = qualityText(menu, quality, playing, ready.playInfo),
                audio = audioTracks.firstOrNull { it.selected }?.label?.replace(" • ", " · "),
                onDismiss = { showInfoOverlay = false },
            )
        }
        if (skippedIntroPill) {
            // Its 6 s run on while a menu hides it.
            LaunchedEffect(Unit) {
                delay(6_000)
                skippedIntroPill = false
            }
            if (cornerFree) SkippedIntroPill()
        }
        }
        }
    }
}

/**
 * Position-based reclassification of a next-episode preview. The analyzer
 * mislabels post-credits "next time on…" teasers as `recap` (a "Previously
 * on…" opener) — hundreds of them in the catalog — so a recap that STARTS at
 * or after the credits is really a post-roll preview, and an explicit `preview`
 * kind always is. Such segments get the "Next episode ▶" card treatment (play
 * the teaser, offer to jump) instead of the skip-recap treatment (seek past it,
 * which robbed the viewer of the teaser). A genuine opening recap starts near
 * 0:00 and keeps the skip behaviour.
 */
private fun isPostCreditsPreview(seg: Segment, all: List<Segment>): Boolean {
    when (seg.kind.lowercase()) {
        "preview" -> return true
        "recap" -> {
            val creditsStart = all
                .filter { it.kind.equals("credits", ignoreCase = true) }
                .minByOrNull { it.startMs }?.startMs ?: return false
            return seg.startMs >= creditsStart
        }
        else -> return false
    }
}

/* ─────────────────────────  the player's menus  ─────────────────────────
 * Subtitles, audio, quality and speed: menus of one choice each (ChoiceMenu,
 * one look with Settings' pickers), anchored bottom-right above the control
 * bar, never on it - its time labels stay whole - and inside the safe area.
 * They float over the video with no scrim; the first row (or the one picked)
 * takes the focus, CENTER picks, BACK closes (BackHandler at the call site).
 */

/** How far above the bottom of the player's safe area its menus stand: over
 *  the control bar, 12 dp clear of it ([PlayerSafeArea] measures it). */
internal val LocalMenuBottom = androidx.compose.runtime.compositionLocalOf { 0.dp }

/** How far above the bottom of the player's safe area the pills in its
 *  corner stand ([CornerPill]): over the control bar as the menus while it
 *  shows, else the room a focused pill's ring needs. */
internal val LocalPillBottom = androidx.compose.runtime.compositionLocalOf { ChinoFocus.Room }

/**
 * Everything over the picture, inside the TV's safe area: the controls,
 * [top] and the control bar [bottom], while [controlsVisible], and [over]
 * them the menus, the pills in the corner and the messages. The menus stand
 * above the bar ([LocalMenuBottom]), never on it; so do the pills while it
 * shows - none covers a button of the bar - and they go back down to the
 * safe area's bottom when it hides ([LocalPillBottom]), at the pace of its
 * fade. [onBarTop] hears where the bar's top is in the window: the
 * subtitles move up above it.
 */
@Composable
internal fun PlayerSafeArea(
    controlsVisible: Boolean,
    top: @Composable () -> Unit,
    bottom: @Composable () -> Unit,
    onBarTop: (Float) -> Unit = {},
    over: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit,
) {
    var barTop by remember { mutableStateOf<Float?>(null) }
    var safeBottom by remember { mutableStateOf(0f) }
    val density = androidx.compose.ui.platform.LocalDensity.current
    // 12 dp clear of the bar: that far above the safe area's bottom, which
    // the bar reaches into.
    val aboveBar = barTop?.let { t -> with(density) { (safeBottom - t).coerceAtLeast(0f).toDp() } + 12.dp } ?: 0.dp
    val pillBottom by androidx.compose.animation.core.animateDpAsState(
        targetValue = if (controlsVisible && barTop != null) aboveBar else ChinoFocus.Room,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "pillBottom",
    )
    cloud.nalet.chino.tv.ui.theme.SafeAreaOverlay {
        Spacer(Modifier.matchParentSize().onGloballyPositioned { safeBottom = it.boundsInWindow().bottom })
        PlayerChromeOverlay(
            visible = controlsVisible,
            top = top,
            bottom = {
                Box(Modifier.onGloballyPositioned { c -> c.boundsInWindow().top.let { barTop = it; onBarTop(it) } }) {
                    bottom()
                }
            },
        )
        androidx.compose.runtime.CompositionLocalProvider(
            LocalMenuBottom provides aboveBar,
            LocalPillBottom provides pillBottom,
        ) { over() }
    }
}

/** A pill in the corner of the player's safe area - a countdown, skip, next
 *  episode, skipped intro: at its bottom-right, with room for a focused
 *  pill's ring, above the control bar while it shows ([LocalPillBottom]). */
@Composable
private fun CornerPill(content: @Composable () -> Unit) {
    Box(
        modifier = Modifier.fillMaxSize().padding(
            start = ChinoFocus.Room,
            top = ChinoFocus.Room,
            end = ChinoFocus.Room,
            bottom = LocalPillBottom.current,
        ),
        contentAlignment = Alignment.BottomEnd,
    ) { content() }
}

/** Hears where an open menu of the player has its top-left corner, in
 *  window pixels, and null as it closes: the subtitle moves out of its way. */
internal val LocalMenuCorner =
    androidx.compose.runtime.staticCompositionLocalOf<(androidx.compose.ui.geometry.Offset?) -> Unit> { {} }

/** A player's menu at the bottom-right of the safe area, above the control
 *  bar: as wide as its widest row, [minWidth] at least (ChoiceMenu). It says
 *  where its top-left corner is while it is open ([LocalMenuCorner]). */
@Composable
private fun MenuPopover(header: String, minWidth: Dp, content: @Composable ColumnScope.() -> Unit) {
    val corner = LocalMenuCorner.current
    androidx.compose.runtime.DisposableEffect(corner) { onDispose { corner(null) } }
    Box(
        modifier = Modifier.fillMaxSize().padding(bottom = LocalMenuBottom.current),
        contentAlignment = Alignment.BottomEnd,
    ) {
        cloud.nalet.chino.tv.ui.theme.ChoiceMenu(
            header = header,
            minWidth = minWidth,
            modifier = Modifier.onGloballyPositioned { corner(it.boundsInWindow().topLeft) },
            content = content,
        )
    }
}

/** Splits the TV audio label "primary • channels • codec" into
 *  (primary, "channels · codec") to match web/mobile's two-line row. */
private fun splitAudioLabel(label: String): Pair<String, String?> {
    val parts = label.split(" • ")
    if (parts.size <= 1) return label to null
    return parts[0] to parts.drop(1).joinToString(" · ").ifBlank { null }
}

/** The quality menu ([qualityMenu]): Auto and a packaged title's rungs, or
 *  an on-the-fly transcode's high / medium / low, by the server's labels.
 *  [active] is the entry the player is on; on Auto, its row names the rung
 *  that plays ([playing]): "Auto · Medium (720p)". */
@Composable
internal fun QualityPanel(
    rungs: List<cloud.nalet.chino.tv.data.api.QualityRung>,
    active: String?,
    playing: String?,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focusRequester.requestFocus() } }
    // It opens on the quality picked.
    val picked = rungs.indexOfFirst { it.name == active }.coerceAtLeast(0)
    // As wide as its picked row: "Auto · Medium (720p)" with its mark, whole.
    MenuPopover(header = "quality", minWidth = 200.dp) {
        rungs.forEachIndexed { idx, rung ->
            ChoiceRow(
                label = if (rung.name == AUTO && active == AUTO) autoLabel(rung.label, playing) else rung.label,
                selected = rung.name == active,
                focusRequester = focusRequester.takeIf { idx == picked },
                onClick = { onPick(rung.name) },
            )
        }
    }
}

/** The playback-speed menu: the web's rates, 1x by its name, "normal"
 *  (every app's word for it), the others by their factor ("1.25x"). */
@Composable
internal fun SpeedPanel(
    current: Float,
    onPick: (Float) -> Unit,
    onDismiss: () -> Unit,
) {
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focusRequester.requestFocus() } }
    // It opens on the speed picked, as every menu of one choice does: an
    // OK at once changes nothing.
    val picked = SPEEDS.indexOf(current).takeIf { it >= 0 } ?: SPEEDS.indexOf(1.0f)
    MenuPopover(header = "speed", minWidth = 180.dp) {
        SPEEDS.forEachIndexed { idx, rate ->
            ChoiceRow(
                label = speedLabel(rate),
                selected = rate == current,
                focusRequester = focusRequester.takeIf { idx == picked },
                onClick = { onPick(rate) },
            )
        }
    }
}

/** The speeds the menu offers, the web's: seven steps, 1.75x among them. */
internal val SPEEDS = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f)

/** A speed as the menu names it: "normal" for 1x, else its factor, "0.5x",
 *  "2x". */
internal fun speedLabel(rate: Float): String = when {
    rate == 1.0f -> "normal"
    rate == rate.toInt().toFloat() -> "${rate.toInt()}x"
    else -> "${rate}x"
}

sealed class PendingSkip {
    abstract val key: String
    abstract val secLeft: Int
    abstract val kind: String
    abstract fun withSecLeft(n: Int): PendingSkip

    data class SkipIntro(override val key: String, val endMs: Long, override val secLeft: Int) : PendingSkip() {
        override val kind = "intro"
        override fun withSecLeft(n: Int) = copy(secLeft = n)
    }
    data class SkipRecap(override val key: String, val endMs: Long, override val secLeft: Int) : PendingSkip() {
        override val kind = "recap"
        override fun withSecLeft(n: Int) = copy(secLeft = n)
    }
    data class PlayNext(override val key: String, override val secLeft: Int) : PendingSkip() {
        override val kind = "next"
        override fun withSecLeft(n: Int) = copy(secLeft = n)
    }
    /** Post-credits next-episode preview: the teaser plays while a "Next episode
     *  ▶ in Ns" card counts down to the jump (BACK cancels → keep watching the
     *  teaser). Unlike [PlayNext] it does NOT seek/skip — the preview stays on
     *  screen underneath the card. */
    data class PreviewNext(override val key: String, override val secLeft: Int) : PendingSkip() {
        override val kind = "preview"
        override fun withSecLeft(n: Int) = copy(secLeft = n)
    }
}

@Composable
private fun SkipCountdownPill(prompt: PendingSkip) {
    val message = when (prompt) {
        is PendingSkip.SkipIntro -> "Skipping intro in ${prompt.secLeft}s"
        is PendingSkip.SkipRecap -> "Skipping recap in ${prompt.secLeft}s"
        is PendingSkip.PlayNext -> "Up next in ${prompt.secLeft}s"
        is PendingSkip.PreviewNext -> "Next episode ▶ in ${prompt.secLeft}s"
    }
    CornerPill {
        Column(
            modifier = Modifier
                .background(ChinoSurface, shape = RectangleShape)
                .border(1.dp, ChinoBorder, RectangleShape)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(text = message, color = ChinoFg, fontWeight = FontWeight.SemiBold)
            Text(
                text = "Press BACK to cancel",
                color = ChinoMuted,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

/** Manual skip control — a focusable pill at the bottom-end that seeks past the
 *  current intro/recap/credits segment. Independent of the binge auto-skip
 *  setting (web parity: the plain "Skip Intro/Recap/Credits" button on
 *  PlayerPage). Wording matches web exactly. Focusable + DPAD-activatable
 *  (CENTER/ENTER), but the caller never requests focus onto it so it can't
 *  steal focus from the transport controls; the user DPADs over to it. */
@Composable
internal fun SkipSegmentButton(
    segment: Segment,
    onSkip: () -> Unit,
) {
    // Web wording: "Skip Intro" / "Skip Recap" / "Skip Credits".
    val label = when (segment.kind.lowercase()) {
        "intro" -> "skip intro"
        "recap" -> "skip recap"
        "credits" -> "skip credits"
        else -> "skip"
    }
    // Web's button is white-on-black: a filled button, its fill kept on focus.
    val focus = rememberItemFocus()
    CornerPill {
        Row(
            modifier = Modifier
                .focusStyle(focus, FocusKind.Control, surface = Color.White, filled = true)
                .focusable()
                .onKeyEvent { e ->
                    if (e.type == KeyEventType.KeyDown &&
                        (e.nativeKeyEvent.keyCode == android.view.KeyEvent.KEYCODE_DPAD_CENTER ||
                            e.nativeKeyEvent.keyCode == android.view.KeyEvent.KEYCODE_ENTER)) {
                        onSkip(); true
                    } else false
                }
                .padding(horizontal = 18.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            androidx.tv.material3.Icon(
                imageVector = Lucide.SkipForward,
                contentDescription = null,
                tint = Color.Black,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = label,
                color = Color.Black,
                style = MaterialTheme.typography.labelLarge.copy(fontFamily = cloud.nalet.chino.tv.ui.theme.ChinoMonoFamily),
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

/** "Next episode ▶" card shown over a post-credits preview (a next-episode
 *  teaser the analyzer mislabelled as a recap, or an explicit `preview`). Plays
 *  the teaser underneath; activating jumps straight to the next episode. Styled
 *  as the brand-blue counterpart of [SkipSegmentButton] so it reads as the same
 *  "there's an action here" affordance family. Focusable + DPAD-activatable but
 *  never requests focus, so it can't steal focus from the transport controls. */
@Composable
private fun NextEpisodeButton(
    onPlay: () -> Unit,
) {
    // Blue (this is the primary action, not a dismiss): a filled button, its
    // fill kept on focus.
    val focus = rememberItemFocus()
    CornerPill {
        Row(
            modifier = Modifier
                .focusStyle(focus, FocusKind.Control, surface = ChinoAccent, filled = true)
                .focusable()
                .onKeyEvent { e ->
                    if (e.type == KeyEventType.KeyDown &&
                        (e.nativeKeyEvent.keyCode == android.view.KeyEvent.KEYCODE_DPAD_CENTER ||
                            e.nativeKeyEvent.keyCode == android.view.KeyEvent.KEYCODE_ENTER)) {
                        onPlay(); true
                    } else false
                }
                .padding(horizontal = 18.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // The label in the page's colour, as on every filled blue button.
            androidx.tv.material3.Icon(
                imageVector = Lucide.SkipForward,
                contentDescription = null,
                tint = ChinoBg,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = "next episode",
                color = ChinoBg,
                style = MaterialTheme.typography.labelLarge.copy(fontFamily = cloud.nalet.chino.tv.ui.theme.ChinoMonoFamily),
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

/**
 * The subtitle menu (SubtitleChoices.kt): "off" first, then the languages
 * that matter here - the viewer's, the server's - then "more languages",
 * which opens the rest of the title's tracks below it, its arrow turning. It
 * opens on the subtitle that is on, the rest already open where that one is
 * among them. DPAD-navigable; CENTER picks, BACK closes (the caller's
 * BackHandler).
 */
@Composable
internal fun SubtitlePanel(
    menu: SubtitleMenu,
    /** The menu id of the subtitle on; null for off. One the menu doesn't
     *  list - the foreign-language parts - counts as off. */
    selected: String?,
    onSelect: (SubtitleEntry?) -> Unit,
) {
    val on = selected?.takeIf { id -> menu.all.any { it.id == id } }
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focusRequester.requestFocus() } }
    MenuPopover(header = "subtitles", minWidth = 380.dp) {
        SubtitleRows(menu, on, offMarked = on == null, focusRequester = focusRequester, onSelect = onSelect)
    }
}

/** The rows of a subtitle menu: the player's, and the one another device is
 *  asked from. [on] is the row marked, "off" where [offMarked]; the focus
 *  requester goes to the row marked, else to "off". */
@Composable
internal fun SubtitleRows(
    menu: SubtitleMenu,
    on: String?,
    offMarked: Boolean,
    focusRequester: FocusRequester?,
    onSelect: (SubtitleEntry?) -> Unit,
) {
    var moreOpen by remember { mutableStateOf(on != null && menu.more.any { it.id == on }) }
    ChoiceRow(
        label = SUBTITLES_OFF_NAME,
        selected = offMarked,
        focusRequester = focusRequester.takeIf { on == null },
        onClick = { onSelect(null) },
    )
    menu.top.forEach { entry ->
        SubtitleRow(entry, entry.id == on, focusRequester.takeIf { entry.id == on }, onSelect)
    }
    if (menu.more.isNotEmpty()) {
        ChoiceRow(
            label = "more languages",
            selected = false,
            trailing = { DisclosureArrow(open = moreOpen) },
            onClick = { moreOpen = !moreOpen },
        )
        if (moreOpen) {
            menu.more.forEach { entry ->
                SubtitleRow(entry, entry.id == on, focusRequester.takeIf { entry.id == on }, onSelect)
            }
        }
    }
}

@Composable
private fun SubtitleRow(
    entry: SubtitleEntry,
    selected: Boolean,
    focusRequester: FocusRequester?,
    onSelect: (SubtitleEntry?) -> Unit,
) {
    ChoiceRow(
        label = entry.label,
        selected = selected,
        focusRequester = focusRequester,
        maxLines = 2,
        onClick = { onSelect(entry) },
    )
}

/** The arrow of "more languages": down while closed, up once open. */
@Composable
private fun DisclosureArrow(open: Boolean) {
    val turn by androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (open) 180f else 0f,
        animationSpec = tween(durationMillis = 150),
        label = "disclosure",
    )
    androidx.compose.foundation.Image(
        imageVector = Lucide.ChevronDown,
        contentDescription = null,
        colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(ChinoMuted),
        modifier = Modifier.size(16.dp).graphicsLayer { rotationZ = turn },
    )
}

/** A text track as the player lists it, and what the menu is told of it. */
data class SubtitleTrack(
    /** Its menu id ([SubtitleTrackInfo.id]). */
    val id: String,
    val selected: Boolean,
    // Internal pointers so selectSubtitle can build the override.
    val group: Tracks.Group,
    val trackIndex: Int,
    val info: SubtitleTrackInfo,
)

/** The player's text tracks: each side-loaded one by its own id
 *  ([sideLoadedId]: "side:…", "emb:…"), a rendition of the master by
 *  Media3's; their language, label, kind and whether they are pictures, as
 *  the menu needs them. */
private fun collectSubtitleTracks(tracks: Tracks): List<SubtitleTrack> =
    tracks.groups
        .filter { it.type == C.TRACK_TYPE_TEXT }
        .flatMap { g -> (0 until g.length).map { i -> g to i } }
        .map { (g, i) ->
            val fmt = g.getTrackFormat(i)
            val id = sideLoadedId(fmt.id) ?: "${g.mediaTrackGroup.id}#$i"
            SubtitleTrack(
                id = id,
                selected = g.isTrackSelected(i),
                group = g,
                trackIndex = i,
                info = SubtitleTrackInfo(
                    id = id,
                    lang = fmt.language,
                    title = fmt.label,
                    forced = (fmt.selectionFlags and C.SELECTION_FLAG_FORCED) != 0,
                    sdh = (fmt.roleFlags and C.ROLE_FLAG_DESCRIBES_MUSIC_AND_SOUND) != 0,
                    image = isImageSubtitle(fmt.sampleMimeType, fmt.codecs),
                ),
            )
        }

/**
 * Switches the subtitle [id] on - the one text track the player plays,
 * whatever was on before - or, for null, every subtitle off. Nothing where
 * that is already so: the effect that calls it runs again on every change of
 * the tracks.
 */
private fun selectSubtitle(player: ExoPlayer, tracks: List<SubtitleTrack>, id: String?) {
    val params = player.trackSelectionParameters
    val textOff = C.TRACK_TYPE_TEXT in params.disabledTrackTypes
    val on = tracks.filter { it.selected }
    val target = id?.let { want -> tracks.firstOrNull { it.id == want } }
    if (target == null) {
        if (textOff && on.isEmpty()) return
        player.trackSelectionParameters = params.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            .clearOverridesOfType(C.TRACK_TYPE_TEXT)
            .build()
        return
    }
    val override = params.overrides[target.group.mediaTrackGroup]
    if (!textOff && on.size == 1 && on[0].id == target.id && override?.trackIndices == listOf(target.trackIndex)) return
    player.trackSelectionParameters = params.buildUpon()
        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
        .setOverrideForType(TrackSelectionOverride(target.group.mediaTrackGroup, target.trackIndex))
        .build()
}

data class AudioTrack(
    val id: String,
    val label: String,
    val selected: Boolean,
    val group: Tracks.Group,
    val trackIndex: Int,
    /** Its language tag, which the forced subtitle follows. */
    val language: String? = null,
)

/** Builds the user-facing label from format metadata: the language first
 *  ("German", "No dialogue" for zxx), the NAME where there is none or where
 *  it tells two apart ([audioLabels]). Appends the codec and the channels in
 *  words when present ([audioDetail]) so "English • E-AC-3 • 5.1"
 *  disambiguates surround vs stereo — a
 *  package's 5.1 E-AC-3 companion beside its stereo twin, both of one
 *  language. Only the tracks the TV can play are listed: a pick of one it
 *  can neither decode nor pass through would fail the playback. */
private fun collectAudioTracks(tracks: Tracks): List<AudioTrack> {
    val found = tracks.groups
        .filter { it.type == C.TRACK_TYPE_AUDIO }
        .flatMap { g ->
            (0 until g.length).filter { g.isTrackSupported(it, /* allowExceedsCapabilities= */ true) }.map { i -> g to i }
        }
    val formats = found.map { (g, i) -> g.getTrackFormat(i) }
    // Its codec and its channels in words, "AAC · Stereo", "E-AC-3 · 5.1"
    // (docs/chino, playback: never "2ch").
    val details = formats.map { fmt -> audioDetail(audioCodec(fmt.codecs, fmt.sampleMimeType), fmt.channelCount) }
    val labels = audioLabels(
        formats.mapIndexed { k, fmt -> AudioLabelInput(fmt.language, fmt.label, details[k].joinToString(" • ")) },
    )
    return found.mapIndexed { k, (g, i) ->
        AudioTrack(
            id = "${g.mediaTrackGroup.id}#$i",
            label = (listOf(labels[k]) + details[k]).joinToString(" • "),
            selected = g.isTrackSelected(i),
            group = g,
            trackIndex = i,
            language = formats[k].language,
        )
    }
}

/** The master's video variants the device plays, as Media3 read them: each
 *  one's track in the video group, its picture size, codec and bitrate — what
 *  [variantMenu] makes a quality menu of. */
private fun collectVideoVariants(tracks: Tracks): List<VideoVariant> {
    val group = tracks.groups.firstOrNull { it.type == C.TRACK_TYPE_VIDEO } ?: return emptyList()
    return (0 until group.length).filter { group.isTrackSupported(it) }.map { i ->
        val fmt = group.getTrackFormat(i)
        VideoVariant(track = i, width = fmt.width, height = fmt.height, codec = fmt.codecs, bitrate = fmt.bitrate)
    }
}

/** Pins the video variant a [variantMenu] entry names (its track), or, on
 *  Auto, lets the player adapt again. */
private fun applyVariantSelection(player: ExoPlayer, name: String) {
    val group = player.currentTracks.groups.firstOrNull { it.type == C.TRACK_TYPE_VIDEO }
    val track = name.toIntOrNull()?.takeIf { group != null && it in 0 until group.length }
    val params = player.trackSelectionParameters.buildUpon()
    if (group == null || track == null) {
        params.clearOverridesOfType(C.TRACK_TYPE_VIDEO)
    } else {
        params.setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, track))
    }
    player.trackSelectionParameters = params.build()
}

private fun applyAudioSelection(player: ExoPlayer, track: AudioTrack): String {
    val params = player.trackSelectionParameters
    player.trackSelectionParameters = params.buildUpon()
        .setOverrideForType(TrackSelectionOverride(track.group.mediaTrackGroup, track.trackIndex))
        .build()
    return "Audio: ${track.label}"
}

/** Switches the viewer's [pick] on where [player] plays another track of
 *  [tracks]; true where it did, and the tracks change once more. Nothing
 *  where it plays, was asked for already, or is not in the stream. */
private fun restoreAudio(player: ExoPlayer, tracks: List<AudioTrack>, pick: AudioPick?): Boolean {
    val track = pick?.let { pickedAudio(tracks, it) } ?: return false
    if (track.selected) return false
    val asked = player.trackSelectionParameters.overrides[track.group.mediaTrackGroup]
    if (asked?.trackIndices == listOf(track.trackIndex)) return false
    applyAudioSelection(player, track)
    return true
}

/** Side panel listing each audio track. Mirrors SubtitlePanel structurally
 *  (could be refactored to a generic TrackPanel<T> once we hit a fourth panel
 *  variant, but two near-clones is not yet pulling weight). */
@Composable
internal fun AudioPanel(
    tracks: List<AudioTrack>,
    onSelect: (AudioTrack) -> Unit,
    onDismiss: () -> Unit,
) {
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focusRequester.requestFocus() } }
    MenuPopover(header = "audio", minWidth = 300.dp) {
        if (tracks.isEmpty()) {
            ChoiceNote("No audio tracks")
        } else {
            // It opens on the track that plays.
            val picked = tracks.indexOfFirst { it.selected }.coerceAtLeast(0)
            tracks.forEachIndexed { idx, track ->
                val (primary, suffix) = splitAudioLabel(track.label)
                ChoiceRow(
                    label = primary,
                    secondary = suffix,
                    selected = track.selected,
                    focusRequester = focusRequester.takeIf { idx == picked },
                    onClick = { onSelect(track) },
                )
            }
        }
    }
}

@Composable
private fun PlaybackInfoOverlay(
    info: cloud.nalet.chino.tv.data.api.PlayInfo?,
    quality: String,
    /** The audio track that plays, as the audio menu names it ("English ·
     *  E-AC-3 · 5.1"); null before the player has picked one. */
    audio: String?,
    onDismiss: () -> Unit,
) {
    // Auto-dismiss after 8s — same dwell as chino-web's info badge so the user
    // doesn't have to remember to BACK out of it. BACK also dismisses (handled
    // by the BackHandler at the caller).
    LaunchedEffect(Unit) {
        delay(8_000)
        onDismiss()
    }
    // Top-right card: filename, mode + encoder, WxH, codecs, quality rung.
    // Mirrors chino-web's "Playback info" tooltip — useful for diagnosing
    // whether a slow segment hit transcode-libx264 vs passthrough-NVENC.
    val rows = buildList {
        info?.filename?.takeIf { it.isNotBlank() }?.let { add("File" to it) }
        info?.mode?.takeIf { it.isNotBlank() }?.let { mode ->
            val encoder = info.encoder?.takeIf { it.isNotBlank() && mode == "transcode" }
            add("Mode" to if (encoder != null) "$mode ($encoder)" else mode)
        }
        info?.reason?.takeIf { it.isNotBlank() }?.let { add("Reason" to it) }
        info?.container?.takeIf { it.isNotBlank() }?.let { add("Container" to it) }
        val codec = info?.videoCodec?.takeIf { it.isNotBlank() }
        val resolution = if ((info?.width ?: 0) > 0 && (info?.height ?: 0) > 0) "${info?.width}x${info?.height}" else null
        listOfNotNull(codec, resolution).takeIf { it.isNotEmpty() }?.let { add("Video" to it.joinToString(" • ")) }
        // The track that plays, else the codec /play/info says it starts on:
        // a stereo output starts on the stereo twin of the 5.1 default.
        (audio ?: info?.audioCodec)?.takeIf { it.isNotBlank() }?.let { add("Audio" to it) }
        if (quality.isNotBlank()) add("Quality" to quality)
        if (isEmpty()) add("Info" to "No playback metadata available")
    }
    // At the safe area's top-right corner, its text inside it.
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.TopEnd,
    ) {
        Column(
            modifier = Modifier
                .background(ChinoSurface, shape = RectangleShape)
                .border(1.dp, ChinoBorder, RectangleShape)
                .padding(horizontal = 16.dp, vertical = 14.dp)
                .width(360.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = "playback info",
                color = ChinoFg,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            rows.forEach { (label, value) ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "$label:",
                        color = ChinoMuted,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.width(80.dp),
                    )
                    Text(
                        text = value,
                        color = ChinoText,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }
    }
}

@Composable
private fun TitleOverlay(title: String) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    colors = listOf(Color(0xCC000000), Color.Transparent),
                ),
            )
            // Match the top-chrome's 32dp horizontal inset so the title
            // doesn't shift left/right when the controller shows/hides.
            .padding(horizontal = 32.dp, vertical = 24.dp),
    ) {
        Column {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                color = ChinoFg,
            )
        }
    }
}

/** Brief bottom-end pill shown right after a binge auto-play-next chain
 *  opened the player past the intro. The caller dismisses it after 6 s;
 *  BACK during that window is intercepted by the caller's BackHandler to
 *  undo the skip (seek back to 0:00). Mirrors the "Skipping intro in Ns"
 *  SkipCountdownPill styling so the user reads it as the same affordance
 *  family. */
@Composable
private fun SkippedIntroPill() {
    CornerPill {
        Column(
            modifier = Modifier
                .background(ChinoSurface, shape = RectangleShape)
                .border(1.dp, ChinoBorder, RectangleShape)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(text = "Skipped intro", color = ChinoFg, fontWeight = FontWeight.SemiBold)
            Text(
                text = "Press BACK to watch from the start",
                color = ChinoMuted,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
private fun SubtitleBanner(label: String, durationMs: Long = 2_000, onDismiss: () -> Unit) {
    LaunchedEffect(label) {
        delay(durationMs)
        onDismiss()
    }
    // On a solid surface: nothing over the picture is see-through
    // (docs/chino, playback).
    Box(
        modifier = Modifier
            .background(ChinoSurface, shape = RectangleShape)
            .border(1.dp, ChinoBorder, RectangleShape)
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Text(text = label, color = ChinoText, style = MaterialTheme.typography.bodyLarge)
    }
}

/** The part at [positionMs] that can be skipped: an intro, a recap or the
 *  credits - not a teaser after the credits, which offers the next episode
 *  where there is one to go to ([canPlayNext]). */
private fun skippableAt(segments: List<Segment>, positionMs: Long, canPlayNext: Boolean): Segment? =
    segments
        .firstOrNull { positionMs in it.startMs until it.endMs && it.kind.lowercase() in SHOWN_KINDS }
        ?.takeUnless { canPlayNext && isPostCreditsPreview(it, segments) }
        ?.takeIf { it.kind.lowercase() in SKIPPABLE_MANUAL_KINDS }

/** The name every player of the title knows the audio [track] by. */
private fun audioName(player: Player, track: AudioTrack): String? =
    renditionName(player, track.group.getTrackFormat(track.trackIndex).id)

/** The name every player of the title knows the subtitle [track] by: a
 *  sidecar's id, "emb:…" for a stream of the file, else its rendition's. */
private fun subtitleName(player: Player, track: SubtitleTrack): String? = when {
    track.id.startsWith(SIDECAR_ID) -> track.id.removePrefix(SIDECAR_ID)
    track.id.startsWith(EMBEDDED_ID) -> track.id
    else -> renditionName(player, track.group.getTrackFormat(track.trackIndex).id)
}

/** Goes to the episode [resolve] names, by the way the player goes to any
 *  next one - where there is one, and it is [wanted] still once it is known. */
private suspend fun playEpisode(resolve: suspend () -> String?, onPlay: (String) -> Unit, wanted: () -> Boolean = { true }) {
    val episode = resolve()
    if (episode != null && wanted()) onPlay(episode)
}

@Composable
private fun Centered(text: String, isError: Boolean = false) {
    Box(
        modifier = Modifier.fillMaxSize().background(Color.Black),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private fun formatTime(totalSec: Int): String {
    val h = totalSec / 3600
    val m = (totalSec % 3600) / 60
    val s = totalSec % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

/** Rotating arc spinner — matches chino-web's `animate-spin` ring icon. Hand
 *  rolled with Canvas + infiniteRepeatable so we don't pull in Material3 (TV
 *  Material doesn't expose CircularProgressIndicator and full Material3 would
 *  bloat the APK by ~700 KB for one widget). */
/** While the picture is on its way - before the first frame, or a stall
 *  mid-stream: the loader in the middle of the screen, and nothing to read.
 *  Its being there says what is happening; a line of words would only
 *  repeat it. */
@Composable
internal fun BufferingIndicator() {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        PreparingSpinner()
    }
}

@Composable
internal fun PreparingSpinner(diameter: Dp = 56.dp, thickness: Dp = 5.dp, color: Color = ChinoAccent) {
    val infinite = rememberInfiniteTransition(label = "spinner")
    val rotation by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 900, easing = LinearEasing),
        ),
        label = "spinner_rotation",
    )
    Canvas(modifier = Modifier.size(diameter)) {
        val stroke = androidx.compose.ui.graphics.drawscope.Stroke(width = thickness.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round)
        // Background track — full circle at low opacity.
        drawArc(
            color = Color(0x33FFFFFF),
            startAngle = 0f,
            sweepAngle = 360f,
            useCenter = false,
            style = stroke,
        )
        // Foreground arc — 270° wedge that rotates. The leading 1/4 of the
        // ring is transparent which produces the chasing-comet look.
        drawArc(
            color = color,
            startAngle = rotation,
            sweepAngle = 270f,
            useCenter = false,
            style = stroke,
        )
    }
}

/** Resolves the next-episode id off the main thread, then jumps the player at it
 *  via the navigation callback. Fire-and-forget so the click handler isn't
 *  blocked while chino-api computes the next id. */
private fun resolveAndPlayNext(
    viewModel: PlayerViewModel,
    onPlayNext: (String) -> Unit,
    scope: CoroutineScope,
) {
    scope.launch { playEpisode(viewModel::resolveNextEpisode, onPlayNext) }
}

/** Counterpart for the Prev chevron — same nav callback because navigating to
 *  another episode pops the current player off the stack either way. Returns
 *  silently when we're on the first episode of a series. */
private fun resolveAndPlayPrev(
    viewModel: PlayerViewModel,
    onPlay: (String) -> Unit,
    scope: CoroutineScope,
) {
    scope.launch { playEpisode(viewModel::resolvePrevEpisode, onPlay) }
}
