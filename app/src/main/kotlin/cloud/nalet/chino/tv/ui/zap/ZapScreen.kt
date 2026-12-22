package cloud.nalet.chino.tv.ui.zap

import cloud.nalet.chino.tv.ui.theme.ChinoFg
import cloud.nalet.chino.tv.ui.theme.ChinoAccent
import cloud.nalet.chino.tv.ui.theme.ChinoBg
import cloud.nalet.chino.tv.ui.theme.StateIcons
import cloud.nalet.chino.tv.ui.theme.ChinoMuted
import cloud.nalet.chino.tv.ui.theme.ChinoText
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.ui.PlayerView
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import cloud.nalet.chino.tv.ChinoTvApp
import cloud.nalet.chino.tv.ui.player.PlayerInTheBackground
import cloud.nalet.chino.tv.ui.player.PlayingElsewhereDialog
import cloud.nalet.chino.tv.ui.player.SessionLoadErrorPolicy
import cloud.nalet.chino.tv.ui.player.StreamStoppedScreen
import cloud.nalet.chino.tv.ui.player.firstVariantTrackSelector
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import coil.compose.AsyncImage
import com.composables.icons.lucide.Bookmark
import com.composables.icons.lucide.Lucide
import cloud.nalet.chino.tv.ui.theme.ChinoSurfaceHi
import cloud.nalet.chino.tv.ui.theme.SafeAreaOverlay
import cloud.nalet.chino.tv.ui.theme.paintToScreenEdges

/** How long the channel-info overlay lingers before fading (old-TV info-bar feel). */
private const val OVERLAY_LINGER_MS = 60_000L

/** Auto-skip unplayable channels (e.g. a 404 master.m3u8 / no packaged asset),
 *  but stop after this many in a row so a bad pool can't spin forever. */
private const val MAX_DEAD_CHANNELS_IN_A_ROW = 6

/**
 * Full-screen channel-surf ("Zap") experience — TV only. A single reused
 * ExoPlayer plays a random scene of each card WITH SOUND (channel-surf, not a
 * silent teaser); DPAD-DOWN or CH+ flips to the next channel (and hides the
 * info), CH- goes back a channel, DPAD-UP brings the info overlay back, LEFT
 * toggles mute, CENTER expands into the real player at the current scene, BACK
 * returns home. The info overlay auto-fades after ~60s.
 */
