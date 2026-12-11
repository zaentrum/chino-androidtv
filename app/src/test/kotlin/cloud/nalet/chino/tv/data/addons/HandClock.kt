package cloud.nalet.chino.tv.data.addons

/**
 * A clock moved by hand, for the timers a place waits on: nothing runs
 * until [advance] moves time past it, and then in the order of their times.
 * One that [runsCancelled] runs a timer it was told to clear all the same.
 */
internal class HandClock(private val runsCancelled: Boolean = false) : Timers {
    var now = 0L
        private set

    private class Timer(val at: Long, val run: () -> Unit)

    private val pending = mutableListOf<Timer>()

    /** How many timers wait to run. */
    val armed: Int get() = pending.size

    override fun after(ms: Long, run: () -> Unit): Any = Timer(now + ms, run).also { pending += it }

    override fun cancel(handle: Any) {
        if (!runsCancelled) pending.remove(handle)
    }

    /** Moves the clock [ms] on, running each timer due on the way. */
    fun advance(ms: Long) {
        val until = now + ms
        while (true) {
            val next = pending.filter { it.at <= until }.minByOrNull { it.at } ?: break
            pending.remove(next)
            now = next.at
            next.run()
        }
        now = until
    }
}
