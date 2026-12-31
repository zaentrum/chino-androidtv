package cloud.nalet.chino.tv.data.play

import cloud.nalet.chino.tv.data.api.RetrofitFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import retrofit2.HttpException
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/** How often a session says it is alive, where the server doesn't say. */
internal const val PLAY_BEAT_SECONDS = 30

/** The longest a player waits for an opening before it plays without. */
internal const val PLAY_OPEN_LIMIT_MS = 5_000L

/** The longest a beat, or an end, waits for its answer. */
internal const val PLAY_ANSWER_LIMIT_MS = 5_000L

/** A beat without an answer is sent again after this... */
internal const val PLAY_RETRY_MS = 5_000L

/** ...this often in a row; then at the usual pace again. */
internal const val PLAY_EARLY_BEATS = 3

/** A session that timed out this soon after it opened did not last: two in a
 *  row, and the player plays without one for a while. */
internal const val PLAY_SHORT_LIVED_MS = 10_000L

/** The pause before a session that was lost, or did not open, is asked for
 *  again: doubled each time, up to [PLAY_REOPEN_MAX_MS]. */
internal const val PLAY_REOPEN_MS = 5_000L

internal const val PLAY_REOPEN_MAX_MS = 60_000L

/** The longest wait a Retry-After is followed for. */
private const val RETRY_AFTER_MAX_SEC = 10

/** How long a take is waited for: the server is done with it by then. */
internal const val TAKE_LIMIT_MS = 10_000L

/** How often the beat looks at the clock: one due while the TV slept goes
 *  within this of its waking. */
private const val TICK_MS = 1_000L

/** The shortest time between two beats that a change asks for. */
internal const val PLAY_CHANGE_MS = 500L

/** A track's name as the server takes it: a beat with another is refused
 *  whole. */
private val PLAY_TRACK = Regex("[A-Za-z0-9._:/-]{1,64}")

/** What the player says of itself in a beat. */
data class PlayReport(
    val paused: Boolean = false,
    val positionSec: Int? = null,
    val height: Int? = null,
    /** Waiting for the stream, and about to play. */
    val loading: Boolean = false,
    val durationSec: Int? = null,
    val rate: Float? = null,
    /** The audio track that plays, as the title's master names it. */
    val audio: String? = null,
    /** The player knows its tracks: a [subtitle] of none then says none is on. */
    val tracksKnown: Boolean = false,
    val subtitle: String? = null,
    /** "intro", "recap" or "credits" where the player stands in one it can
     *  skip. */
    val part: String? = null,
) {
    /** Whether this is another [before] than what moves by itself: the
     *  position, and the height that follows the network. */
    internal fun isAChangeFrom(before: PlayReport): Boolean =
        copy(positionSec = before.positionSec, height = before.height) != before
}

/** Where a play session stands. */
sealed interface SessionState {
    data object Opening : SessionState

    /** Open: [pass] is the `?stream=` of everything played. */
    data class Open(val id: String, val pass: String, val openedAtMs: Long) : SessionState

    /** No session: a server without sessions, or one that could not say. The
     *  player plays with the account's stream token, and where the server has
     *  the routes a session is asked for again meanwhile. */
    data object None : SessionState

    /** The account may not see the title. */
    data object Missing : SessionState

    /** As many streams play as the account may. */
    data class Busy(val maxStreams: Int, val sessions: List<OtherPlaySession>) : SessionState

    /** Stopped, [by] "admin" (whose [name], where the server says it) or
     *  "self", another device of the account; nothing restarts it. */
    data class Stopped(val by: String, val name: String? = null) : SessionState

    /** None held just now - the player left the screen, or a paused one's ran
     *  out: it opens again as the player plays ([PlaySession.resume]). */
    data object Parked : SessionState

    data object Closed : SessionState

    /** Another device of the person's took it over: the player leaves without
     *  a word, and nothing is opened anew. */
    data object Moved : SessionState
}

/** What came of one take. */
internal sealed interface TakeAnswer {
    /** Taken over: where the other device stood, and whether it stood. */
    data class Taken(val positionSec: Int?, val paused: Boolean) : TakeAnswer

    data object NoAnswer : TakeAnswer

