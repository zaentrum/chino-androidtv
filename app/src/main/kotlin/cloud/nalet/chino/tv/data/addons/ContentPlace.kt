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
 */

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
        val askedFor = account() ?: return
        stopBlocks = blocksAfter(timers, BLOCKS_AFTER_MS) {
            waited = true
            show()
        }
        stopRead = askContent(scope, place, timers, read = { read(askedFor) ?: ContentRead.Loading }) { r ->
            // Another account active meanwhile: its answer shows nowhere.
            if (account() != askedFor) return@askContent
            // Answered: the blocks' timer has nothing left to do.
            stopBlocks?.invoke()
            stopBlocks = null
            contentRead = r
            show()
        }
    }

    /** "try again": asked once more. */
    fun retry() = open()

    /**
     * Asked again after an action the addon took, keeping what shows until
     * the new answer is in: the new answer, or that the contribution is
     * gone, shows; a read that failed changes nothing ([afterReread]). An
     * answer that comes once another account is active shows nowhere.
     */
    fun readAgain() {
        val askedFor = account() ?: return
        stopRead?.invoke()
        stopRead = askContent(scope, place, timers, read = { read(askedFor) ?: ContentRead.Loading }) { r ->
            if (account() != askedFor) return@askContent
            contentRead = afterReread(contentRead, r)
            show()
        }
    }

    /** The place went, or asks for other values: nothing answered after it
     *  settles it, and its timers stop. */
    fun close() {
        stopRead?.invoke()
        stopRead = null
        stopBlocks?.invoke()
        stopBlocks = null
    }
}
