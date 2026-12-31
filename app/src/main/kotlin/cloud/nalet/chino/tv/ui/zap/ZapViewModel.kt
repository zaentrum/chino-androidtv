package cloud.nalet.chino.tv.ui.zap

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import cloud.nalet.chino.tv.data.AppContainer
import cloud.nalet.chino.tv.data.CodecCaps
import cloud.nalet.chino.tv.data.UserFlagsRepository
import androidx.media3.common.PlaybackException
import androidx.media3.datasource.HttpDataSource
import cloud.nalet.chino.tv.ui.player.signsAnew
import cloud.nalet.chino.tv.data.api.ChinoApi
import cloud.nalet.chino.tv.data.api.OpenedFor
import cloud.nalet.chino.tv.data.api.RequestAccount
import cloud.nalet.chino.tv.data.api.loadFailureOf
import cloud.nalet.chino.tv.data.auth.StreamTokenManager
import cloud.nalet.chino.tv.data.model.Item
import cloud.nalet.chino.tv.data.play.PlayReport
import cloud.nalet.chino.tv.data.play.PlaySession
import cloud.nalet.chino.tv.data.play.PlaySessions
import cloud.nalet.chino.tv.data.play.SessionState
import cloud.nalet.chino.tv.data.telemetry.Telemetry
import cloud.nalet.chino.tv.ui.player.PlayingElsewhere
import cloud.nalet.chino.tv.ui.player.SESSION_ENDED
import cloud.nalet.chino.tv.ui.player.SESSION_RELOAD_GAP_MS
import cloud.nalet.chino.tv.ui.player.sessionRefusalOf
import cloud.nalet.chino.tv.ui.player.sign
import cloud.nalet.chino.tv.ui.player.withPass
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.random.Random

/** One card in the channel-surf history. randomRatio is rolled once per card
 *  so revisiting (zap-prev) keeps the same scene; features fill in once the
 *  detail fetch resolves (genres/cast are detail-only). */
class ZapEntry(
    val item: Item,
    val randomRatio: Double,
    val seekSec: Int,
    val source: MidpointSource,
) {
    var features: ZapFeatures = ZapFeatures(type = item.kind)
}

sealed interface ZapUiState {
    data object Loading : ZapUiState
    data object Empty : ZapUiState

    /** The visit's play session was stopped, [by] "admin" (whose [name], where
     *  the server says it) or "self", another device of the account. */
    data class Stopped(val by: String, val name: String?) : ZapUiState
    data class Active(
        val item: Item,
        val masterUrl: String,
        /** Item backdrop URL (poster fallback baked in by chino-stream when no
         *  backdrop exists) — shown full-screen UNDER the PlayerView while the
         *  channel cold-starts, hidden on the player's first rendered frame.
         *  Mirrors web's ZapCard cold-start artwork. */
        val backdropUrl: String,
        /** Poster fallback for the artwork layer (portrait items / when the
         *  backdrop 404s). */
        val posterUrl: String,
        val seekSec: Int,
        val index: Int,
    ) : ZapUiState
}

/**
 * Orchestrates the Zap channel-surf feed for TV. Owns the feed (ZapFeed), the
 * preference vector (ZapPreferences), and the zap_* telemetry funnel; the
 * ZapScreen owns the single reused ExoPlayer and just consumes
 * [state].masterUrl/seekSec. Surfing must NOT touch progress / watched /
 * continue-watching (so this does NOT reuse PlayerViewModel) — only an OK
 * "Watch from here" expand promotes a channel into the real player.
 */
