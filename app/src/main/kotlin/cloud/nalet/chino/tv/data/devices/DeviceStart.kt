package cloud.nalet.chino.tv.data.devices

import cloud.nalet.chino.tv.data.api.InfoAudio
import cloud.nalet.chino.tv.data.play.PlaySession
import cloud.nalet.chino.tv.data.play.TakeAnswer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

/*
 * A title that another of the person's devices starts on this TV, and the
 * stream it moves here (people.md, Moving; casting.md 14.7.6 and 14.7.7): the
 * order, the take, the tracks, and what the player of it does until the title
 * plays. AskedPlayers takes the ask; the player's screen gives a
 * [StartedPlayer]. All of it on the main thread.
 */

/** What a start asks for. */
data class StartWish(
    val itemId: String,
    val extraId: String? = null,
    /** Where to begin; null: the title's own saved place. */
    val positionSec: Int? = null,
    /** Null: this TV's own choice. */
    val audio: String? = null,
    /** With [subtitleSaid], null is none; else this TV's own choice. */
    val subtitle: String? = null,
    val subtitleSaid: Boolean = false,
    val paused: Boolean = false,
    /** The play session to take over. */
    val session: String? = null,
    /** Chosen on this TV: nobody else asked. */
    val local: Boolean = false,
)

/** The wish of an ask; null where it names no title. */
internal fun startWish(ask: DeviceAsk): StartWish? = ask.itemId?.takeIf { it.isNotEmpty() }?.let {
    StartWish(
        itemId = it,
        extraId = ask.extraId?.takeIf(String::isNotEmpty),
        positionSec = ask.positionSec?.coerceAtLeast(0),
        audio = ask.audio,
        subtitle = ask.subtitle,
        subtitleSaid = ask.subtitleSaid,
        paused = ask.paused == true,
        session = ask.session?.takeIf(String::isNotEmpty),
    )
}

/** Loading is given up, and no take begins, later than this before the ask's
 *  time is up. */
internal const val TAKE_ROOM_MS = 4_000L

/** How often it is looked whether the title can play. */
internal const val START_LOOK_MS = 100L

/** A place this near the one wanted is the same. */
private const val SAME_PLACE_MS = 500L

/** How long a place's save is waited for before the ask is answered. */
internal const val SAVE_WAIT_MS = 1_000L

/**
 * One start under way. It ends once: with the player's word, with a key here or
 * a stop, or when its time is up. [from] is the asking device's name, empty
 * where it gave none; [untilMs] the ask's end by [now]; [stillHere] whether a
 * title may still be started here.
 */
class StartOrder internal constructor(
    val wish: StartWish,
    val from: String,
    internal val untilMs: Long,
    private val now: () -> Long,
    scope: CoroutineScope,
    private val stillHere: () -> Boolean = { true },
) {
    private val ended = CompletableDeferred<AskAnswer>()

    /** A take is out: it is finished whatever the clock says. */
    internal var sending = false

    /** A take was sent: the other device may have given the title up, so a
     *  key here no longer ends the start. */
    internal var sent = false

    /** The other device has given the title up. */
    internal var taken = false
        private set

    /** The title may play from here on: until then it is held. */
    internal var going = false

    /** The app was put away while this was under way: what is here as the
     *  person comes back stands. */
    internal var away = false

    /** It was ended by a stop: what was here before stays closed. */
    internal var stopped = false
        private set

    /** A title chosen on this TV, whose person did something else before it
     *  was there: nothing is to be said of it. */
    internal var endedHere = false
        private set

    /** The end, once there is one. */
    var over: AskAnswer? = null
        private set

    private val timer: Job = scope.launch {
        delay((untilMs - TAKE_ROOM_MS - now()).coerceAtLeast(0))
        // A title that began is not closed again while its place is saved.
        if (!sending && !taken && !going) fail("not_now")
    }

    /** Whether there is time to begin a take, or to go on loading for one. */
    fun inTime(): Boolean = untilMs - TAKE_ROOM_MS - now() > 0

    /** Whether a take may still begin: in time, and - for the first one - with
     *  the app still in front, so a TV sent to standby meanwhile leaves the
     *  other device playing. */
    fun mayTake(): Boolean = over == null && inTime() && (sent || stillHere())

    /** Whether what was not taken from another device may still begin here. */
    internal fun mayBegin(): Boolean = inTime() && stillHere()

    internal fun took() {
        taken = true
    }

    internal fun finish(answer: AskAnswer) {
        if (over != null) return
        over = answer
        timer.cancel()
        ended.complete(answer)
    }

    internal fun fail(reason: String) = finish(AskAnswer.refused(reason))

    private fun endHere() {
        if (over == null && wish.local) endedHere = true
        fail("not_now")
    }

    /** The person here pressed a key. */
    fun press() {
        if (!sent) endHere()
    }

    /** Another device's stop. */
    internal fun stop() {
        if (over == null) stopped = true
        endHere()
    }

    /** The app left the front. */
    fun putAway() {
        away = true
        if (!sent) endHere()
    }

    /** Its player went before the end: somebody here left it. */
    fun left() = endHere()

    suspend fun result(): AskAnswer = ended.await()
}