    /** A server error, or the waiting session ran out: once more with
     *  another. */
    data object Again : TakeAnswer

    data object Refused : TakeAnswer
}

/** The requests of one account's sessions. A refusal throws
 *  [HttpException]. */
interface PlaySessionPort {
    suspend fun open(body: OpenPlaySession): OpenedPlaySession
    suspend fun beat(id: String, body: PlayBeat)
    suspend fun end(id: String)

    /** [session], opened to do so, takes [old] over. */
    suspend fun take(old: String, session: String): TookPlaySession = error("nothing is taken over")
}

/** The openings of this process, counted per device, so that a session the
 *  server says another one replaced is told apart from one this app replaced
 *  itself. */
class PlayOpenings {
    private val counts = ConcurrentHashMap<String, Int>()

    internal fun next(device: String): Int = counts.merge(device, 1, Int::plus) ?: 1

    internal fun latest(device: String): Int = counts[device] ?: 0
}

/**
 * One play session: what a player opens before it asks for a stream, keeps
 * alive while it is there - playing or paused - and ends as it is left. Its
 * requests run in [scope], the app's: a screen that goes away waits for none
 * of them and cuts none off.
 */
class PlaySession internal constructor(
    private val port: PlaySessionPort,
    val kind: String,
    private val device: suspend () -> PlayDevice,
    private val client: String,
    private val scope: CoroutineScope,
    private val openings: PlayOpenings,
    /** A clock that runs on while the TV sleeps. */
    private val now: () -> Long,
    /** Told whether the server keeps sessions, as an opening shows it. */
    private val serverKeeps: (Boolean) -> Unit,
    /** Whether the server has kept sessions before. */
    private val known: () -> Boolean,
    itemId: String,
    extraId: String? = null,
    /** Made for a player that is not shown: opened only as it is. */
    startParked: Boolean = false,
    /** Whether the server is told more of what plays - its `devices` feature:
     *  what the person's other devices show, at each change. An older server
     *  refuses some of it. */
    private val tellsMore: () -> Boolean = { false },
    /** The session of another device this one is opened to take over
     *  ([take]). Until then it says nothing and is not opened anew by itself,
     *  and the limit is not asked about. */
    from: String? = null,
) {
    private data class Title(val itemId: String, val extraId: String?)

    private val _state = MutableStateFlow<SessionState>(SessionState.Opening)
    val state: StateFlow<SessionState> = _state.asStateFlow()

    @Volatile
    private var from: String? = from

    /** It waits to take another device's over: there is one to take. */
    @Volatile
    var waits = false
        private set

    /** It was to take one over, and could not be opened for it. */
    internal val cannotTake: Boolean get() = from != null && _state.value == SessionState.None

    /** The id of the last session that was open: a place's save names it, so
     *  the server refuses one of a title that was taken over. */
    @Volatile
    var lastId: String? = null
        private set

    /** One opening at a time. */
    private val openLock = Mutex()

    /** One beat at a time. An opening waits for none. */
    private val beatLock = Mutex()

    @Volatile
    private var title = Title(itemId, extraId)

    /** The title the server was told of last. */
    private var told: Title? = null

    @Volatile
    private var reported = PlayReport()

    /** Something changed since the last beat: the next one is due at once. */
    @Volatile
    private var changed = false

    /** Wakes the beat's wait as something changes. */
    private val changes = Channel<Unit>(Channel.CONFLATED)

    /** The player is left, the app in the background too: nothing is opened. */
    @Volatile
    private var parked = startParked

    @Volatile
    private var closed = false

    /** The player was let play its title. The limit is asked about as a title
     *  is opened, never while it plays: from here on a session refused at the
     *  limit is one more that did not open. */
    @Volatile
    private var began = false

    /** The server was known to keep sessions as this player asked it: one
     *  "no such route" from it is then not its last word. */
    @Volatile
    private var knew = false

    /** A session was open at least once: from then on the player's addresses
     *  are this one's to sign. */
    @Volatile
    var hadSession = false
        private set

    /** None is held though the server has the routes: asked for again. */
    @Volatile
    private var lost = false

    @Volatile
    private var reopenAt = 0L
    private var reopenPauseMs = PLAY_REOPEN_MS

    private var beatMs = PLAY_BEAT_SECONDS * 1000L
    private var waitMs = beatMs
    private var sentAt = 0L
    private var unanswered = 0
    private var shortLived = 0
    private var deviceId = ""
    private var opening = 0

    private val beating: Job = scope.launch {
        openLock.withLock { openNow() }
        while (true) {
            val held = _state.first { it is SessionState.Open || (it == SessionState.None && lost) }
            val open = held is SessionState.Open
            // A session is asked for again only for a player that plays. One
            // that waits to take another's over says nothing.
            val resting = if (open) waits else parked || reported.paused
            // A change is said at once, but not while beats go unanswered.
            val wait = if (changed && unanswered == 0) minOf(PLAY_CHANGE_MS, waitMs) else waitMs
            val due = (if (open) sentAt + wait else reopenAt) - now()
            when {
                resting -> delay(TICK_MS)
                due > 0 -> withTimeoutOrNull(due.coerceAtMost(TICK_MS)) { changes.receive() }
                open -> beat()
                else -> reopen()
            }
        }
    }

    /** The session's pass while it is open. */
    fun pass(): String? = (_state.value as? SessionState.Open)?.pass

    /** Once it is known whether the player may play: waits through an
     *  opening, until a stream in the way is stopped, and until a parked
     *  player plays again. */
    suspend fun settled(): SessionState =
        state.first { it != SessionState.Opening && it !is SessionState.Busy && it != SessionState.Parked }

    /** What the player does now; the next beat says it - one sent at once
     *  where something changed and the server is told more, as where the
     *  player [moved] to another place. A parked player that plays takes its
     *  place again. */
    fun report(report: PlayReport, moved: Boolean = false) {
        val before = reported
        reported = report
        if (tellsMore() && (moved || report.isAChangeFrom(before))) {
            changed = true
            changes.trySend(Unit)
        }
        if (!report.paused) resume()
    }

    /** The player went on to another title, in the same session: the next
     *  beat names it, one sent now where [atOnce]. */
    fun show(itemId: String, extraId: String? = null, atOnce: Boolean = false) {
        val next = Title(itemId, extraId)
        if (title == next) return
        title = next
        // Another title where no session is held is opened anew.
        if (_state.value == SessionState.Parked) began = false
        // Its player is on its way.
        reported = PlayReport(paused = reported.paused, loading = true)
        if (atOnce) scope.launch { beat() }
    }

    /** The player left the screen: the session ends, and opens again only as
     *  the player plays again. None is asked for meanwhile. */
    fun park() {
        if (closed) return
        val held = _state.value
        if (held is SessionState.Stopped || held == SessionState.Missing) return
        // At the limit too: a stop under way must open nothing.
        parked = true
        // One that waits is what a take under way names: it goes once that is
        // answered, or as the player closes.
        if (waits) return
        if (held is SessionState.Open && _state.compareAndSet(held, SessionState.Parked)) {
            scope.launch { end(held.id) }
        }
    }

    /** Another device took it over, as the server said by another way than a
     *  beat. */
    fun movedAway() {
        _state.update { if (it == SessionState.Closed) it else SessionState.Moved }
    }

    /** Let go of without ending it: another device takes it over, and the
     *  server ends it. */
    fun drop() {
        closed = true
        _state.value = SessionState.Closed
        scope.launch { openLock.withLock { beating.cancel() } }
    }

    /** Takes the other device's session over, once. Run in the session's own
     *  scope: a player that goes meanwhile cuts it off no more than a beat. */
    internal suspend fun take(): TakeAnswer = scope.async {
        openLock.withLock {
            val old = from
            val open = _state.value as? SessionState.Open
            if (closed || !waits || old == null || open == null) return@withLock TakeAnswer.Refused
            val answer = withTimeoutOrNull(TAKE_LIMIT_MS) { runCatching { port.take(old, open.id) } }
                ?: return@withLock TakeAnswer.NoAnswer
            answer.fold(
                { TakeAnswer.Taken(it.positionSec, it.state == "paused") },
                { e ->
                    if (e is CancellationException) throw e
                    val status = (e as? HttpException)?.code()
                    when {
                        status == null -> TakeAnswer.NoAnswer
                        status == 410 ->
                            if (playAnswerOf(e as HttpException)?.by == "timeout") TakeAnswer.Again else TakeAnswer.Refused
                        // 503 is the server saying not now: the other device
                        // was not asked.
                        status >= 500 && status != 503 -> TakeAnswer.Again
                        else -> TakeAnswer.Refused
                    }
                },
            )
        }
    }.await()

    /** Another session to take the same one over with; false where none was
     *  opened. */
    internal suspend fun openAgain(): Boolean {
        scope.async { openLock.withLock { if (from != null) openNow() } }.await()
        return _state.value is SessionState.Open
    }

    /** It has taken over, or there was nothing to take: an ordinary session
     *  from here on, and it says at once what plays. */
    fun tookOver() {
        if (from == null) return
        from = null
        waits = false
        // Left meanwhile, as a take was out: it goes now.
        if (parked) park() else scope.launch { beat() }
    }

    /** A parked player plays: opens a session again; one that was lost is
     *  asked for at once. */
    fun resume() {
        if (closed || (!parked && _state.value != SessionState.Parked)) return
        parked = false
        reopenAt = now()
        scope.launch { openLock.withLock { if (!parked && _state.value == SessionState.Parked) openNow() } }
    }

    /** The server refused the pass: opens another session in place of this
     *  one, and says where it stands then. */
    suspend fun renew(): SessionState {
        scope.async { openLock.withLock { if (_state.value is SessionState.Open) openNow() } }.await()
        return settled()
    }

    /** Asks now whether it is still alive - a link was refused as ended -
     *  and says where it stands then. */
    suspend fun check(): SessionState {
        scope.async { beat() }.await()
        return settled()
    }

    /** **stop** on one of the streams in the way: ends it and opens again.
     *  Throws where it couldn't be stopped. */
    suspend fun stopOther(id: String) {
        scope.async {
            runCatching {
                try {
                    withTimeoutOrNull(PLAY_ANSWER_LIMIT_MS) { port.end(id) } ?: throw IOException("no answer")
                } catch (e: HttpException) {
                    // Gone meanwhile: stopped all the same.
                    if (e.code() != 404) throw e
                }
                openLock.withLock { if (_state.value is SessionState.Busy) openNow() }
            }
        }.await().getOrThrow()
    }

    /** The player is left: the session ends. The job is done once the server
     *  was told, or did not answer. */
    fun close(): Job {
        closed = true
        val held = _state.getAndUpdate { SessionState.Closed }
        return scope.launch {
            if (held is SessionState.Open) end(held.id)
            // An opening under way ends what it opens itself.
            openLock.withLock { beating.cancel() }
        }
    }

    /** Asks for a lost session again, while the player plays on: the state
     *  stays as it is until there is an answer. */
    private suspend fun reopen() {
        openLock.withLock { if (_state.value == SessionState.None && lost && !parked) openNow(quietly = true) }
    }

    /** Under [openLock]. */
    private suspend fun openNow(quietly: Boolean = false) {
        if (closed || _state.value is SessionState.Stopped) return
        // Whoever asks: nothing is opened while the player is left.
        if (parked) {
            settle(SessionState.Parked)
            return
        }
        if (!quietly) _state.update { if (closed) SessionState.Closed else SessionState.Opening }
        val wanted = title
        // Read before the answer, which may say otherwise.
        if (known()) knew = true
        val attempt = scope.async { runCatching { send(wanted) } }
        val outcome = withTimeoutOrNull(PLAY_OPEN_LIMIT_MS) { attempt.await() }
        if (outcome == null) {
            // Too slow to wait for: ended once it is there.
            scope.launch { attempt.await().onSuccess { late -> end(late.id) } }
            if (from != null) cannotOpenToTake(gone = false) else lose()
            return
        }
        val opened = outcome.getOrElse { e ->
            refused(e)
            return
        }
        serverKeeps(true)
        lost = false
        if (closed || parked) {
            scope.launch { end(opened.id) }
            settle(SessionState.Parked)
            return
        }
        hadSession = true
        beatMs = opened.beatSeconds.coerceIn(5, 60) * 1000L
        waitMs = beatMs
        sentAt = now()
        unanswered = 0
        told = wanted
        val open = SessionState.Open(opened.id, opened.stream, now())
        began = true
        waits = from != null && opened.from != null
        lastId = opened.id
        _state.update { if (closed) SessionState.Closed else open }
        // Left between the check and here.
        if (closed) end(opened.id) else if (parked) park()
    }

    /** The opening, asked once more after the Retry-After of a 503
     *  (`session_unchecked`). */
    private suspend fun send(wanted: Title): OpenedPlaySession {
        val screen = device()
        deviceId = screen.id
        opening = openings.next(screen.id)
        val body = OpenPlaySession(kind, wanted.itemId, wanted.extraId, screen, client, from)
        return try {
            port.open(body)
        } catch (e: HttpException) {
            val wait = if (e.code() == 503) retryAfterMs(e) else null
            if (wait == null) throw e
            delay(wait)
            port.open(body)
        }
    }

    /** What a refused opening leaves: only `title_not_found` and 409, each
     *  before the title plays, keep the player from playing. */
    private fun refused(e: Throwable) {
        if (e is CancellationException) throw e
        val status = (e as? HttpException)?.code()
        val answer = (e as? HttpException)?.let(::playAnswerOf)
        when {
            // Whoever wanted it moved is told, and the title plays on there:
            // neither the limit nor another try is this player's.
            from != null -> cannotOpenToTake(gone = status == 404 && answer?.error == "title_not_found")
            status == 409 && answer?.error == "too_many_streams" -> {
                serverKeeps(true)
                if (began) {
                    // It plays on, and is asked for as any lost session.
                    lose()
                } else {
                    lost = false
                    settle(SessionState.Busy(answer.maxStreams.coerceAtLeast(1), answer.sessions))
                }
            }
            status == 404 && answer?.error == "title_not_found" -> if (began) {
                // It plays on: the stream says so itself if it may not.
                lose()
            } else {
                lost = false
                settle(SessionState.Missing)
            }
            // A 404 without that code: a server without the routes.
            status == 404 || status == 405 -> {
                serverKeeps(false)
                if (knew || hadSession) {
                    // It kept sessions a moment ago: asked again, at the slow
                    // pace.
                    reopenPauseMs = PLAY_REOPEN_MAX_MS
                    lose()
                } else {
                    // Not asked again until the next player.
                    lost = false
                    settle(SessionState.None)
                }
            }
            else -> lose()
        }
    }

    private fun cannotOpenToTake(gone: Boolean) {
        waits = false
        lost = false
        settle(if (gone) SessionState.Missing else SessionState.None)
    }

    /** Plays without a session for now, and asks again after a pause that
     *  grows. */
    private fun lose() {
        reopenAt = now() + reopenPauseMs
        reopenPauseMs = (reopenPauseMs * 2).coerceAtMost(PLAY_REOPEN_MAX_MS)
        lost = true
        settle(SessionState.None)
    }

    /** [state], unless the session is over, or the player left meanwhile: a
     *  stop and a title it may not see hold all the same. */
    private fun settle(state: SessionState) {
        val settled = _state.updateAndGet {
            when {
                closed -> SessionState.Closed
                it is SessionState.Stopped || it == SessionState.Moved -> it
                state == SessionState.Moved -> state
                parked && state !is SessionState.Stopped && state != SessionState.Missing -> SessionState.Parked
                else -> state
            }
        }
        if (settled == SessionState.None) began = true
    }

    private suspend fun beat() {
        beatLock.withLock {
            val open = _state.value as? SessionState.Open ?: return
            if (waits) return
            val playing = title
            // Before the report is read: a change after that is said again.
            changed = false
            val report = reported
            val another = playing != told
            sentAt = now()
            val body = beatOf(report, playing.takeIf { another })
            val failure = try {
                val answered = withTimeoutOrNull(PLAY_ANSWER_LIMIT_MS) { port.beat(open.id, body) }
                if (answered == null) IOException("no answer") else null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                e
            }
            val status = (failure as? HttpException)?.code()
            val answer = if (status == 410) playAnswerOf(failure as HttpException) else null
            // Left, parked or opened anew while it was on its way.
            if (_state.value != open) {
                // An admin's stop holds all the same, and a move.
                if (answer?.by == "admin") _state.compareAndSet(SessionState.Parked, stoppedByAdmin(answer))
                if (answer?.moved == true) _state.compareAndSet(SessionState.Parked, SessionState.Moved)
                return
            }
            when {
                failure == null -> {
                    told = playing
                    waitMs = beatMs
                    unanswered = 0
                    // It lasts: the next loss is asked about soon again.
                    shortLived = 0
                    reopenPauseMs = PLAY_REOPEN_MS
                }
                status == 410 -> openLock.withLock { if (_state.value == open) ended(open, answer, report.paused) }
                // "No such route" from a server this session was opened on: it
                // stumbled. Tried again at the usual pace.
                status == 404 -> waitMs = beatMs
                // No answer stops nothing; soon again a few times, then at
                // the usual pace.
                else -> {
                    unanswered++
                    waitMs = if (unanswered <= PLAY_EARLY_BEATS) {
                        (failure as? HttpException)?.let(::retryAfterMs) ?: PLAY_RETRY_MS
                    } else {
                        beatMs
                    }
                }
            }
        }
    }

    /** The beat that says [report], naming [another] title where it changed. */
    private fun beatOf(report: PlayReport, another: Title?): PlayBeat {
        val more = tellsMore()
        fun named(value: String?) = value?.takeIf(PLAY_TRACK::matches)
        return PlayBeat(
            state = when {
                report.paused -> "paused"
                more && report.loading -> "loading"
                else -> "playing"
            },
            itemId = another?.itemId,
            extraId = another?.extraId,
            positionSec = report.positionSec,
            height = report.height,
            durationSec = report.durationSec.takeIf { more },
            rate = report.rate.takeIf { more },
            audio = named(report.audio).takeIf { more },
            subtitle = when {
                !more || !report.tracksKnown -> null
                report.subtitle == null -> JsonNull
                else -> named(report.subtitle)?.let(::JsonPrimitive)
            },
            part = when {
                !more || report.positionSec == null -> null
                else -> report.part?.let(::JsonPrimitive) ?: JsonNull
            },
        )
    }

    private fun stoppedByAdmin(answer: PlayAnswer) =
        SessionState.Stopped("admin", answer.name?.takeIf { it.isNotBlank() })

    /** Under [openLock]: [open] has ended, and [answer] says who ended it. */
    private suspend fun ended(open: SessionState.Open, answer: PlayAnswer?, paused: Boolean) {
        if (answer?.moved == true) return settle(SessionState.Moved)
        when (answer?.by) {
            "admin" -> settle(stoppedByAdmin(answer))
            // Replaced by this app's own next one: nothing to say.
            "self" -> settle(
                if (openings.latest(deviceId) != opening) SessionState.Closed else SessionState.Stopped("self"),
            )
            // It ran out: its signs of life didn't reach the server.
            else -> {
                shortLived = if (now() - open.openedAtMs < PLAY_SHORT_LIVED_MS) shortLived + 1 else 0
                when {
                    shortLived >= 2 -> lose()
                    // A paused player takes its place again only as it plays.
                    paused -> settle(SessionState.Parked)
                    else -> openNow()
                }
            }
        }
    }

    private suspend fun end(id: String) {
        try {
            withTimeoutOrNull(PLAY_ANSWER_LIMIT_MS) { port.end(id) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // It runs out by itself.
        }
    }
}

/** What a refusal says; null where its body says nothing readable. */
internal fun playAnswerOf(e: HttpException): PlayAnswer? = runCatching {
    val body = e.response()?.errorBody()?.string().orEmpty()
    RetrofitFactory.json.decodeFromString(PlayAnswer.serializer(), body)
}.getOrNull()

/** The wait a refusal's Retry-After asks for; null for none, or for one too
 *  long to wait. */
private fun retryAfterMs(e: HttpException): Long? =
    e.response()?.headers()?.get("Retry-After")?.trim()?.toIntOrNull()
        ?.takeIf { it in 1..RETRY_AFTER_MAX_SEC }?.let { it * 1000L }
