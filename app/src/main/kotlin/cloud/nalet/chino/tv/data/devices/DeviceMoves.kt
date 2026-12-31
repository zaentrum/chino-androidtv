package cloud.nalet.chino.tv.data.devices

/*
 * A title this TV starts on another of the person's devices, or moves from one
 * to another, itself among them (casting.md 14.7.3 and 14.7.7): one at a time,
 * and what is said where nothing came of it.
 */

/** A start waited for this long: the server holds it 20 seconds. */
internal const val DEVICE_START_MS = 21_000L

/** A title as it goes to another device. [title] is null where none is told;
 *  [code]: an episode's. */
internal data class Leaving(val itemId: String, val extraId: String?, val title: String?, val code: String? = null)

/** A start that is out: on the device [ref]. */
internal data class Starting(val ref: String, val name: String?, val leaving: Leaving)

/** A press that came to nothing, said where no controls of its own say it.
 *  [name]: the device's, as it was then; [thisTv]: it is this TV's own reason.
 *  [word]: the device's last one as this was said. */
internal data class Failed(
    val ref: String,
    val name: String?,
    val trouble: Trouble,
    val thisTv: Boolean = false,
    val word: Long? = null,
)

internal data class MovesState(val starting: Starting? = null, val said: Failed? = null)

/** What came of a start on another device: without a [trouble], it plays
 *  there. */
internal data class StartReply(val trouble: Trouble? = null)

/** Asks the device [ref] to start a title, for [account]; [by] is this TV's own
 *  ref. */
internal fun interface DeviceStarter {
    suspend fun start(account: String, ref: String, by: String?, wish: StartWish): StartReply

    companion object {
        val NONE = DeviceStarter { _, _, _, _ -> StartReply(Trouble.NoAnswer) }
    }
}

/** A start that is refused always says something (14.7.11). */
internal fun startTroubleOf(reason: String?): Trouble = when (reason) {
    "needs_click" -> Trouble.NeedsClick
    "too_many_streams" -> Trouble.TooManyStreams
    "cannot_play", "title_not_found" -> Trouble.CannotPlay
    else -> Trouble.NoAnswer
}

/** The `start` that moves what [playing] is, from where that stands ([atSec]);
 *  null where the server doesn't say which title or stream it is. */
internal fun moveWish(playing: DevicePlaying, atSec: Double?): StartWish? {
    val itemId = playing.itemId ?: return null
    val session = playing.session?.takeIf { it.isNotEmpty() } ?: return null
    return StartWish(
        itemId = itemId,
        extraId = playing.extraId,
        positionSec = atSec?.toInt(),
        audio = playing.audio,
        subtitle = playing.subtitle,
        subtitleSaid = true,
        paused = playing.state == "paused",
        session = session,
        local = true,
    )
}

/**
 * [word]: a device's last one. [send]: asks another device, in its one queue;
 * null where a stop asked of it gave the start up. [here]: carries one out on
 * this TV; null where the person ended it. [choose]: the title is on that
 * device now. [changed] is told the state anew. Used on one thread, the main
 * one.
 */
internal class DeviceMoves(
    private val word: (ref: String) -> Long?,
    private val send: suspend (ref: String, wish: StartWish) -> StartReply?,
    private val here: suspend (wish: StartWish) -> AskAnswer?,
    private val choose: (ref: String) -> Unit,
    private val changed: (MovesState) -> Unit,
) {
    var state = MovesState()
        private set(value) {
            field = value
            changed(value)
        }

    private var movingHere = false

    /** Counts the accounts: what comes of a start of one before is nothing. */
    private var generation = 0

    /** Whether a start is under way, to another device or here: until it is
     *  answered a second press does nothing. */
    val out: Boolean get() = movingHere || state.starting != null

    fun dismiss() {
        state = state.copy(said = null)
    }

    /** Another account: nothing of the one before. */
    fun reset() {
        generation++
        movingHere = false
        state = MovesState()
    }

    /** This TV's player hands [itemId] over: where that is the title being
     *  started elsewhere, the person has moved it there. */
    fun handedOver(itemId: String) {
        state.starting?.takeIf { it.leaving.itemId == itemId }?.let { choose(it.ref) }
    }

    /** Starts a title on the device [ref]. [wish] is made at the press, and may
     *  take a moment; null: it can't be made. True once it plays there. */
    suspend fun startElsewhere(ref: String, name: String?, leaving: Leaving, wish: suspend () -> StartWish?): Boolean {
        if (out) return false
        val of = generation
        state = MovesState(starting = Starting(ref, name, leaving))
        var reply: StartReply? = StartReply(Trouble.NoAnswer)
        try {
            wish()?.let { reply = send(ref, it) }
        } finally {
            if (of == generation) {
                if (reply != null && reply?.trouble == null) choose(ref)
                state = MovesState(said = reply?.trouble?.let { Failed(ref, name, it, word = word(ref)) })
            }
        }
        return reply != null && reply?.trouble == null
    }

    /** The title of the device [from] moves to this TV: its player opens and
     *  takes over, as for another device's start. */
    suspend fun moveHere(from: String, name: String?, wish: StartWish) {
        if (out) return
        val of = generation
        movingHere = true
        state = MovesState()
        try {
            val answer = here(wish)
            if (of != generation || answer == null || answer.done) return
            // This TV's reason, else that the device the title is on doesn't
            // answer.
            val trouble = startTroubleOf(answer.reason)
            state = MovesState(said = Failed(from, name, trouble, thisTv = trouble != Trouble.NoAnswer, word = word(from)))
        } finally {
            if (of == generation) movingHere = false
        }
    }
}