@Composable
fun ZapScreen(
    viewModel: ZapViewModel,
    onExpand: (itemId: String, resumeSec: Int) -> Unit,
    onHome: () -> Unit,
) {
    val state by viewModel.state.collectAsState()
    val savedItems by viewModel.savedItems.collectAsState()
    val context = androidx.compose.ui.platform.LocalContext.current
    val container = remember { (context.applicationContext as ChinoTvApp).container }

    // One long-lived player reused across every channel — swapping the media
    // source (NOT rebuilding the player) avoids decoder churn while surfing.
    // Plays with sound by default (channel-surf); LEFT toggles mute.
    // Built once the player before it is released (OnePlayer): back from a
    // title, that title's screen is still up as this one starts again.
    val player = remember {
        // Its video decoder starts on the view's surface alone, as a title's
        // does (SurfaceFirstVideo.kt).
        val builder = ExoPlayer.Builder(context, cloud.nalet.chino.tv.ui.player.SurfaceFirstRenderersFactory(context))
            // A card starts on the master's first variant: the one the
            // prefetch and chino-stream warmed.
            .setTrackSelector(firstVariantTrackSelector(context))
        container.onePlayer
            .next(release = ExoPlayer::release) { builder.build() }.apply {
                volume = 1f
                playWhenReady = true
                repeatMode = Player.REPEAT_MODE_OFF
                // A card plays in stereo: the DEFAULT rendition of the first
                // variant's group, the stereo AAC one, which the prefetch and
                // chino-stream warm. Its caps name no surround codec
                // (CodecCaps.zapQuery), so chino-stream serves it the stereo
                // tracks alone; and of two it keeps to the stereo one.
                trackSelectionParameters = trackSelectionParameters.buildUpon()
                    .setMaxAudioChannelCount(2)
                    // Zap has no subtitles. A FORCED rendition of the master
                    // in the language of the audio would come on by itself.
                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                    .build()
            }
    }
    // Info overlay + dead-channel guard declared above the listener so it can drive them.
    var overlayVisible by remember { mutableStateOf(true) }
    var muted by remember { mutableStateOf(false) }
    // The person turned the channel (DOWN, CH+, CH-): the channel that comes
    // plays, also where the player waits paused since the app went to the
    // background (issue 28). One that comes by itself - Zap's first, a dead
    // channel skipped - plays only where the player was playing.
    var turned by remember { mutableStateOf(false) }
    // Cold-start artwork gate: the item's backdrop fills the screen UNDER the
    // PlayerView until the decoder renders its first frame (web's ZapCard
    // cold-start). Reset on every channel change so the next channel shows its
    // own backdrop while it spins up.
    var firstFrameRendered by remember { mutableStateOf(false) }
    val consecutiveErrors = remember { androidx.compose.runtime.mutableIntStateOf(0) }
    // Whether the player is to play: the screen is kept on only then, so a
    // Zap paused - the app gone to the background and back (issue 28) - lets
    // the TV's screen saver start (issue 35).
    var playing by remember { mutableStateOf(player.playWhenReady) }
    DisposableEffect(Unit) {
        val listener = object : Player.Listener {
            // A card is watched only while its player is to play, loading
            // included; not paused, nor in the background (issue 34); the
            // screen is kept on only then (issue 35).
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                viewModel.onPlaying(playWhenReady)
                playing = playWhenReady
                // Pressed to play: a session that was let go is taken again.
                viewModel.reportPlayOf(player)
            }
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY) consecutiveErrors.intValue = 0
                if (playbackState == Player.STATE_ENDED) viewModel.onComplete()
            }
            override fun onRenderedFirstFrame() {
                // Decoder produced its first frame — drop the cold-start
                // backdrop so the live video shows through.
                firstFrameRendered = true
            }
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                // Refused for the play session: no dead channel.
                if (viewModel.refused(error)) return
                // Dead channel (e.g. master.m3u8 404 — no playable asset). Auto-skip
                // to the next, bounded so a run of unplayable items can't loop forever.
                if (consecutiveErrors.intValue < MAX_DEAD_CHANNELS_IN_A_ROW) {
                    consecutiveErrors.intValue += 1
                    overlayVisible = false
                    viewModel.zapNext()
                }
            }
        }
        player.addListener(listener)
        viewModel.onPlaying(player.playWhenReady)
        onDispose {
            player.removeListener(listener)
            // Released already where the title's player was built first.
            container.onePlayer.release(player)
        }
    }

    // The app going to the background while Zap is up (issue 28), as with a
    // title's player: its player pauses and is still paused when the person
    // comes back, and one built while the app is in the background does not
    // start. Zap keeps no place, so nothing is saved.
    PlayerInTheBackground(player = player)

    // The visit's play session ends as Zap is left - for the player, or by
    // the remote's Home - and is taken again as a card plays.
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
    // What the session's beats say of the card's player.
    LaunchedEffect(player) {
        while (true) {
            viewModel.reportPlayOf(player)
            kotlinx.coroutines.delay(1_000)
        }
    }
    // A session that refused a link loads the card again where it stands.
    val reloadsAtStart = remember { viewModel.reloads.value }
    LaunchedEffect(player) {
        // Back in a new visit the card's source may not be set yet: it is
        // prepared as it is.
        viewModel.reloads.collect { if (it > reloadsAtStart && player.mediaItemCount > 0) player.prepare() }
    }
    // Nothing plays while the dialog asks about the streams in the way.
    val elsewhere by viewModel.playingElsewhere.collectAsState()
    var playedBeforeAsking by remember { mutableStateOf(false) }
    LaunchedEffect(elsewhere != null) {
        if (elsewhere != null) {
            playedBeforeAsking = player.playWhenReady
            player.playWhenReady = false
        } else if (playedBeforeAsking) {
            playedBeforeAsking = false
            player.playWhenReady = true
        }
    }

    val active = state as? ZapUiState.Active

    // Swap the source + client-side random-seek whenever the channel changes.
    LaunchedEffect(active?.masterUrl) {
        val a = active ?: return@LaunchedEffect
        // New channel cold-starts — show its backdrop until the first frame
        // of THIS channel renders.
        firstFrameRendered = false
        // Read THROUGH the shared Zap cache the prefetcher warmed — when the
        // upcoming card's init + seek-window segments are already on disk this
        // starts instantly with no network round-trip; misses fall through to
        // the network and get cached for next time. Same per-device variant the
        // master URL's caps resolve to, so no quality is hardcoded.
        val src = HlsMediaSource.Factory(
            // Every address that is asked, with the visit's pass.
            ZapCache.dataSourceFactory(
                context,
                container.streamHttpClient,
                "chino-tv/0.1 (Android)",
                sign = viewModel::signed,
                ended = viewModel::onLinkRefused,
            ),
        ).setLoadErrorHandlingPolicy(SessionLoadErrorPolicy()).createMediaSource(
            MediaItem.Builder().setUri(a.masterUrl).setMimeType(MimeTypes.APPLICATION_M3U8).build(),
        )
        player.setMediaSource(src)
        if (a.seekSec > 0) player.seekTo(a.seekSec * 1000L) // start mid-scene (before prepare)
        player.volume = if (muted) 0f else 1f
        if (turned) {
            turned = false
            player.playWhenReady = true
        }
        player.prepare()
    }

    // Apply mute toggles live (LEFT) without restarting the current channel.
    LaunchedEffect(muted) { player.volume = if (muted) 0f else 1f }

    // Info overlay: shown on land + on UP, hidden on channel-change (DOWN),
    // and auto-faded after OVERLAY_LINGER_MS while visible. (declared above)
    LaunchedEffect(overlayVisible, active?.index) {
        if (overlayVisible) {
            kotlinx.coroutines.delay(OVERLAY_LINGER_MS)
            overlayVisible = false
        }
    }

    BackHandler { onHome() }

    // A stopped visit plays nothing on from what it has.
    LaunchedEffect(state is ZapUiState.Stopped) {
        if (state is ZapUiState.Stopped) player.stop()
    }
    elsewhere?.let { asking ->
        PlayingElsewhereDialog(
            elsewhere = asking,
            onStop = viewModel::stopOther,
            onCancel = {
                viewModel.leaveSession()
                onHome()
            },
        )
        return
    }
    (state as? ZapUiState.Stopped)?.let { stopped ->
        StreamStoppedScreen(by = stopped.by, name = stopped.name, onBack = onHome)
        return
    }

    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focusRequester.requestFocus() } }

    /** The person turns the channel with [zap]: where another comes, it plays. */
    fun turn(zap: () -> Unit) {
        val before = viewModel.state.value
        zap()
        if (viewModel.state.value != before) turned = true
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .focusRequester(focusRequester)
            .focusable()
            .onKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown || e.nativeKeyEvent.repeatCount != 0) return@onKeyEvent false
                when (e.nativeKeyEvent.keyCode) {
                    // Next channel — DPAD-down (doom-scroll) or CH+ on the TV remote.
                    android.view.KeyEvent.KEYCODE_DPAD_DOWN,
                    android.view.KeyEvent.KEYCODE_CHANNEL_UP -> {
                        overlayVisible = false
                        turn(viewModel::zapNext)
                        true
                    }
                    // Previous channel — CH- on the TV remote (history-backed).
                    android.view.KeyEvent.KEYCODE_CHANNEL_DOWN -> {
                        overlayVisible = false
                        turn(viewModel::zapPrev)
                        true
                    }
                    android.view.KeyEvent.KEYCODE_DPAD_UP -> {
                        overlayVisible = true
                        true
                    }
                    // Toggle sound — surf plays with audio by default.
                    android.view.KeyEvent.KEYCODE_DPAD_LEFT -> {
                        muted = !muted
                        true
                    }
                    // Save the current channel to the watchlist (web + mobile
                    // parity). RIGHT is otherwise unused on this surface, so
                    // it's the DPAD-reachable save without colliding with the
                    // channel-surf keys (DOWN/UP/CH±/LEFT/CENTER). Also surface
                    // the info overlay so the bookmark state is visible.
                    android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> {
                        overlayVisible = true
                        viewModel.onSaveToggle()
                        true
                    }
                    android.view.KeyEvent.KEYCODE_DPAD_CENTER,
                    android.view.KeyEvent.KEYCODE_ENTER -> {
                        active?.let { a ->
                            val posSec = (player.currentPosition / 1000L).toInt()
                            onExpand(a.item.id, viewModel.onExpand(posSec))
                        }
                        true
                    }
                    else -> false
                }
            },
    ) {
        when (state) {
            is ZapUiState.Loading -> ZapMessage(ZAP_LOADING)
            is ZapUiState.Empty -> ZapMessage("Nothing left to zap. Come back later.")
            // Said in Zap's place, above.
            is ZapUiState.Stopped -> Unit
            is ZapUiState.Active -> {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        PlayerView(ctx).apply {
                            useController = false
                            setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
                            this.player = player
                        }
                    },
                    update = { view -> view.keepScreenOn = playing },
                )
                // Cold-start backdrop: full-screen artwork layered OVER the
                // PlayerView (so the not-yet-rendered black surface is hidden)
                // until the decoder's first frame fires onRenderedFirstFrame.
                // Fades out so the cut to live video isn't jarring. Backdrop
                // first, poster as the error fallback (portrait items).
                val a = active!!
                AnimatedVisibility(
                    visible = !firstFrameRendered,
                    enter = fadeIn(),
                    exit = fadeOut(),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    AsyncImage(
                        model = a.backdropUrl,
                        fallback = null,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize().background(Color.Black),
                    )
                }
                // The channel's info inside the TV's safe area; its band
                // paints out to the screen's edges.
                SafeAreaOverlay {
                    AnimatedVisibility(
                        visible = overlayVisible,
                        enter = fadeIn(),
                        exit = fadeOut(),
                        modifier = Modifier.align(Alignment.BottomStart),
                    ) {
                        ChannelInfoOverlay(
                            item = a.item,
                            muted = muted,
                            saved = a.item.id in savedItems,
                        )
                    }
                }
            }
        }
    }
}