/** What came of taking a session over. */
internal sealed interface Took {
    data class Taken(val positionSec: Int?, val paused: Boolean) : Took

    /** There is nothing to take over any more. */
    data object Nothing : Took

    data object Failed : Took
}

/**
 * Takes a session over: the same [take] once more after no answer, and once
 * more with a new session ([again]) after that, a server error or a session
 * that ran out; the new session's take too is sent once more after no answer.
 * [again]: whether the new session still waits to take over; null where none
 * was opened. [may]: whether a take may still begin.
 */
internal suspend fun takeOver(
    take: suspend () -> TakeAnswer,
    again: suspend () -> Boolean?,
    may: () -> Boolean,
): Took {
    suspend fun send(): TakeAnswer = if (may()) take() else TakeAnswer.Refused
    var answer = send()
    if (answer == TakeAnswer.NoAnswer) answer = send()
    if (answer == TakeAnswer.NoAnswer || answer == TakeAnswer.Again) {
        if (!may()) return Took.Failed
        val waits = again() ?: return Took.Failed
        if (!waits) return Took.Nothing
        answer = send()
        if (answer == TakeAnswer.NoAnswer) answer = send()
    }
    return if (answer is TakeAnswer.Taken) Took.Taken(answer.positionSec, answer.paused) else Took.Failed
}

/** Where a title goes on: what was said, else where it stands; never past its
 *  end. */
internal fun goOnAtMs(saidSec: Int?, standsMs: Long, durationMs: Long?): Long {
    val at = saidSec?.let { it * 1000L } ?: standsMs
    val last = durationMs?.takeIf { it > 0 }?.let { (it - 1000).coerceAtLeast(0) } ?: Long.MAX_VALUE
    return at.coerceIn(0, last)
}

/** The player's controls, as a start works them: each the same as one of the
 *  TV's own. */
internal interface StartControls {
    fun positionMs(): Long

    /** The title's length; null while it isn't known. */
    fun durationMs(): Long?

    fun play()

    fun pause()

    fun seekTo(ms: Long)

    /** Whether the player knows which tracks it has. */
    fun tracksKnown(): Boolean

    /** Plays [track]; false where it has none of that name it can play. */
    fun audio(track: String): Boolean

    /** Shows [track], null: no subtitles; false where it has none of that
     *  name. */
    fun subtitles(track: String?): Boolean

    /** The start of [from] was done: the controls show, saying so. */
    fun asked(from: String)
}

/** The player of a started title, as the order works it. */
internal interface StartedPlayer {
    /** Why it plays nothing; null while it may still. */
    fun failure(): String?

    /** Its controls once it is up; null before. */
    fun controls(): StartControls?

    /** It can play, where it stands. */
    fun loaded(): Boolean

    /** The title's audio tracks as they are known, and with those a TV whose
     *  output takes 5.1 is told of besides. */
    fun audioTracks(): List<InfoAudio>

