package cloud.nalet.chino.tv.ui.detail

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import cloud.nalet.chino.tv.data.AppContainer
import cloud.nalet.chino.tv.data.PlayCaps
import cloud.nalet.chino.tv.data.ProgressSaves
import cloud.nalet.chino.tv.data.ServerFeatures
import cloud.nalet.chino.tv.data.UserFlagsRepository
import cloud.nalet.chino.tv.data.WrongKey
import cloud.nalet.chino.tv.data.WrongShown
import cloud.nalet.chino.tv.data.WrongTitles
import cloud.nalet.chino.tv.data.askForViewingMonths
import cloud.nalet.chino.tv.data.model.WrongSaid
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import cloud.nalet.chino.tv.data.api.RequestAccount
import cloud.nalet.chino.tv.data.api.ChinoApi
import cloud.nalet.chino.tv.data.api.ContinueWatchingItem
import cloud.nalet.chino.tv.data.api.NextEpisodeResponse
import cloud.nalet.chino.tv.data.api.Season
import cloud.nalet.chino.tv.data.api.TitleViewings
import cloud.nalet.chino.tv.data.auth.StreamTokenManager
import cloud.nalet.chino.tv.data.telemetry.Telemetry
import cloud.nalet.chino.tv.data.model.Item
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Calendar
import java.util.TimeZone
import cloud.nalet.chino.tv.data.api.LoadFailure
import cloud.nalet.chino.tv.data.api.WatchedOnBody
import cloud.nalet.chino.tv.data.api.loadFailureOf

/** In-progress playback state for one episode row, extracted from the
 *  continue-watching feed. Only built for entries that are genuinely
 *  mid-watch (>30s in, not finished, not a substituted up-next row).
 *  durationSec can be 0 (unknown) — the episode row then falls back to the
 *  catalogue runtime (durationMs/1000) for the bar + remaining label. */
data class EpisodeResume(val positionSec: Int, val durationSec: Int)

sealed interface DetailUiState {
    data object Loading : DetailUiState
    data class Ready(
        val item: Item,
        val resumeSec: Int,
        val baseUrl: String,
        val streamToken: String,
        val seasons: List<Season>,
        /** episode id → in-progress position for the series episode rows —
         *  drives the thumbnail progress bar + "Resume · Xm left" hint.
         *  Best-effort (empty on fetch failure) and empty for movies. */
        val episodeResume: Map<String, EpisodeResume> = emptyMap(),
        /** "More like this" recommendations; empty when none scored. */
        val similar: List<Item> = emptyList(),
        /** When this detail was opened on an EPISODE id, we transparently load
         *  the parent SERIES here and set this to the originating episode id so
         *  DetailScreen expands its season and lands DPAD focus on that row —
         *  instead of a standalone episode page (chino-web parity). Null for a
         *  plain series / movie / person entry. */
        val focusEpisodeId: String? = null,
        /** What Play starts on a series, the episode its first button names:
         *  opened as a series, the episode the viewer is in the middle of,
         *  else the next one; opened on one of its episodes - a
         *  continue-watching card's - that episode, from its own position
         *  ([entryTarget]), until the viewer plays on. Null for movies and
         *  when no episode could be found (see SeriesPlay.kt). */
        val seriesPlay: SeriesPlayTarget? = null,
    ) : DetailUiState
    /** What failed, for the error screen: what it says, and the reason. */
    data class Error(val failure: LoadFailure) : DetailUiState
}

