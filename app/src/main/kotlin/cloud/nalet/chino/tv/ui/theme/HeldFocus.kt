package cloud.nalet.chino.tv.ui.theme

import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type

/**
 * Where a screen keeps the focus while what is to have it isn't drawn yet -
 * an addon's page while its list or its content loads: on an item the
 * screen holds it on, so that something has the focus at every moment and
 * the ring shows where an arrow starts from. Once the screen draws what is
 * to have it, it gives it on - only where the person hasn't moved it since.
 *
 * The person moves the focus with the remote's arrows, with Tab on a
 * connected keyboard, and by what a screen says is a move of theirs
 * ([moveByPerson]): one after which the item the screen put the focus on has
 * it no more - or before the screen put it anywhere - is a move, and from
 * then on the screen gives the focus nowhere - it stays where the person put
 * it - until nothing on the screen has it, or the screen puts it somewhere
 * itself. A focus that went elsewhere without one of them - the item that
 * had it gone from the screen - is no move of the person's. Put
 * [Modifier.holdsFocus] on the screen's outermost part.
 */
@Stable
class HeldFocus {
    // The item the screen put the focus on last; null for none yet.
    private var at: FocusRequester? = null
    private var moved = false
    internal var screenHas = false

    /** Hears that the person moved the focus. */
    var onMoved: (() -> Unit)? = null

    /** Whether the screen may give the focus on: nothing on it has the focus,
     *  or the person hasn't moved it since the screen put it. */
    fun mayGive(): Boolean = !screenHas || !moved

    /** Gives the focus to [target] - over the next [frames] frames until it
     *  is laid out - where the screen may ([mayGive]); true once it has it. */
    suspend fun give(target: FocusRequester, frames: Int = 4): Boolean {
        if (!mayGive()) return false
        return put(target, frames)
    }

    /** Puts the focus on [target] whatever the person did: what the screen
     *  itself was asked for - the focus coming back from a menu to the row
     *  that opened it. True once it has it. */
    suspend fun put(target: FocusRequester, frames: Int = 4): Boolean {
        if (!requestSoon(target, frames)) return false
        at = target
        moved = false
        return true
    }

    /** The person sends the focus to [target] by a way that is no key the
     *  screen hears: the on-screen keyboard's search key. A move of theirs
     *  where the focus leaves the item the screen put it on; with nowhere to
     *  go it moves nothing. */
    fun moveByPerson(target: FocusRequester?) {
        runCatching { target?.requestFocus() }
        afterMove()
    }

    /** The person pressed a key that moves the focus, or sent it on: where it
     *  left the item the screen put it on, or the screen put it nowhere yet,
     *  they moved it. */
    internal fun afterMove() {
        if (moved || at?.hasFocus() == true) return
        moved = true
        onMoved?.invoke()
    }

    /** The screen carries the focus the person put on an item along with
     *  it, as the item goes elsewhere on the screen: it may give it on. */
    fun carry() {
        moved = false
    }
}

/** A screen's [HeldFocus]. */
@Composable
fun rememberHeldFocus(): HeldFocus = remember { HeldFocus() }

/** The screen whose focus [held] keeps: whether anything on it has the
 *  focus, and the keys pressed on it that move the focus - the remote's
 *  arrows and Tab - each looked at once the focus has moved with it. */
fun Modifier.holdsFocus(held: HeldFocus): Modifier = this
    .onFocusChanged { held.screenHas = it.hasFocus }
    .onPreviewKeyEvent { e ->
        if (e.type == KeyEventType.KeyDown && e.key in MOVES) {
            // The focus moves after the key is handed down, on this pass.
            mainThread.post { held.afterMove() }
        }
        false
    }

private val mainThread = Handler(Looper.getMainLooper())

/** The keys that move the focus: not a number or a media key. */
private val MOVES = setOf(Key.DirectionUp, Key.DirectionDown, Key.DirectionLeft, Key.DirectionRight, Key.Tab)

/** Whether the item of this requester has the focus now: it takes the focus
 *  captured only where it has it, and is let go at once. */
private fun FocusRequester.hasFocus(): Boolean = runCatching {
    captureFocus().also { if (it) freeFocus() }
}.getOrDefault(false)
