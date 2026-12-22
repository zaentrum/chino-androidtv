package cloud.nalet.chino.tv.data.addons

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/*
 * A contribution in its place (19.5 and 19.12): its content asked for when
 * the place opens, with the values the place hands over, and the state the
 * read is in - as chino-web's useContributionContent keeps it, apart from
 * the screen so a test drives it on a clock of its own.
 *
 * The read is the account's it was asked for: an answer that comes once
 * another account is active shows nowhere. A place that closed, or asks
 * again, settles nothing with what an earlier read answers; its timers are
 * stopped with it.
 *
 * A page that shows a progress reads again while it is seen (19.8,
 * [readAgainIn]): every 5 seconds while one is on its way, every 30 while all
 * of them wait, one read at a time, the next timed from the end of the one
 * before; never while the app is hidden ([seen]), at once when it is back,
 * and no more once none is on its way.
 */

/** What a screen reader is told once a page read again, and the how-many-th
 *  time it is told something, so that the same words are heard again. */
data class Told(val said: String, val at: Int)

/** The app's timers, on [scope]: each a coroutine that waits. */
class ScopeTimers(private val scope: CoroutineScope) : Timers {
    override fun after(ms: Long, run: () -> Unit): Any = scope.launch {
        delay(ms)
        run()
    }

    override fun cancel(handle: Any) {
        (handle as? Job)?.cancel()
    }
}

/**
 * What a place shows of a contribution, and its reads: [open] asks, [retry]
 * asks again ("try again"), [close] stops everything - the place went.
 * [account] is the account active now, as the screen knows it, asking
 * nothing; [read] reads the content for an account, with its bearer, or
 * gives null where that account isn't the one active any more: then nothing
 * is asked.
 */
class ContentPlace(
    private val scope: CoroutineScope,
    private val timers: Timers,
    private val place: Place,
    private val account: () -> String?,
    private val read: suspend (account: String) -> ContentRead?,
) {
    private var contentRead: ContentRead = ContentRead.Loading
    private var waited = false
    private var stopRead: (() -> Unit)? = null
    private var stopBlocks: (() -> Unit)? = null

    // Whether the screen is seen, and was hidden since; whether a read is
    // under way; and the timer of the next read while something is on its way.
    private var isSeen = false
    private var hidden = false
    private var reading = false
    private var next: Any? = null

    private val _told = MutableStateFlow(Told("", 0))

    /** What a screen reader is told once a page read again ([toldOnRead]). */
    val told: StateFlow<Told> = _told.asStateFlow()

    /** How soon what shows is read again; null for never. */
    private fun pace(): Long? {
        if (place != Place.Page) return null
        val content = (contentRead as? ContentRead.Answered)?.content ?: return null
        return readAgainIn(thingsOf(content))
    }

    private fun disarm() {
        next?.let(timers::cancel)
        next = null
    }

    private fun arm() {
        disarm()
        if (!isSeen || reading) return
        val ms = pace() ?: return
        next = timers.after(ms) {
            next = null
            readAgain()
        }
    }

    /** The screen is seen, or hidden: not in front, or the TV's screen off. */
    fun seen(now: Boolean) {
        if (now == isSeen) return
        isSeen = now
        if (!now) {
            hidden = true
            disarm()
            return
        }
        val back = hidden
        hidden = false
        // Back in front it reads at once, where it reads again at all.
        if (back && !reading && pace() != null) readAgain() else arm()
    }

    private val _shown = MutableStateFlow<Shown>(Shown.Nothing)

    /** What the place shows now (19.12). */
    val shown: StateFlow<Shown> = _shown.asStateFlow()

    private fun show() {
        _shown.value = shownFor(place, contentRead, waited)
    }

    /** Asks for the content: the place loads, a page's blocks after 0.4
     *  seconds, then what the read came to. */
    fun open() {
        close()
        contentRead = ContentRead.Loading
        waited = false
        show()
        _told.value = Told("", _told.value.at)
        val askedFor = account() ?: return
        reading = true
        stopBlocks = blocksAfter(timers, BLOCKS_AFTER_MS) {
            waited = true
            show()
        }
        stopRead = askContent(scope, place, timers, read = { read(askedFor) ?: ContentRead.Loading }) { r ->
            reading = false
            // Another account active meanwhile: its answer shows nowhere.
            if (account() != askedFor) return@askContent
            // Answered: the blocks' timer has nothing left to do.
            stopBlocks?.invoke()
            stopBlocks = null
            contentRead = r
            show()
            arm()
        }
    }

    /** "try again": asked once more. */
    fun retry() = open()

    /**
     * Asked again after an action the addon took, and while something is on
     * its way, keeping what shows until
     * the new answer is in: the new answer, or that the contribution is
     * gone, shows; a read that failed changes nothing ([afterReread]). An
     * answer that comes once another account is active shows nowhere.
     */
    fun readAgain() {
        val askedFor = account() ?: return
        disarm()
        stopRead?.invoke()
        reading = true
        stopRead = askContent(scope, place, timers, read = { read(askedFor) ?: ContentRead.Loading }) { r ->
            reading = false
            if (account() != askedFor) return@askContent
            val before = contentRead
            contentRead = followedFrom(before, afterReread(before, r))
            tell(before, contentRead)
            show()
            arm()
        }
    }

    /** [after], a list's rows in it followed from those of [before]. */
    private fun followedFrom(before: ContentRead, after: ContentRead): ContentRead {
        val was = (before as? ContentRead.Answered)?.content as? ContributionContent.ListOf ?: return after
        val now = (after as? ContentRead.Answered)?.content as? ContributionContent.ListOf ?: return after
        if (now === was) return after
        return ContentRead.Answered(now.copy(followed = followRows(was.followed, now.items)))
    }

    private fun tell(before: ContentRead, after: ContentRead) {
        if (place != Place.Page || before !is ContentRead.Answered || after !is ContentRead.Answered) return
        val said = toldOnRead(thingsOf(before.content), thingsOf(after.content))
        if (said.isNotEmpty()) _told.value = Told(said.joinToString(". "), _told.value.at + 1)
    }

    /** The place went, or asks for other values: nothing answered after it
     *  settles it, and its timers stop. */
    fun close() {
        stopRead?.invoke()
        stopRead = null
        stopBlocks?.invoke()
        stopBlocks = null
        disarm()
        reading = false
    }
}
