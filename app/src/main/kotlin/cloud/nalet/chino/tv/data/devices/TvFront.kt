package cloud.nalet.chino.tv.data.devices

/**
 * Whether the TV's app can be seen and used just now: a title is started here
 * from another device only then. The activity is resumed and its window has the
 * focus, the screen is on and no screen saver covers it. A box that isn't told
 * when its TV is switched off or shows another input can't tell.
 *
 * Said by the activity and the app, asked on the main thread.
 */
class TvFront(
    /** The screen is on (PowerManager.isInteractive). */
    private val interactive: () -> Boolean,
) {
    var resumed = false
    var focused = false
    var dreaming = false

    fun canStart(): Boolean = resumed && focused && !dreaming && interactive()
}

/**
 * The dialogs of the app's own that ask something and are on the screen: a
 * title is not started over one. A menu inside a page asks nothing.
 */
object AskingDialogs {
    private var count = 0

    val up: Boolean get() = count > 0

    /** A dialog came up; the returned call is its going. */
    fun shown(): () -> Unit {
        count++
        var gone = false
        return {
            if (!gone) count--
            gone = true
        }
    }
}
