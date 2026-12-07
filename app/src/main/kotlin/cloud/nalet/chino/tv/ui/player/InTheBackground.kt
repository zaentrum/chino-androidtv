package cloud.nalet.chino.tv.ui.player

import android.content.Context
import android.content.ContextWrapper
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.media3.common.C
import androidx.media3.common.Player
import kotlinx.coroutines.delay

/** How often the place is saved while the title plays in front. */
internal const val SAVE_EVERY_MS = 10_000L

/**
 * The player while the app is in the background (issue 24): the remote's
 * Home key, or another app opened over this one - the activity's stop, not
 * the screen's, which leaving the player stops too. The TV app has no sound
 * in the background (section 11.2.5), and the player saves the place as the
 * app goes there (section 11.7):
 *
 * - As the activity stops, the screen hears of it ([onHidden]: the quality
 *   reports say so and go), the player pauses, and the place is saved
 *   ([save], in seconds: the position and the length).
 * - Coming back shows the same player, paused where it was: nothing starts
 *   it again but the person.
 * - A player that comes while the app is in the background - the one up
 *   rebuilt, as the recovery from an error rebuilds it - is paused as it
 *   comes.
 * - While the app is in front the place is saved every [SAVE_EVERY_MS], as
 *   before; not while it is in the background, where nobody watches and the
 *   stop saved it.
 *
 * A player that stays hidden is not released, after a while either. Coming
 * back within half an hour shows it as it was, paused at its frame with what
 * it has buffered; released, it would have to be built again and load its
 * stream anew - an on-the-fly title asks chino-stream for its transcode
 * again - and the person would come back to "Preparing…" where they left a
 * picture. Coming back later, the app starts again at the library
 * (ChinoTvNavHost's idle reset), and the player goes with its screen. What
 * it holds meanwhile Android can take back itself: a hardware decoder the
 * app in front needs, and the whole process where memory runs short. The
 * place is saved as the app stops, so neither loses it.
 *
 * Zap's player takes the same turn (issue 28) with nothing to save: Zap
 * keeps no place (ZapViewModel), so it gives no [save], and nothing is saved
 * as the app stops or while it is in front.
 */
@Composable
internal fun PlayerInTheBackground(
    player: Player,
    onHidden: () -> Unit = {},
    save: ((positionSec: Int, durationSec: Int) -> Unit)? = null,
) {
    val context = LocalContext.current
    val activity = remember(context) { context.lifecycleOwner() }
    val hidden by rememberUpdatedState(onHidden)
    val saveNow by rememberUpdatedState(save)
    DisposableEffect(activity, player) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                hidden()
                player.pause()
                saveNow?.place(player)
            }
        }
        val lifecycle = activity?.lifecycle
        lifecycle?.addObserver(observer)
        if (lifecycle != null && !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) player.pause()
        onDispose { lifecycle?.removeObserver(observer) }
    }
    if (save != null) LaunchedEffect(player) {
        while (true) {
            delay(SAVE_EVERY_MS)
            if (activity?.lifecycle?.currentState?.isAtLeast(Lifecycle.State.STARTED) != false) saveNow?.place(player)
        }
    }
}

/** [player]'s place, in seconds, given to this save where it has one. */
private fun ((Int, Int) -> Unit).place(player: Player) {
    val pos = (player.currentPosition / 1000L).toInt()
    val dur = (player.duration.takeIf { it != C.TIME_UNSET } ?: 0).let { (it / 1000L).toInt() }
    if (pos > 0) this(pos, dur)
}

/** The activity of this context: the app's, which the Home key stops. The
 *  screen's own lifecycle stops as it is left, too. */
private fun Context.lifecycleOwner(): LifecycleOwner? =
    generateSequence(this) { (it as? ContextWrapper)?.baseContext }
        .filterIsInstance<LifecycleOwner>()
        .firstOrNull()
