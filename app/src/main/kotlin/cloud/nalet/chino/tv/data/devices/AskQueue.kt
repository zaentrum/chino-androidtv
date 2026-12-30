package cloud.nalet.chino.tv.data.devices

/*
 * What is asked of one other device, and in what order: one ask out at a
 * time, the next one when its answer is there (people.md, A person's own
 * devices). Pure: AskQueueTest runs it on the JVM, a random run against a
 * model of its own included.
 */

/** What was pressed. Each has its own loader. */
internal enum class Control {
    Toggle, Back, Forward, Previous, Next, Stop, Skip, Seek, Audio, Subtitles, Volume, Mute;

    /** A step of 10 seconds: each press waits its turn. */
    val step: Boolean get() = this == Back || this == Forward

    /** Goes out next, before what waits. */
    val urgent: Boolean get() = this == Stop || this == Next || this == Previous || this == Toggle || this == Mute

    /** Waits behind what is neither a step nor a track. */
    val slow: Boolean get() = step || this == Audio || this == Subtitles
}

/** One ask, as it was pressed. */
internal data class Ask(
    val control: Control,
    /** The ask's `do`. */
    val does: String,
    /** The title it is about ([DevicePlaying.titleKey]): it isn't sent where
     *  the device plays another as its turn comes. Null where it is about the
     *  device, whatever it plays. */
    val title: String? = null,
    val positionSec: Int? = null,
    val part: String? = null,
    /** `audio` and `subtitles`: the track's name; null is no subtitles. */
    val track: String? = null,
    val level: Int? = null,
    val muted: Boolean? = null,
    /** A 5.1 track's stereo twin, asked once where the track is refused with
     *  `cannot_play`. */
    val twin: String? = null,
    /** The device's last word as this was pressed. */
    val word: Long = 0L,
    /** A mute pressed after a level that was not answered yet: the sound is
     *  one thing, so it stays wherever the level does, behind it. */
    val behindLevel: Boolean = false,
)

/** How an ask ended. */
internal enum class Outcome {
    Done,
    NoAnswer,
    CannotPlay,
    NeedsClick,

    /** Refused, with nothing to say of it: `not_now`, or too many asks. */
    Refused,
}

/** Presses on back and forward that wait, at most. */
internal const val STEPS_WAITING = 10

/** A level goes out no more often than this: two a second. */
internal const val LEVEL_EVERY_MS = 500L

/** What the queue does next. */
internal sealed interface Turn {
    data class Send(val ask: Ask) : Turn

    /** Only a level waits, and it is too soon for it. */
    data class Wait(val ms: Long) : Turn

    data object None : Turn
}

internal class AskQueue {
    var out: Ask? = null
        private set
    private val waiting = ArrayList<Ask>()
    private var levelAt: Long? = null

    /** The twin of the ask that is out is not to be asked any more. */
    private var noTwin = false

    fun busy(control: Control): Boolean = out?.control == control || waiting.any { it.control == control }

    /** The newest ask of this control: the one that waits, else the one out. */
    fun latest(control: Control): Ask? =
        waiting.lastOrNull { it.control == control } ?: out?.takeIf { it.control == control }

    val controls: Set<Control> get() = (listOfNotNull(out) + waiting).mapTo(HashSet()) { it.control }

    /** The level as it is asked for, the newest; and whether the sound is off
     *  once what is out and waits is done. Null where neither says. */
    fun sound(): Pair<Int?, Boolean?> {
        var level: Int? = null
        var muted: Boolean? = null
        for (ask in listOfNotNull(out) + waiting) {
            ask.level?.let {
                level = it
                if (it > 0) muted = false
            }
            ask.muted?.let { muted = it }
        }
        return level to muted
    }