class DetailViewModel(
    private val api: ChinoApi,
    private val streamTokens: StreamTokenManager,
    private val userFlags: UserFlagsRepository,
    private val telemetry: Telemetry,
    private val baseUrl: String,
    val itemId: String,
    /** The caps a play sends, as the audio output is routed now: the
     *  pre-warm asks with the player's. */
    private val playCaps: () -> PlayCaps,
    /** The player's progress saves on their way: back from the player the
     *  page reads the position once they are answered. */
    private val progressSaves: ProgressSaves = ProgressSaves(),
    /** Who is active as the screen opens: the account what a person does on
     *  it goes out under ([RequestAccount]). Blocking, so it is read off the
     *  main thread. */
    openedFor: () -> String?,
    /** The TV's time zone: a day chosen for a mark is the day there, and
     *  the server records the viewing at noon of it (16.C30). */
    private val zone: String = TimeZone.getDefault().id,
    /** Now, for the day "today" is. */
    private val now: () -> Long = System::currentTimeMillis,
    /** What the server offers: whether it keeps dated viewings. */
    private val features: ServerFeatures = ServerFeatures(
        kept = null,
        keep = {},
        probeViewings = { api.askForViewingMonths() },
    ) { api.serverConfig().features },
    /** What each account said of a title being the wrong one (6.C31): the
     *  app's, so that it outlives the page. */
    private val wrongTitles: WrongTitles = WrongTitles(api, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)),
    /** How often the active account has changed so far, read without the
     *  account store. */
    private val activeChanges: () -> Long = { 0L },
) : ViewModel() {

    /** The server takes a person's word that a title is the wrong one, as far
     *  as is known: only then does the page have the menu. */
    private val _wrongOffered = MutableStateFlow(features.wrongTitleNow())
    val wrongOffered: StateFlow<Boolean> = _wrongOffered.asStateFlow()

    /** The account the page was opened for, once known: whose word the menu
     *  shows and sends. */
    private val _account = MutableStateFlow<String?>(null)
    val account: StateFlow<String?> = _account.asStateFlow()

    /** What every account said of each title; the page shows [account]'s. */
    val wrongShown: StateFlow<Map<WrongKey, WrongShown>> = wrongTitles.shown

    /** [activeChanges] as the page was opened. */
    private val openedAt = activeChanges()

    private suspend fun askWrongOffered() {
        _wrongOffered.value = features.wrongTitle()
    }

    /**
     * [read], with what it says of the person's word ([said], by title id)
     * taken for the page's account - only where no account was chosen since
     * the page opened: after one was, the read went out with another's bearer.
     * The read is not held back until the account is known: the page shows no
     * later for it.
     */
    private suspend fun <T> reading(read: suspend () -> T, said: (T) -> List<Pair<String, WrongSaid>>): T {
        val askedAt = wrongTitles.mark()
        val answer = read()
        if (activeChanges() == openedAt) {
            viewModelScope.launch {
                val id = writesUnder.account()?.accountId ?: return@launch
                said(answer).forEach { (title, word) -> wrongTitles.read(id, title, word, askedAt) }
            }
        }
        return answer
    }

    private suspend fun readItem(id: String): Item = reading({ api.getItem(id) }) { listOf(it.id to it.wrong) }

    private suspend fun readSeasons(seriesId: String): List<Season> =
        reading({ api.seriesEpisodes(seriesId).seasons }) { seasons ->
            seasons.flatMap { season -> season.episodes.map { it.id to it.wrong } }
        }

    /** The menu's item pressed for title [id], under the page's account. */
    fun pressWrong(id: String) {
        viewModelScope.launch {
            val under = writesUnder.account() ?: return@launch
            wrongTitles.press(under, id)
        }
    }

    /** The server keeps dated viewings, as far as is known
     *  ([ServerFeatures.datedViewings]): only then does a mark ask for its
     *  day and is "mark again" offered. */
    private val _datedViewings = MutableStateFlow(features.datedViewingsNow())
    val datedViewings: StateFlow<Boolean> = _datedViewings.asStateFlow()

    private suspend fun askDatedViewings() {
        try {
            _datedViewings.value = features.datedViewings()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Not known: asked again as the page is next shown.
        }
    }

    /** The account the screen was opened for, read once off the main thread:
     *  a watched mark set here goes out under it, with its bearer, also where
     *  it is sent after another account was chosen (change P.C16 of the
     *  specification); where it could not be read then, the account active
     *  as the mark is made. */
    private val writesUnder = cloud.nalet.chino.tv.data.api.OpenedFor(viewModelScope, openedFor)
    private val _state = MutableStateFlow<DetailUiState>(DetailUiState.Loading)
    val state: StateFlow<DetailUiState> = _state.asStateFlow()

    /** Item ids in the Watchlist - what add to list's bookmark shows. */
    val watchlist: StateFlow<Set<String>> = userFlags.watchlist
    /** item id → list ids containing it — drives the add-to-list checkmarks. */
    val memberships: StateFlow<Map<String, Set<String>>> = userFlags.memberships
    /** The user's named lists (default first) for the add-to-list picker. */
    val lists: StateFlow<List<cloud.nalet.chino.tv.data.api.Watchlist>> = userFlags.lists
    val likes: StateFlow<Set<String>> = userFlags.likes

    /** How often the rendered title and its episodes were watched, as the
     *  server counts it (6.C27); null while nothing says so. */
    private val _viewings = MutableStateFlow<TitleViewings?>(null)
    val viewings: StateFlow<TitleViewings?> = _viewings.asStateFlow()

    /** The newest [readViewings]: an older one's late answer is left out. */
    private var viewingsRead = 0

    /** One request for the page of title [id]. Where it fails - a server
     *  without it answers 404 - the page keeps what it shows: at first,
     *  nothing, and no error. */
    private suspend fun readViewings(id: String) {
        val read = ++viewingsRead
        val answer = try {
            api.itemViewings(id, zone)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return
        }
        if (read == viewingsRead) _viewings.value = answer
    }

    /** The title's watched mark as the server last had it: what a write that
     *  fails goes back to, whatever was pressed since. */
    private var confirmedWatched: String? = null

    /** The title's mark writes not yet answered; the page takes the confirmed
     *  mark once the last one is. */
    private var titleWrites = 0

    /** An episode row with mark writes not yet answered: its mark as the
     *  server last had it, which the row goes back to once they are. */
    private class RowWrites(var confirmed: String?) {
        var pending = 0
    }

    /** By episode id; a row without a write on its way is not in here, what
     *  it shows is what the server last had. */
    private val rowWrites = mutableMapOf<String, RowWrites>()

    /** The page's mark writes, the title's and its episode rows', go one at a
     *  time, in the order pressed. */
    private val markWriteOrder = Mutex()

    /** The id of the item currently RENDERED — the parent SERIES after an
     *  episode→series redirect (see [load]), otherwise the entry [itemId].
     *  Item-level controls (watchlist / like / watched / add-to-list) must
     *  target THIS so an episode entry acts on the series, not the originating
     *  episode. Per-EPISODE controls (toggleEpisodeWatched) keep their own ids. */
    val displayItemId: String
        get() = (_state.value as? DetailUiState.Ready)?.item?.id ?: itemId

    /** The episode this page was opened on, where it shows the episode's
     *  series: what its first button plays - until the viewer plays on
     *  ([entrySeen]); from then null, and the series' state picks the
     *  episode, as on a series opened as a series. */
    private var entryEpisode: Item? = null

    /** What the page last read of what playing changes, while it plays
     *  [entryEpisode]: a resume that reads otherwise means the viewer played
     *  since. */
    private var entrySeen: SeriesSeen? = null

    init {
        telemetry.event("screen_view", itemId = itemId, extra = mapOf("screen" to "detail"))
        load()
        viewModelScope.launch { userFlags.warm() }
        viewModelScope.launch { _account.value = writesUnder.account()?.accountId }
    }

    fun load() {
        _state.value = DetailUiState.Loading
        // Asked beside the page's reads, and never waited for: where the
        // answer is late the menu's button comes late, and nothing else.
        viewModelScope.launch { askWrongOffered() }
        viewModelScope.launch {
            try {
                // Fetch item + progress in parallel. Once we know the kind we
                // *also* fetch episodes if it's a series — held off until after
                // getItem so we don't burn a request on movies that don't have
                // an episodes endpoint server-side.
                val itemDef = async { readItem(itemId) }
                val progressDef = async {
                    runCatching { api.getProgress(itemId).positionSec }.getOrNull()
                }
                // "More like this" — independent of the item fetch, so kick it
                // off in parallel. Empty on failure (the shelf just hides).
                val similarDef = async {
                    runCatching { api.similar(itemId).items }.getOrDefault(emptyList())
                }
                val requested = itemDef.await()
                val savedSec = progressDef.await()
                val resumeSec = savedSec ?: 0
                // Episode entry: an episode has no season overview of its own, so
                // transparently load its PARENT SERIES (item + season list) and
                // remember the originating episode id — DetailScreen then expands
                // that season and focus-highlights the row (chino-web parity),
                // rather than showing a lonely episode page. Falls back to the
                // episode item itself if the parent can't be resolved.
                val focusEpisodeId = requested.takeIf { it.kind == "episode" && it.parentId != null }?.id
                val parentId = requested.parentId
                val item = if (focusEpisodeId != null && parentId != null) {
                    runCatching { readItem(parentId) }.getOrDefault(requested)
                } else requested
                confirmedWatched = item.watchedAt
                // The id whose season list we render — the parent series for an
                // episode entry, otherwise the item itself.
                val seasonsId = item.id
                val isSeries = item.kind == "series"
                // Play on a series opened as a series picks its episode from
                // the continue-watching feed, else from next-episode; an
                // episode entry plays that episode and needs neither.
                val wantsSeriesPlay = isSeries && focusEpisodeId == null
                // Seasons, the continue-watching feed and next-episode are
                // independent reads — fetched concurrently once the kind is
                // known so none of them serially delays Ready.
                val seasonsDef = async {
                    if (isSeries) {
                        runCatching { readSeasons(seasonsId) }.getOrDefault(emptyList())
                    } else emptyList()
                }
                val continueWatchingDef = async {
                    if (isSeries) runCatching { api.continueWatching().items }.getOrNull() else null
                }
                val nextEpisodeDef = async {
                    if (wantsSeriesPlay) runCatching { api.nextEpisode(seasonsId) }.getOrNull() else null
                }
                // Read before the page shows where it answers soon, so
                // the lines are there at once; the page waits no longer
                // ([VIEWINGS_WAIT_MS]) and they arrive late.
                val viewingsDef = async { readViewings(item.id) }
                // With them, for mark again to be there at once.
                val datedDef = async { askDatedViewings() }
                val seasons = seasonsDef.await()
                val continueWatching = continueWatchingDef.await()
                val episodeResume = continueWatching?.let(::episodeResumeOf).orEmpty()
                // Opened on an episode, the series' first button names that
                // episode: "resume S01E03", as from the series' own card -
                // until the viewer plays on (onScreenResumed).
                entryEpisode = requested.takeIf { focusEpisodeId != null && isSeries }
                entrySeen = entryEpisode?.let { SeriesSeen.of(seasonsId, savedSec, continueWatching, seasons) }
                val seriesPlay = when {
                    wantsSeriesPlay -> seriesPlayFor(seasonsId, seasons, continueWatching.orEmpty(), nextEpisodeDef.await())
                    else -> entryEpisode?.let { entryTarget(it, seasons, resumeSec) }
                }
                withTimeoutOrNull(VIEWINGS_WAIT_MS) {
                    viewingsDef.await()
                    datedDef.await()
                }
                _state.value = DetailUiState.Ready(
                    item = item,
                    resumeSec = resumeSec,
                    baseUrl = baseUrl,
                    streamToken = withContext(Dispatchers.IO) { streamTokens.valid() },
                    seasons = seasons,
                    episodeResume = episodeResume,
                    similar = similarDef.await(),
                    // Only keep the focus target if we actually landed on the
                    // series overview (found the parent + it is a series with
                    // seasons); otherwise there's no row to focus.
                    focusEpisodeId = focusEpisodeId
                        ?.takeIf { item.kind == "series" && seasons.isNotEmpty() },
                    seriesPlay = seriesPlay,
                )
                // Speculative pre-warm of chino-stream's transcode pipeline.
                // Hitting /play/info on the resolved play target now means the
                // pipeline decision + first-segment ffmpeg invocation can race
                // ahead of the user pressing Play. Worst case: user never
                // plays, we burned one cheap GET. Best case: when they hit
                // Play, master.m3u8 + the first .m4s are already cached and
                // playback starts in <1s instead of waiting for cold ffmpeg.
                launch { prewarmPipeline() }
            } catch (e: Exception) {
                _state.value = DetailUiState.Error(loadFailureOf(e))
            }
        }
    }

    /** Continue-watching feed → per-episode resume map. Canonical cross-client
     *  predicate ([isMidWatch]) — a row is mid-watch iff it wasn't substituted
     *  as "up next", has >30s of progress (matches the detail hero's own
     *  canResume threshold), and isn't within 60s of the end (finished). Rows
     *  with an unknown duration (durationSec <= 0) are KEPT — the episode row
     *  falls back to the catalogue runtime for the bar + remaining label. */
    private fun episodeResumeOf(rows: List<ContinueWatchingItem>): Map<String, EpisodeResume> =
        rows.filter { !it.upNext && isMidWatch(it.positionSec, it.durationSec) }
            .associate { it.id to EpisodeResume(it.positionSec, it.durationSec) }

    /** Play's episode for series [seriesId]: its continue-watching row when it
     *  has one, else from [next] (next-episode without `after`) and the saved
     *  position of the episode that answer went from — fetched only here,
     *  when the feed does not have the series. */
    private suspend fun seriesPlayFor(
        seriesId: String,
        seasons: List<Season>,
        continueWatching: List<ContinueWatchingItem>,
        next: NextEpisodeResponse?,
    ): SeriesPlayTarget? {
        continueWatchingTarget(seriesId, continueWatching)?.let { return it }
        val lastTouched = lastTouchedEpisodeId(next, seasons)?.let { id ->
            val progress = runCatching { api.getProgress(id) }.getOrNull()
            LastTouched(id, progress?.positionSec ?: 0, finished = progress?.finished == true)
        }
        return nextTarget(seasons, lastTouched, next?.next)
    }

    // True once the first screen ON_RESUME after VM construction has been
    // consumed. init{} already runs a full load(), so that first (synthetic,
    // delivered on observer registration) resume must not double-fetch. The
    // flag lives HERE — not in the composition — because DetailScreen leaves
    // composition while the Player sits on top and is recreated on BACK,
    // while this VM survives on the nav entry; a composition-local flag would
    // re-arm and swallow the "user came back" resume (the same stale-shelf
    // bug LibraryViewModel.firstResumeConsumed documents).
    private var firstResumeConsumed = false

    /** Screen-level ON_RESUME hook (NavBackStackEntry lifecycle). Skips the
     *  very first resume after construction (init's load covers it), then on
     *  every later resume re-reads what playing changes, so nothing is stale
     *  after play → BACK (web self-heals via its query gen; TV mirrors its
     *  own Library shelf pattern): the title's own saved position - a
     *  movie's "resume 3:10", an episode entry's - and a movie's watched
     *  mark; on a series the continue-watching feed and the episode list, so
     *  the episode progress bars, the watched checks and the episode its
     *  first button plays are the new ones. Opened on an episode, the first
     *  button names that episode until the viewer plays on - finishes it,
     *  plays another, here or on another device ([SeriesSeen.playedSince]):
     *  from then on it goes by the series' state, "play S01E04" after
     *  S01E03 was finished, as from the series' own card.
     *  It reads once the player's saves are answered
     *  ([ProgressSaves.settled]): the page resumes as the player goes, a
     *  frame before the player's last save leaves, and read at once it would
     *  say the position before it.
     *  Best-effort: on failure we keep whatever's already on screen. */
    fun onScreenResumed() {
        if (!firstResumeConsumed) {
            firstResumeConsumed = true
            return
        }
        viewModelScope.launch { askDatedViewings() }
        viewModelScope.launch { askWrongOffered() }
        reread()
    }

    /** The [reread] under way; a newer one drops it. */
    private var rereadJob: Job? = null

    private fun reread() {
        val ready = _state.value as? DetailUiState.Ready ?: return
        val isSeries = ready.item.kind == "series"
        val seriesId = ready.item.id
        rereadJob?.cancel()
        rereadJob = viewModelScope.launch {
            progressSaves.settled()
            // A play since may have added a viewing, and the watch history
            // may have moved or deleted one.
            launch { readViewings(seriesId) }
            // A show's own word may have been answered since: read for that
            // alone, the page keeps the show it has. A movie's comes with the
            // read below, the episodes' with theirs.
            if (isSeries && _wrongOffered.value) launch { runCatching { readItem(seriesId) } }
            val entry = entryEpisode
            val wantsSeriesPlay = isSeries && entry == null
            val fresh = coroutineScope {
                // The entry's own position: the movie's, the episode's the
                // page was opened on.
                val progress = async { runCatching { api.getProgress(itemId).positionSec }.getOrNull() }
                // A movie's watched mark: chino-api marks one finished in
                // the player watched.
                val item = async { if (!isSeries) runCatching { readItem(itemId) }.getOrNull() else null }
                val cw = async { if (isSeries) runCatching { api.continueWatching().items }.getOrNull() else null }
                val eps = async { if (isSeries) runCatching { readSeasons(seriesId) }.getOrNull() else null }
                val nx = async {
                    if (wantsSeriesPlay) runCatching { api.nextEpisode(seriesId) }.getOrNull() else null
                }
                Fresh(progress.await(), item.await(), cw.await(), eps.await(), nx.await())
            }
            val freshSeasons = fresh.seasons?.takeIf { it.isNotEmpty() }
            val seasons = freshSeasons ?: ready.seasons
            val resumeSec = fresh.positionSec ?: ready.resumeSec
            val seriesPlay = when {
                wantsSeriesPlay && fresh.continueWatching != null ->
                    seriesPlayFor(seriesId, seasons, fresh.continueWatching, fresh.next)
                entry != null -> entryPlayOn(entry, seriesId, seasons, fresh)
                else -> null
            }
            // A newer read has taken this one's place: the reads above that
            // caught their own failures caught its cancellation too.
            ensureActive()
            val current = _state.value as? DetailUiState.Ready ?: return@launch
            val freshRows = freshSeasons?.let { keepingRowsPressed(it, current.seasons) }
            val read = fresh.item?.takeIf { it.id == current.item.id && titleWrites == 0 }
            if (read != null) confirmedWatched = read.watchedAt
            _state.value = current.copy(
                item = read ?: current.item,
                resumeSec = resumeSec,
                seasons = freshRows ?: current.seasons,
                episodeResume = fresh.continueWatching?.let(::episodeResumeOf) ?: current.episodeResume,
                seriesPlay = seriesPlay ?: current.seriesPlay,
            )
        }
    }

    /** What the first button of a page opened on [entry] plays after a
     *  resume read [fresh]: the entry from its position now while the
     *  viewer has not played since; else - the feed read, so the series'
     *  state is known - the series' episode, as on a series opened as a
     *  series ([seriesPlayFor]), and from then on ([entryEpisode] null).
     *  Null where nothing could be read: the button stays as it is. */
    private suspend fun entryPlayOn(entry: Item, seriesId: String, seasons: List<Season>, fresh: Fresh): SeriesPlayTarget? {
        val now = SeriesSeen.of(seriesId, fresh.positionSec, fresh.continueWatching, fresh.seasons)
        val seen = entrySeen ?: now
        val playedSince = seen.playedSince(now)
        if (playedSince && fresh.continueWatching != null) {
            entryEpisode = null
            entrySeen = null
            // next-episode only where the feed has no row of the series.
            val next = if (continueWatchingTarget(seriesId, fresh.continueWatching) == null) {
                runCatching { api.nextEpisode(seriesId) }.getOrNull()
            } else null
            return seriesPlayFor(seriesId, seasons, fresh.continueWatching, next)
        }
        // Without the feed a play since waits for the next resume that
        // reads it: compared with what was seen before it.
        if (!playedSince) entrySeen = seen.with(now)
        return fresh.positionSec?.let { entryTarget(entry, seasons, it) }
    }

    /** What a resume re-read: each null where its read failed or was not
     *  asked. */
    private class Fresh(
        val positionSec: Int?,
        val item: Item?,
        val continueWatching: List<ContinueWatchingItem>?,
        val seasons: List<Season>?,
        val next: NextEpisodeResponse?,
    )

    private suspend fun prewarmPipeline() {
        runCatching {
            val target = playTarget()
            val caps = withContext(Dispatchers.IO) { playCaps().query }.ifEmpty { null }
            api.playInfo(target, caps = caps)
        }
    }

    /**
     * The catalogue id the player opens on.
     *
     *  - Movies → the item itself (chino-stream has playable HLS for the id).
     *  - Series → [DetailUiState.Ready.seriesPlay], the episode the first
     *    button names: the episode the viewer is in the middle of, else the
     *    next one - on a page opened on an episode, that episode until the
     *    viewer plays on. Without one, the entry episode, else the series id
     *    — it 404s in chino-stream, which surfaces the "no playable content"
     *    problem cleanly instead of doing nothing.
     *  - An episode whose series could not be loaded → that episode.
     *
     * Reason: series root ids don't have a master.m3u8; only episode ids do.
     * Calling Play on a series id used to 404 chino-stream and stall the
     * player at black.
     */
    fun playTarget(): String {
        val ready = _state.value as? DetailUiState.Ready ?: return itemId
        if (ready.item.kind != "series") return itemId
        return ready.seriesPlay?.episodeId ?: ready.focusEpisodeId ?: itemId
    }

    /** The second Resume goes on at in [playTarget]: a series' episode's, as
     *  Play picked it - the entry episode's own where the page was opened on
     *  one - else the title's own saved position. */
    fun resumeSecond(): Int {
        val ready = _state.value as? DetailUiState.Ready ?: return 0
        if (ready.item.kind == "series") return ready.seriesPlay?.positionSec ?: 0
        return ready.resumeSec
    }

    /** The bookmark of add to list: the rendered title into the Watchlist or
     *  out of it - the Watchlist alone, never another list (the "⌄" picker,
     *  [setItemInList], is where a title leaves those). */
    fun toggleWatchlist(present: Boolean) = setInWatchlist(displayItemId, present)

    /** [id] - the rendered title, or an episode of it - into the Watchlist or
     *  out of it. */
    fun setInWatchlist(id: String, present: Boolean) {
        telemetry.event(
            "watchlist_toggle",
            itemId = id,
            extra = mapOf("present" to present.toString()),
        )
        userFlags.setWatchlist(id, present)
    }

    /** Toggle membership in a specific named list (picker checkbox).
     *  [targetItemId] defaults to the rendered item (series action-row caret)
     *  but the per-episode "+" affordance passes the EPISODE id instead. */
    fun setItemInList(listId: String, present: Boolean, targetItemId: String = displayItemId) {
        telemetry.event(
            "watchlist_list_toggle",
            itemId = targetItemId,
            extra = mapOf("list" to listId, "present" to present.toString()),
        )
        userFlags.setItemInList(listId, targetItemId, present)
    }

    /** Create a new named list, and on success add [targetItemId] to it
     *  (defaults to the rendered item; episodes pass their own id).
     *  Returns true when both succeeded. */
    suspend fun createListAndAdd(name: String, targetItemId: String = displayItemId): Boolean {
        val created = userFlags.createList(name) ?: return false
        userFlags.setItemInList(created.id, targetItemId, true)
        return true
    }
    fun toggleLike(present: Boolean) {
        val id = displayItemId
        telemetry.event(
            "like_toggle",
            itemId = id,
            extra = mapOf("present" to present.toString()),
        )
        userFlags.setLike(id, present)
    }
    fun reportTrailerLaunch() = telemetry.event("trailer_launch", itemId = itemId)

    /** [write] after the mark writes pressed before it, then [answered] with
     *  what it came to. Both go on where the page is left or the day's
     *  question closed meanwhile: what was pressed is sent, though it waits
     *  behind another write. */
    private suspend fun <T> inPressOrder(write: suspend () -> T, answered: (T) -> Unit): T =
        withContext(NonCancellable) { markWriteOrder.withLock { write() }.also(answered) }

    /** Writes the rendered title's mark as [watched] by [write], after the
     *  writes pressed before it. Once none is left to answer, the control
     *  shows what the server has. */
    private suspend fun <T> titleWrite(watched: Boolean, done: (T) -> Boolean, write: suspend () -> T): T {
        titleWrites++
        var written = false
        try {
            return inPressOrder(write) { result ->
                written = done(result)
                if (written) confirmedWatched = if (watched) "now" else null
            }
        } finally {
            titleWrites--
            val current = _state.value as? DetailUiState.Ready
            if (titleWrites == 0 && current != null) {
                _state.value = current.copy(item = current.item.copy(watchedAt = confirmedWatched))
            }
            if (written) showMarkWritten(watched)
        }
    }

    /** chino-api has written a mark, or taken one off, for the rendered
     *  title. A show's is its episodes' too (6.C28): their rows show it at
     *  once, and where they resume and what the first button plays are read
     *  again. */
    private fun showMarkWritten(watched: Boolean) {
        val ready = _state.value as? DetailUiState.Ready ?: return
        if (ready.item.kind != "series") return
        // A server without dated viewings marks the show alone: there, and
        // while that is not known, the rows are as the read says.
        if (features.datedViewingsNow()) showEpisodesMarked(watched)
        reread()
    }

    /** Toggle the item's watched state (web parity: useWatchedToggle).
     *  Reads the current Ready.item.watchedAt: if unwatched → POST to mark +
     *  optimistically stamp watchedAt so the control fills green; if watched →
     *  DELETE to un-mark + optimistically clear watchedAt so it returns to the
     *  outline state. A write that fails puts the control back: nothing is
     *  marked that the server doesn't have. */
    fun toggleWatched() {
        val ready = _state.value as? DetailUiState.Ready ?: return
        val id = ready.item.id
        val next = ready.item.watchedAt == null
        telemetry.event(
            "watched_toggle",
            itemId = id,
            extra = mapOf("watched" to next.toString()),
        )
        _state.value = ready.copy(item = ready.item.copy(watchedAt = if (next) "now" else null))
        viewModelScope.launch {
            titleWrite(next, { it }) {
                written { account ->
                    if (next) api.postWatched(id, account) else api.deleteWatched(id, account)
                }
            }
            readViewings(id)
        }
    }

    /** "mark again" answered with Today (16.C30): the plain call, as a first
     *  mark sends it; the server adds a viewing and the mark stays on. [ids]
     *  as in [markWatchedOn]. */
    fun markAgainToday(ids: List<String>?) {
        val ready = _state.value as? DetailUiState.Ready ?: return
        val holder = ids?.firstOrNull() ?: ready.item.id
        telemetry.event(
            if (ids == null) "watched_toggle" else "episode_watched_toggle",
            itemId = holder,
            extra = mapOf("watched" to "true", "again" to "true"),
        )
        viewModelScope.launch {
            val write = suspend { written { account -> api.postWatched(holder, account) } }
            if (ids == null) titleWrite(true, { it }, write) else rowWrite(ids, true, { it }, write = write)
            readViewings(ready.item.id)
        }
    }

    /** Today where the TV is: the last day a mark can be given. */
    fun today(): Day {
        val c = Calendar.getInstance(TimeZone.getTimeZone(zone)).apply { timeInMillis = now() }
        return Day(c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH))
    }

    /** Marks as watched on [day] (16.C30), waiting for the server's answer:
     *  it can refuse a day ([MarkOutcome.InFuture]) and the page shows what
     *  it holds only once it took it. [ids] are an episode row's file's
     *  episodes, its holder first; null marks the title. A title already
     *  marked gets another viewing, a rewatch, from the server. */
    suspend fun markWatchedOn(ids: List<String>?, day: Day): MarkOutcome {
        val ready = _state.value as? DetailUiState.Ready ?: return MarkOutcome.Failed
        val holder = ids?.firstOrNull() ?: ready.item.id
        telemetry.event(
            if (ids == null) "watched_toggle" else "episode_watched_toggle",
            itemId = holder,
            extra = mapOf("watched" to "true", "day" to "chosen"),
        )
        val send = suspend {
            try {
                val account = writesUnder.account()
                if (account == null) {
                    MarkOutcome.Failed
                } else {
                    api.postWatchedOn(holder, zone, WatchedOnBody(day.toString()), account)
                    MarkOutcome.Done
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: retrofit2.HttpException) {
                val body = runCatching { e.response()?.errorBody()?.string() }.getOrNull().orEmpty()
                if (e.code() == 400 && "watched_on_in_future" in body) MarkOutcome.InFuture else MarkOutcome.Failed
            } catch (e: Exception) {
                MarkOutcome.Failed
            }
        }
        val done = { answer: MarkOutcome -> answer == MarkOutcome.Done }
        val outcome = if (ids == null) titleWrite(true, done, send) else rowWrite(ids, true, done, write = send)
        if (outcome == MarkOutcome.Done) {
            viewModelScope.launch { readViewings(ready.item.id) }
        }
        // The question this answers may be closed by now, with another one
        // open: nothing of it goes on ([inPressOrder] returns all the same).
        currentCoroutineContext().ensureActive()
        return outcome
    }

    /** Whether [write] reached the server: not where it failed, a show's
     *  502 among them (6.C28), nor where no account could send it. */
    private suspend fun written(write: suspend (RequestAccount) -> Unit): Boolean = try {
        val account = writesUnder.account()
        if (account != null) write(account)
        account != null
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        false
    }

    /** Writes the mark of the episode rows [ids], one file's, as [watched]
     *  by [write], after the writes pressed before it. With [atOnce] the rows
     *  show it from the press. Once a row has none left to answer, it shows
     *  what the server has: a write that failed is taken back. */
    private suspend fun <T> rowWrite(
        ids: List<String>,
        watched: Boolean,
        done: (T) -> Boolean,
        atOnce: Boolean = false,
        write: suspend () -> T,
    ): T {
        val at = if (watched) "now" else null
        val rows = ids.associateWith { id ->
            rowWrites.getOrPut(id) { RowWrites(rowMark(id)) }.also { it.pending++ }
        }
        if (atOnce) showRows(ids.associateWith { at })
        var written = false
        try {
            return inPressOrder(write) { result ->
                written = done(result)
                if (written) rows.values.forEach { it.confirmed = at }
            }
        } finally {
            val answered = rows.filterValues { --it.pending == 0 }
            answered.keys.forEach(rowWrites::remove)
            showRows(answered.mapValues { it.value.confirmed })
            // A read under way may be older than this write: read again.
            if (written && rereadJob?.isActive == true) reread()
        }
    }

    /** The mark episode [id]'s row shows. */
    private fun rowMark(id: String): String? =
        (_state.value as? DetailUiState.Ready)?.seasons.orEmpty()
            .firstNotNullOfOrNull { season -> season.episodes.firstOrNull { it.id == id } }?.watchedAt

    /** The rows of the episodes in [marks], each with its mark there. */
    private fun showRows(marks: Map<String, String?>) {
        val ready = _state.value as? DetailUiState.Ready ?: return
        _state.value = ready.copy(
            seasons = ready.seasons.map { season ->
                season.copy(episodes = season.episodes.map { ep -> if (ep.id in marks) ep.copy(watchedAt = marks[ep.id]) else ep })
            },
        )
    }

    /** The seasons [read], where a row with a write on its way stays as it is
     *  [shown]: what was read of it is what that write goes back to. */
    private fun keepingRowsPressed(read: List<Season>, shown: List<Season>): List<Season> {
        val marks = shown.flatMap { it.episodes }.associate { it.id to it.watchedAt }
        return read.map { season ->
            season.copy(
                episodes = season.episodes.map { ep ->
                    val row = rowWrites[ep.id] ?: return@map ep
                    row.confirmed = ep.watchedAt
                    ep.copy(watchedAt = marks[ep.id])
                },
            )
        }
    }

    /** Every episode row as [watched]; one pressed since goes back to that
     *  should its write fail, and shows its own until it is answered. */
    private fun showEpisodesMarked(watched: Boolean) {
        val ready = _state.value as? DetailUiState.Ready ?: return
        val at = if (watched) "now" else null
        rowWrites.values.forEach { it.confirmed = at }
        _state.value = ready.copy(
            seasons = ready.seasons.map { season ->
                season.copy(episodes = season.episodes.map { if (it.id in rowWrites) it else it.copy(watchedAt = at) })
            },
        )
    }

    /** Per-episode watched toggle in the series episode list (web parity:
     *  EpisodesList row): the file's episodes [ids], its holder first. Their
     *  rows show the new mark at once, then the holder's is POSTed/DELETEd -
     *  chino-api marks and un-marks every episode of a file together. A write
     *  that fails puts the rows back, as for the title's mark.
     *  `watched` is the NEXT desired state (true = mark). */
    fun toggleEpisodeWatched(ids: List<String>, watched: Boolean) {
        val ready = _state.value as? DetailUiState.Ready ?: return
        val holder = ids.firstOrNull() ?: return
        telemetry.event(
            "episode_watched_toggle",
            itemId = holder,
            extra = mapOf("watched" to watched.toString()),
        )
        viewModelScope.launch {
            rowWrite(ids, watched, { it }, atOnce = true) {
                written { account ->
                    if (watched) api.postWatched(holder, account) else api.deleteWatched(holder, account)
                }
            }
            readViewings(ready.item.id)
        }
    }

    /** An episode's bookmark: into the Watchlist or out of it, as it is now. */
    fun toggleEpisodeWatchlist(id: String) = setInWatchlist(id, id !in watchlist.value)

    companion object {
        /** How long the page at most waits for the viewings before it shows. */
        const val VIEWINGS_WAIT_MS = 2_000L

        fun factory(container: AppContainer, itemId: String) = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                DetailViewModel(
                    api = container.chinoApi,
                    streamTokens = container.streamTokenManager,
                    userFlags = container.userFlags,
                    telemetry = container.telemetry,
                    baseUrl = container.baseUrl,
                    itemId = itemId,
                    playCaps = container::playCaps,
                    progressSaves = container.progressSaves,
                    openedFor = { container.accountStore.snapshotBlocking().activeAccount?.id },
                    features = container.serverFeatures,
                    wrongTitles = container.wrongTitles,
                    activeChanges = container.accountStore::activeChangesNow,
                ) as T
        }
    }
}