    suspend fun moreAudioTracks(): List<InfoAudio>

    /** Saves [positionMs] as the title's place, where it has one; waited for a
     *  second at most. */
    suspend fun save(positionMs: Long)
}

/** Turns on the tracks [wish] asks for: the audio of that name, else its
 *  stereo twin, else one of its language, else the player's own; the subtitle
 *  of that name, else the player's own. */
internal suspend fun chooseTracks(wish: StartWish, player: StartedPlayer, controls: StartControls) {
    val name = wish.audio
    if (name != null && !controls.audio(name)) {
        var tracks = player.audioTracks()
        if (tracks.none { it.rendition == name }) tracks = player.moreAudioTracks()
        tracks.firstOrNull { it.rendition == name }?.let { wanted ->
            val twins = tracks.filter {
                wanted.group != null && it.group == wanted.group && it !== wanted &&
                    (it.channels ?: 2) <= 2 && it.language == wanted.language
            }
            val alike = tracks.filter { wanted.language != null && it.language == wanted.language && it !== wanted }
            (twins + alike).mapNotNull { it.rendition }.distinct().firstOrNull { controls.audio(it) }
        }
    }
    if (wish.subtitleSaid) controls.subtitles(wish.subtitle)
}

/**
 * Carries [order] out with its [player]: the title is loaded and held, paused
 * and without a saved place, until it can play; then what another device plays
 * is taken over ([session], opened to do so); then it goes on, its place is
 * saved and the order is done.
 */
internal suspend fun carryOut(order: StartOrder, player: StartedPlayer, session: () -> PlaySession?) {
    val wish = order.wish
    var chosen = false
    while (true) {
        if (order.over != null) return
        player.failure()?.let { return order.fail(it) }
        val controls = player.controls()
        if (controls != null) {
            if (!chosen) {
                if (controls.tracksKnown()) {
                    chooseTracks(wish, player, controls)
                    wish.positionSec?.let { sec ->
                        val at = goOnAtMs(sec, 0, controls.durationMs())
                        if (abs(controls.positionMs() - at) > 1_000) controls.seekTo(at)
                    }
                    chosen = true
                }
            } else if (player.loaded()) {
                break
            }
        }
        delay(START_LOOK_MS)
    }
    var said: Int? = null
    var paused = wish.paused
    val held = session()
    if (wish.session != null && held?.waits == true) {
        val took = takeOver(
            take = {
                order.sending = true
                order.sent = true
                try {
                    held.take()
                } finally {
                    order.sending = false
                }
            },
            again = {
                if (!held.openAgain()) {
                    null
                } else {
                    while (order.over == null && order.inTime() && player.failure() == null && !player.loaded()) delay(START_LOOK_MS)
                    held.waits
                }
            },
            may = order::mayTake,
        )
        // Ended meanwhile: the title stands at its saved place.
        if (order.over != null) return
        when (took) {
            Took.Failed -> return order.fail("not_now")
            Took.Nothing -> Unit
            is Took.Taken -> {
                order.took()
                said = took.positionSec
                paused = took.paused
            }
        }
    }
    val controls = player.controls() ?: return order.fail("cannot_play")
    // Where nothing was taken the ask's time still holds, and the app must be
    // in front. The clock is read here: after a sleep the order's own timer is
    // behind.
    if (!order.taken && !order.mayBegin()) return order.fail("not_now")
    held?.tookOver()
    val at = goOnAtMs(said, controls.positionMs(), controls.durationMs())
    if (order.taken && abs(controls.positionMs() - at) > SAME_PLACE_MS) controls.seekTo(at)
    if (order.away) paused = true
    order.going = true
    if (!paused) controls.play()
    player.save(at)
    // Put away while the place was on its way.
    if (order.away && !paused) {
        controls.pause()
        paused = true
    }
    if (order.over != null) return
    // Nobody else asked for a title chosen here.
    if (!wish.local) controls.asked(order.from)
    order.finish(AskAnswer.done(if (paused) "paused" else "playing", (at / 1000).toInt()))
}