    /**
     * A press. Stop, next and previous drop all that waits but the sound;
     * they and play or pause go out next, and mute too unless a level waits:
     * then behind it, as they were pressed. A place and skip drop the steps
     * and the place that wait. A level takes the place of a level and of a
     * mute that wait. Back and forward each wait their turn, ten at most.
     * Every other button does nothing again until it is answered. False where
     * the press is dropped.
     */
    fun press(ask: Ask): Boolean {
        val control = ask.control
        when {
            control.step -> {
                if (waiting.count { it.control.step } >= STEPS_WAITING) return false
                waiting.add(ask)
            }
            control == Control.Seek -> {
                waiting.removeAll { it.control.step || it.control == Control.Seek }
                beforeSlow(ask)
            }
            control == Control.Volume -> {
                waiting.removeAll { it.control == Control.Volume || it.control == Control.Mute }
                beforeSlow(ask)
            }
            busy(control) -> return false
            control == Control.Mute -> {
                val level = waiting.indexOfLast { it.control == Control.Volume }
                val mute = ask.copy(behindLevel = level >= 0 || out?.control == Control.Volume)
                if (level >= 0) waiting.add(level + 1, mute) else afterUrgent(mute)
            }
            control == Control.Skip -> {
                waiting.removeAll { it.control.step || it.control == Control.Seek }
                beforeSlow(ask)
            }
            control == Control.Stop || control == Control.Next || control == Control.Previous -> {
                keepSound()
                noTwin = true
                waiting.add(0, ask)
            }
            control.urgent -> afterUrgent(ask)
            else -> waiting.add(ask)
        }
        return true
    }

    /** Behind what else goes out next, and before the rest: a mute that waits
     *  with the level is of the rest. */
    private fun afterUrgent(ask: Ask) {
        val at = waiting.indexOfFirst { !it.control.urgent || it.behindLevel }
        if (at < 0) waiting.add(ask) else waiting.add(at, ask)
    }

    private fun beforeSlow(ask: Ask) {
        val at = waiting.indexOfFirst { it.control.slow }
        if (at < 0) waiting.add(ask) else waiting.add(at, ask)
    }

    /** What goes out now, the device playing [title], in [state], [muted]. */
    fun turn(nowMs: Long, title: String?, state: String?, muted: Boolean?): Turn {
        if (out != null) return Turn.None
        drop(title, state, muted)
        val wait = levelAt?.let { it + LEVEL_EVERY_MS - nowMs } ?: 0L
        // A level a mute waits behind goes without the rest of its half
        // second.
        val muteWaits = waiting.any { it.control == Control.Mute && it.behindLevel }
        val at = waiting.indexOfFirst { it.control != Control.Volume || wait <= 0L || muteWaits }
        if (at < 0) return if (waiting.isEmpty()) Turn.None else Turn.Wait(wait)
        val ask = waiting.removeAt(at)
        out = ask
        noTwin = false
        if (ask.control == Control.Volume) levelAt = nowMs
        return Turn.Send(ask)
    }

    /** The answer to the ask that is out. True where its twin goes out in its
     *  place: then there is nothing to say of this answer. */
    fun answered(outcome: Outcome): Boolean {
        val ask = out ?: return false
        out = null
        when (outcome) {
            Outcome.Done -> Unit
            // Nothing that waited happens later; the sound last set does.
            Outcome.NoAnswer -> keepSound()
            else -> waiting.removeAll { it.control.step }
        }
        val twin = ask.twin
        if (outcome != Outcome.CannotPlay || twin == null || noTwin) return false
        // Of the tracks it goes first; what may not wait longer than one
        // answer goes before it.
        beforeSlow(ask.copy(track = twin, twin = null))
        return true
    }

    /** A word of the device: what it plays now. */
    fun heard(title: String?, state: String?, muted: Boolean?) {
        drop(title, state, muted)
        if (out?.title != null && out?.title != title) noTwin = true
    }

    /** What is about another title, and a play, pause or mute the device says
     *  is so already: that one would undo what somebody did there since. */
    private fun drop(title: String?, state: String?, muted: Boolean?) {
        // While a level is ahead of a mute, out or waiting, it is not measured
        // against what is so now: the level brings the sound back.
        val levelAhead = busy(Control.Volume)
        waiting.removeAll {
            (it.title != null && it.title != title) ||
                (it.control == Control.Toggle && it.does == "play" && state == "playing") ||
                (it.control == Control.Toggle && it.does == "pause" && state == "paused") ||
                (it.control == Control.Mute && !levelAhead && it.muted == muted)
        }
    }

    private fun keepSound() {
        waiting.removeAll { it.control != Control.Volume && !it.behindLevel }
    }

    /** The controls were closed: what waits is left, the sound set still goes
     *  out. */
    fun closed() {
        keepSound()
        noTwin = true
    }

    /** No connection to the device, or to the server: nothing waits. */
    fun lost() {
        waiting.clear()
        noTwin = true
    }

    val idle: Boolean get() = out == null && waiting.isEmpty()
}