/** What the visit's next beat says of [player]: paused or playing, where it
 *  is, and the height it plays at. */
private fun ZapViewModel.reportPlayOf(player: ExoPlayer) = reportPlay(
    paused = !player.playWhenReady,
    positionSec = (player.currentPosition / 1000L).toInt(),
    height = player.videoFormat?.height?.takeIf { it > 0 },
)

@Composable
internal fun ChannelInfoOverlay(
    item: cloud.nalet.chino.tv.data.model.Item,
    muted: Boolean,
    saved: Boolean,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            // One solid surface under the whole block, out to the screen's
            // edges: no line of it on the picture, none see-through.
            .paintToScreenEdges(ChinoBg, top = false)
            .padding(top = 24.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text(
                    text = item.title,
                    color = ChinoFg,
                    fontSize = 40.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                SaveChip(saved = saved)
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                item.year?.let { Text(it.toString(), color = ChinoText, fontSize = 18.sp) }
                item.rating?.let {
                    Text("★ ${((it * 10).toInt() / 10.0)}", color = ChinoAccent, fontSize = 18.sp)
                }
                item.genres.take(3).takeIf { it.isNotEmpty() }?.let {
                    Text(it.joinToString(" · "), color = ChinoMuted, fontSize = 16.sp)
                }
            }
            item.overview?.takeIf { it.isNotBlank() }?.let {
                Text(
                    text = it,
                    color = ChinoText,
                    fontSize = 16.sp,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth(0.6f),
                )
            }
            // The keys and what they do: chrome, in the mono face beside the
            // chip - the words lowercase, the remote's keys and the
            // Watchlist by their names; a key and its action wrap as one.
            @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
            androidx.compose.foundation.layout.FlowRow(
                horizontalArrangement = Arrangement.spacedBy(20.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                zapKeyHints(muted).forEach { hint ->
                    Text(
                        text = hint,
                        color = ChinoMuted,
                        fontSize = 14.sp,
                        fontFamily = cloud.nalet.chino.tv.ui.theme.ChinoMonoFamily,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

/** What Zap says while its first title loads: what is happening, plainly. */
internal const val ZAP_LOADING = "Loading…"

/** Zap's key hints: each key by its name on the remote, then what it does. */
internal fun zapKeyHints(muted: Boolean): List<String> = listOf(
    "OK · watch from here",
    "▼ / CH+ next",
    "CH- back",
    "▲ info",
    "◀ ${if (muted) "unmute" else "mute"}",
    "▶ Watchlist",
)

/** Watchlist pill in the channel-info overlay: an outlined bookmark, or a dark
 *  one on blue when the title is in the Watchlist. DPAD-RIGHT toggles it (see
 *  the root key handler); this just reflects the current membership so the
 *  surf keys stay unblocked. Mirrors web/mobile's Zap save affordance. */
@Composable
private fun SaveChip(saved: Boolean) {
    Row(
        modifier = Modifier
            // The Watchlist's one look (docs/chino, title actions): a dark
            // bookmark on blue, else outlined on the plain surface - solid
            // either way, nothing over the picture is see-through.
            .background(
                color = if (saved) ChinoAccent else ChinoSurfaceHi,
                shape = RectangleShape,
            )
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(
            imageVector = if (saved) StateIcons.BookmarkFilled else Lucide.Bookmark,
            contentDescription = null,
            tint = if (saved) ChinoBg else ChinoText,
            modifier = Modifier.size(18.dp),
        )
        // Chrome, in the mono face; the Watchlist keeps its name's case.
        Text(
            text = if (saved) "in your Watchlist" else "add to Watchlist",
            style = androidx.tv.material3.MaterialTheme.typography.labelLarge.copy(fontFamily = cloud.nalet.chino.tv.ui.theme.ChinoMonoFamily),
            color = if (saved) ChinoBg else ChinoText,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

@Composable
private fun ZapMessage(text: String) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(text = text, color = ChinoFg, fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
    }
}