class ZapViewModel(
    private val api: ChinoApi,
    private val streamTokens: StreamTokenManager,
    private val telemetry: Telemetry,
    private val baseUrl: String,
    private val random: Random = Random.Default,
    // Client-side segment prefetcher. Nullable so tests (and any
    // context-less construction) can omit it without a fake.
    private val prefetcher: ZapPrefetcher? = null,
    // Shared watchlist/likes cache so a Zap save shows up on Detail + the
    // watchlist surface. Nullable so context-less construction (tests) can
    // omit it; the save control is hidden when absent.
    private val userFlags: UserFlagsRepository? = null,
    // The clock dwell is measured by: the wall clock, a test's own.
    private val now: () -> Long = System::currentTimeMillis,
    // The app's play sessions: a visit to Zap is one (the specification's "A
    // play session"). None in a test that brings none.
    private val sessions: PlaySessions? = null,
    // The account the visit is for.
    private val account: suspend () -> RequestAccount? = { null },
) : ViewModel() {
    private val prefs = ZapPreferences()
    private val feed = ZapFeed(
        api = api,
        // Pool-level exploit ranking is type-only (list items lack genres/cast).
        scoreItem = { item -> prefs.score(ZapFeatures(type = item.kind)) },
        random = random,
    )

    private val _state = MutableStateFlow<ZapUiState>(ZapUiState.Loading)
    val state: StateFlow<ZapUiState> = _state.asStateFlow()

    /** Item ids in the Watchlist — what RIGHT toggles, and the channel-info
     *  chip's bookmark. Empty flow when no userFlags cache is wired (tests /
     *  context-less construction). */
    val savedItems: StateFlow<Set<String>> =
        userFlags?.watchlist ?: MutableStateFlow(emptySet<String>()).asStateFlow()

    private val history = ArrayList<ZapEntry>()
    private var cursor = -1
    private var token: String = ""
    // How long the current card's player has played with the app in front
    // (dwell measurement).
    private val dwell = Dwell(now)
    // Seek ratio pre-rolled per queued id so the window the prefetcher warms
    // matches the scene pushAndShow will land on. Consumed (and removed) when
    // the card is actually shown; defaults to a fresh roll if absent.
    private val preRolledRatios = HashMap<String, Double>()
    // Server-prewarm dedup — an id is POSTed at most once per session (mirrors
    // mobile's `prewarmed` set / web's prewarmedRef).
    private val prewarmed = HashSet<String>()

    /** The visit's play session; read on the player's threads too. */
    @Volatile
    private var play: PlaySession? = null
    private var playWatch: Job? = null

    /** Cards the account may not see: passed over. */
    private val unseen = HashSet<String>()

    private val _playingElsewhere = MutableStateFlow<PlayingElsewhere?>(null)

    /** The streams in the way, while the dialog asks about them. */
    val playingElsewhere: StateFlow<PlayingElsewhere?> = _playingElsewhere.asStateFlow()

    private val _reloads = MutableStateFlow(0)

    /** Counts up where the screen prepares its player again. */
    val reloads: StateFlow<Int> = _reloads.asStateFlow()

    /** Zap was left and not shown again. */
    private var away = false

    /** When ([now]) the player was last prepared again for the session's sake,
     *  and the asking about a refused link that runs now. */
    private var reloadedAt: Long? = null
    private var refusal: Job? = null

    /** When ([now]) the visit's pass was last refused and renewed. */
    private var renewedAt: Long? = null

    init {
        // What is fetched ahead is asked with the visit's pass.
        prefetcher?.sign = ::signedAhead
        telemetry.event("zap_session_start", extra = mapOf("source" to "rail"))
        // Warm the watchlist cache so the save control reflects existing
        // membership the moment a channel lands (non-gating, off the IO scope).
        userFlags?.let { flags -> viewModelScope.launch { runCatching { flags.warm() } } }
        load()
    }

    private fun load() {
        viewModelScope.launch {
            token = withContext(Dispatchers.IO) { runCatching { streamTokens.valid() }.getOrDefault("") }
            withContext(Dispatchers.IO) { feed.load() }
            if (feed.empty && feed.queue.isEmpty()) {
                _state.value = ZapUiState.Empty
                return@launch
            }
            if (openVisit()) advanceToNext()
        }
    }

    /**
     * The visit's play session, opened with its first card, before any card
     * is shown: whether cards may be shown. It waits while streams are in the
     * way; a card the account may not see is passed over.
     */
    private suspend fun openVisit(): Boolean {
        if (sessions == null) return true
        repeat(MAX_UNSEEN) {
            val first = firstCard() ?: return true
            val session = visit(first.id) ?: return true
            when (val settled = session.settled()) {
                SessionState.Missing -> {
                    unseen += first.id
                    feed.markShown(first.id)
                }
                is SessionState.Stopped, SessionState.Closed -> {
                    onSession(settled)
                    return false
                }
                else -> return true
            }
        }
        _state.value = ZapUiState.Empty
        return false
    }

    /** The first card of the visit: the top-ranked one, else the queue's. */
    private fun firstCard(): Item? = feed.topCandidate()?.takeIf { it.id !in unseen } ?: feed.queue.firstOrNull()

    /** The visit's session, told of the card [itemId]; opened where there is
     *  none. */
    private fun visit(itemId: String): PlaySession? {
        val sessions = sessions ?: return null
        play?.takeIf { it.state.value != SessionState.Closed && it.state.value != SessionState.Missing }?.let {
            it.show(itemId)
            return it
        }
        val session = sessions.zap(itemId, hidden = away, account)
        play = session
        playWatch?.cancel()
        playWatch = viewModelScope.launch { session.state.collect(::onSession) }
        return session
    }

    /** What the screen shows of where the visit's session stands. */
    private fun onSession(state: SessionState) {
        when (state) {
            is SessionState.Busy -> _playingElsewhere.value = PlayingElsewhere(state.maxStreams, state.sessions)
            is SessionState.Stopped -> {
                _playingElsewhere.value = null
                prefetcher?.cancelAll()
                _state.value = ZapUiState.Stopped(state.by, state.name)
            }
            SessionState.Missing -> {
                _playingElsewhere.value = null
                // The card up may not be seen: on to the next.
                currentEntry()?.takeIf { _state.value is ZapUiState.Active }?.let {
                    unseen += it.item.id
                    zapNext()
                }
            }
            is SessionState.Open, SessionState.None, SessionState.Closed -> _playingElsewhere.value = null
            // Zap's are never moved.
            SessionState.Opening, SessionState.Parked, SessionState.Moved -> Unit
        }
    }

    /** **stop** on one of the streams in the way. */
    fun stopOther(id: String) {
        val session = play ?: return
        val shown = _playingElsewhere.value ?: return
        if (shown.stopping != null) return
        _playingElsewhere.value = shown.copy(stopping = id, failure = null)
        viewModelScope.launch {
            val failure = runCatching { session.stopOther(id) }.exceptionOrNull()
            if (failure is CancellationException) throw failure
            _playingElsewhere.update { it?.copy(stopping = null, failure = failure?.let(::loadFailureOf)) }
        }
    }

    /** Zap is left - the player or another screen over it, or the app in the
     *  background: no stream is held meanwhile, nothing is fetched ahead. */
    fun onLeft() {
        away = true
        play?.park()
        prefetcher?.cancelAll()
    }

    /** Zap is shown again. A card's player takes its place as it plays
     *  ([reportPlay]); a visit still opening, or at the limit's dialog, takes
     *  it now: nothing plays under either. */
    fun onShown() {
        away = false
        // A visit closed while Zap is still here - another opening of this
        // app's took its place - stays closed: a new one is opened, and the
        // card's player loads again in it.
        val card = currentEntry()
        if (card != null && play?.state?.value == SessionState.Closed) {
            visit(card.item.id)
            _reloads.value += 1
        }
        if (_state.value is ZapUiState.Loading || _playingElsewhere.value != null) play?.resume()
    }

    /** The person cancels: the session ends. */
    fun leaveSession() {
        play?.close()
    }

    /** What the card's player does, for the session's beats. */
    fun reportPlay(paused: Boolean, positionSec: Int, height: Int?) {
        if (away || _state.value !is ZapUiState.Active) return
        play?.report(PlayReport(paused = paused, positionSec = positionSec, height = height))
    }

    /** Whether [error] is the play session's to answer, and no dead card. */
    fun refused(error: PlaybackException): Boolean {
        if (sessionRefusalOf(error) == SESSION_ENDED) {
            onLinkRefused()
            return true
        }
        return passRefused(error)
    }

    /** A 401 on the visit's pass: another session is opened and the card
     *  loads in it - once; refused again, it is a card that does not play. */
    private fun passRefused(error: PlaybackException): Boolean {
        val status = (error.cause as? HttpDataSource.InvalidResponseCodeException)?.responseCode
        val session = play ?: return false
        if (status != 401 || session.pass() == null || !signsAnew(renewedAt?.let { now() - it })) return false
        renewedAt = now()
        viewModelScope.launch {
            val state = session.renew()
            if (state is SessionState.Open || state == SessionState.None) _reloads.value += 1
        }
        return true
    }

    /** A link of the player's was refused as its session's end: asks the
     *  session, and prepares the player again where it may play - at once,
     *  and then no sooner than [SESSION_RELOAD_GAP_MS] after that. */
    fun onLinkRefused() {
        viewModelScope.launch {
            val session = play ?: return@launch
            if (refusal?.isActive == true) return@launch
            refusal = viewModelScope.launch {
                val state = session.check()
                if (state !is SessionState.Open && state != SessionState.None) return@launch
                reloadedAt?.let { delay((SESSION_RELOAD_GAP_MS - (now() - it)).coerceAtLeast(0L)) }
                reloadedAt = now()
                _reloads.value += 1
            }
        }
    }

    /** [url] as the card's player is to ask it now: with the visit's pass.
     *  Blocking while the session is not there to ask with. */
    fun signed(url: String): String {
        val session = play ?: return url
        val asked = session.sign(url, ::accountToken)
        return when (session.state.value) {
            SessionState.None, SessionState.Closed -> withAccountToken(url)
            else -> asked
        }
    }

    /** [url] as it is fetched ahead: null where nothing is to be fetched just
     *  now, no session being there to ask with. */
    fun signedAhead(url: String): String? {
        val session = play ?: return url
        return when (val state = session.state.value) {
            is SessionState.Open -> withPass(url, state.pass)
            SessionState.None, SessionState.Closed -> withAccountToken(url)
            else -> null
        }
    }

    /** [url] where the visit has no open session: with the account's own
     *  token, whatever its `stream=` says. A playlist kept on disk names the
     *  pass of the visit that fetched it, which holds no more. */
    private fun withAccountToken(url: String): String =
        accountToken().takeIf { it.isNotEmpty() }?.let { withPass(url, it) } ?: url

    /** Blocking, as a new one may have to be asked for. */
    private fun accountToken(): String =
        runCatching(streamTokens::valid).getOrNull()?.takeIf { it.isNotEmpty() } ?: token

    /** D-pad DOWN — next channel. */
    fun zapNext() {
        if (_state.value !is ZapUiState.Active) return
        reportDwell()
        if (cursor < history.size - 1) {
            cursor += 1
            emitActive()
            prefetchUpcoming() // keep warming ahead even when replaying history
        } else {
            advanceToNext()
        }
    }

    /** D-pad UP — previous channel (replays a visited card, same scene). */
    fun zapPrev() {
        if (_state.value !is ZapUiState.Active || cursor <= 0) return
        reportDwell()
        cursor -= 1
        emitActive()
    }

    /** CENTER/expand → hand off to the full player. Returns the absolute
     *  resume position to pass as ?resume= (the playhead the teaser reached,
     *  or the scene start if it never advanced). */
    fun onExpand(currentPositionSec: Int): Int {
        val entry = currentEntry() ?: return 0
        prefs.update(entry.features, ZapPreferences.EXPAND)
        telemetry.event("zap_expand", itemId = entry.item.id, extra = baseExtra(entry))
        // Zap is left before the title's player opens its own session, which
        // takes this one's place: the card behind asks nothing of it then.
        onLeft()
        return if (currentPositionSec > 0) currentPositionSec else entry.seekSec
    }

    /** Toggle the currently-zapped item's membership in the DEFAULT watchlist.
     *  Mirrors chino-mobile's ZapScreenModel.onSaveToggle / web's onSaveToggle:
     *  a save bumps the preference vector by the SAVE strength and writes
     *  through to the watchlist (so it shows up on Detail), telemetry fires for
     *  both directions. Optimism + server reconciliation are handled inside
     *  [UserFlagsRepository.setWatchlist]; the Watchlist flow drives the icon.
     *  No-op without a userFlags cache. */
    fun onSaveToggle() {
        val flags = userFlags ?: return
        val entry = currentEntry() ?: return
        val id = entry.item.id
        val nowSaved = id !in flags.watchlist.value
        if (nowSaved) prefs.update(entry.features, ZapPreferences.SAVE)
        flags.setWatchlist(id, nowSaved)
        telemetry.event(
            "zap_save",
            itemId = id,
            extra = baseExtra(entry) + ("saved" to nowSaved.toString()),
        )
    }

    /** The teaser played to the natural end of source. */
    fun onComplete() {
        val entry = currentEntry() ?: return
        prefs.update(entry.features, ZapPreferences.COMPLETE)
        telemetry.event("zap_complete", itemId = entry.item.id, extra = baseExtra(entry))
    }

    private fun advanceToNext() {
        // DETERMINISTIC card[0]: the very first card shown is the top-ranked
        // packaged candidate (no shuffle/epsilon), seeded at the fixed seek
        // ratio — IDENTICAL to what AppContainer.warmFirstZapCard prefetched, so
        // the app-start-warmed init + seek-window segments are the bytes this
        // first card plays. Cards index >= 1 keep the random sampling below.
        if (history.isEmpty()) {
            val top = feed.topCandidate()?.takeIf { it.id !in unseen }
            if (top != null) {
                pushAndShow(top, deterministic = true)
                feed.refill()
                return
            }
        }
        val next = feed.queue.firstOrNull()
        if (next == null) {
            feed.refill()
            val refilled = feed.queue.firstOrNull()
            if (refilled == null) {
                if (history.isEmpty()) _state.value = ZapUiState.Empty
                return
            }
            pushAndShow(refilled)
            return
        }
        pushAndShow(next)
        // Keep the queue topped up for the next zap.
        feed.refill()
    }

    /** Promote [item] to the active card. [deterministic] pins card[0] to the
     *  fixed first-card seek ratio (matching the app-start warm); otherwise the
     *  per-card random ratio is used. */
    private fun pushAndShow(item: Item, deterministic: Boolean = false) {
        feed.markShown(item.id)
        // For card[0] use the deterministic fixed ratio (no random roll, no
        // preRolled consume); otherwise reuse the ratio the prefetcher rolled for
        // this id (so the warmed window == the scene we land on), or roll fresh.
        val ratio = if (deterministic) {
            DETERMINISTIC_FIRST_CARD_RATIO
        } else {
            preRolledRatios.remove(item.id) ?: random.nextDouble()
        }
        val mid = pickZapMidpoint(item.durationMs, emptyList(), ratio)
        val entry = ZapEntry(item, ratio, mid.seekSec, mid.source)
        history.add(entry)
        cursor = history.size - 1
        emitActive()
        resolveFeatures(entry)
        // On each card settle, warm further ahead.
        prefetchUpcoming()
    }

    private fun emitActive() {
        val entry = currentEntry() ?: return
        // The visit's next beat names this card.
        visit(entry.item.id)
        dwell.start()
        _state.value = ZapUiState.Active(
            item = entry.item,
            masterUrl = buildMasterUrl(entry.item.id),
            backdropUrl = buildArtworkUrl(entry.item.id, "backdrop"),
            posterUrl = buildArtworkUrl(entry.item.id, "poster"),
            seekSec = entry.seekSec,
            index = cursor,
        )
        telemetry.event(
            "zap_impression",
            itemId = entry.item.id,
            extra = baseExtra(entry) + ("seek_source" to entry.source.name.lowercase()),
        )
    }

    /** Fetch detail for genres/cast so dwell/expand signals learn the full
     *  feature vector (non-gating — playback already started on the percent
     *  midpoint). */
    private fun resolveFeatures(entry: ZapEntry) {
        viewModelScope.launch {
            val detail = withContext(Dispatchers.IO) { runCatching { api.getItem(entry.item.id) }.getOrNull() } ?: return@launch
            val castNames = detail.cast
                .filter { it.role == null || it.role.equals("actor", ignoreCase = true) }
                .map { it.name }
            entry.features = ZapFeatures(type = detail.kind ?: entry.item.kind, genres = detail.genres, castNames = castNames)
        }
    }

    /** The card's player is to play - playing, or loading what it is to
     *  play - or is paused: by the person, or as the app went to the
     *  background (issue 28). Only the time it is to play counts as watching
     *  the card (issue 34); a card skipped while it loaded was looked at. */
    fun onPlaying(playing: Boolean) = dwell.playing(playing)

    /** Classify how long the outgoing card was watched and learn from it. */
    private fun reportDwell() {
        val entry = currentEntry() ?: return
        val dwellMs = dwell.take() ?: return
        if (dwellMs < ZapPreferences.DWELL_NOISE_FLOOR_MS) return
        val (kind, strength) = when {
            dwellMs < ZapPreferences.FAST_SKIP_MS -> "zap_skip_fast" to ZapPreferences.SKIP_FAST
            dwellMs < ZapPreferences.DWELL_MS -> "zap_skip" to ZapPreferences.SKIP_NORMAL
            else -> "zap_dwell" to ZapPreferences.DWELL_LONG
        }
        prefs.update(entry.features, strength)
        telemetry.event(kind, itemId = entry.item.id, extra = baseExtra(entry) + ("dwell_ms" to dwellMs.toString()))
    }

    /** Build prefetch targets for the next not-yet-shown queued cards and hand
     *  them to the client prefetcher. Pre-rolls (and remembers) each card's seek
     *  ratio so the warmed segment window is the exact mid-scene the card will
     *  play. No-op when no prefetcher is wired (tests). The prefetcher dedups by
     *  id and caps how far ahead it actually warms. */
    private fun prefetchUpcoming() {
        if (token.isEmpty()) return
        val targets = feed.queue.take(PREFETCH_QUEUE_LOOKAHEAD).map { item ->
            val ratio = preRolledRatios.getOrPut(item.id) { random.nextDouble() }
            val seekSec = pickZapMidpoint(item.durationMs, emptyList(), ratio).seekSec
            ZapPrefetchTarget(itemId = item.id, masterUrl = buildMasterUrl(item.id), seekSec = seekSec)
        }
        // CLIENT-side warm: download the upcoming cards' init + seek-window
        // segments into the shared on-disk cache (no-op without a prefetcher).
        if (targets.isNotEmpty()) prefetcher?.prefetch(targets)
        // SERVER-side warm: tell chino-stream to warm the next card's transcode
        // pipeline so its first mid-scene segment is on disk before the user
        // surfs to it. Mirrors chino-mobile's ZapScreenModel.prewarmNext —
        // fire-and-forget, deduped per session, best-effort. We warm only the
        // SINGLE next card (targets[0]); the prefetcher's window math + the
        // server warm-only pool keep the rest cheap.
        targets.firstOrNull()?.let { prewarmNext(it) }
    }

    /** Fire-and-forget POST /v1/items/{id}/play/prewarm for the next upcoming
     *  Zap card so chino-stream warms the segment the teaser will start on.
     *  Deduped per session; the `t` seek hint + caps/q match the card's master
     *  URL so the right rung + mid-scene window is primed (mirrors mobile). */
    private fun prewarmNext(target: ZapPrefetchTarget) {
        val pass = play?.pass()
        // A session that was open is not just now: nothing is asked without one.
        if (pass == null && play?.hadSession == true) return
        if (!prewarmed.add(target.itemId)) return
        val caps = CodecCaps.zapQuery.ifEmpty { null }
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                runCatching {
                    api.prewarm(target.itemId, caps = caps, quality = TEASER_QUALITY, seekSec = target.seekSec, stream = pass)
                }
            }
        }
    }

    private fun currentEntry(): ZapEntry? = history.getOrNull(cursor)

    private fun baseExtra(entry: ZapEntry): Map<String, String> = buildMap {
        entry.features.type?.let { put("type", it) }
        if (entry.features.genres.isNotEmpty()) put("genres", entry.features.genres.joinToString(","))
    }

    /** Artwork URL for the cold-start layer — same `?stream=` token the master
     *  carries (no bearer needed; the HMAC token authorises image GETs too). */
    private fun buildArtworkUrl(id: String, kind: String): String =
        "$baseUrl/v1/items/$id/$kind?stream=$token"

    /** A card's master: with Zap's stereo caps, so chino-stream serves no 5.1
     *  tracks for it (CodecCaps.zapQuery). */
    private fun buildMasterUrl(id: String): String {
        val caps = CodecCaps.zapQuery
        return buildString {
            append("$baseUrl/v1/items/$id/play/master.m3u8?stream=$token")
            if (caps.isNotEmpty()) append("&caps=$caps")
            append("&q=$TEASER_QUALITY")
        }
    }

    override fun onCleared() {
        // Final dwell + session close so the funnel is complete.
        reportDwell()
        // Leaving Zap → stop downloading upcoming segments (the already-cached
        // bytes survive for a future session; only in-flight work is cancelled).
        prefetcher?.cancelAll()
        prefetcher?.sign = { it }
        play?.close()
        telemetry.event("zap_session_end")
    }

    companion object {
        private const val TEASER_QUALITY = "medium"

        /** How many cards in a row the account may not see before Zap has
         *  nothing to show. */
        private const val MAX_UNSEEN = 3

        /** How many upcoming queued cards to consider for prefetch each trigger.
         *  The prefetcher itself caps how many it actually warms (MAX_AHEAD) and
         *  dedups, so a generous lookahead here is cheap. */
        private const val PREFETCH_QUEUE_LOOKAHEAD = 4

        fun factory(container: AppContainer) = viewModelFactory {
            initializer {
                ZapViewModel(
                    api = container.chinoApi,
                    streamTokens = container.streamTokenManager,
                    telemetry = container.telemetry,
                    baseUrl = container.baseUrl,
                    prefetcher = container.zapPrefetcher,
                    userFlags = container.userFlags,
                    sessions = container.playSessions,
                    account = OpenedFor(container.appScope) {
                        container.accountStore.snapshotBlocking().activeAccount?.id
                    }::account,
                )
            }
        }
    }
}

/**
 * How long a card was watched: the time its player was to play - playing, or
 * loading - from when the card became the one up ([start]) until it is
 * [take]n; not the time it waited paused, or with the app in the background
 * ([playing]).
 */
internal class Dwell(private val now: () -> Long) {
    private var up = false
    private var on = false
    private var counted = 0L
    // Since when the card up counts; null while it doesn't.
    private var since: Long? = null

    /** A card is up: nothing counted for it yet; it counts from now where
     *  the player is to play. */
    fun start() {
        up = true
        counted = 0L
        since = if (on) now() else null
    }

    /** The player is to play, or is paused. */
    fun playing(on: Boolean) {
        this.on = on
        if (!up) return
        val at = now()
        if (on) {
            if (since == null) since = at
        } else {
            since?.let { counted += at - it }
            since = null
        }
    }

    /** How long the card up counted, in ms; null where no card is up. The
     *  card is done with: nothing more counts for it. */
    fun take(): Long? {
        if (!up) return null
        since?.let { counted += now() - it }
        since = null
        up = false
        return counted
    }
}
