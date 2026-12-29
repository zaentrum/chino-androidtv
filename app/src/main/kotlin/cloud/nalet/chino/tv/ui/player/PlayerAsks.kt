package cloud.nalet.chino.tv.ui.player

import android.net.Uri
import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.hls.HlsManifest
import cloud.nalet.chino.tv.data.devices.AskAnswer
import cloud.nalet.chino.tv.data.devices.AskedPlayer
import cloud.nalet.chino.tv.data.devices.AskedPlayers
import cloud.nalet.chino.tv.data.devices.DeviceAsk

/** What a player that is up does of another device's asks, and where it
 *  stands: set for as long as there is one. */
internal class UpPlayer {
    var obey: (suspend (DeviceAsk, () -> Boolean) -> AskAnswer?)? = null
    var positionSec: () -> Int? = { null }
}

/**
 * The player's screen is the one asked for as long as it is up (section
 * 14.7.6). **stop** leaves it, whatever it shows, as the remote's Stop does;
 * everything else is [up]'s. Where no player is up the answer says why: the
 * limit, a stream that was stopped, a title that isn't there, or just "not
 * now" - an ask is no way around any of them.
 */
@Composable
internal fun TakesAsks(
    players: AskedPlayers,
    up: UpPlayer,
    viewModel: PlayerViewModel,
    onClose: (() -> Unit)?,
    isOnTop: () -> Boolean,
) {
    val close by rememberUpdatedState(onClose)
    val onTop by rememberUpdatedState(isOnTop)
    DisposableEffect(players, viewModel) {
        val screen = AskedPlayer { ask, late ->
            val does = up.obey
            when {
                !onTop() -> AskAnswer.NOT_NOW
                ask.what == "stop" -> close?.let { leave ->
                    val at = up.positionSec()
                    leave()
                    AskAnswer.done(positionSec = at)
                } ?: AskAnswer.NOT_NOW
                does != null -> does(ask, late)
                else -> AskAnswer.refused(viewModel.whyNoPlayer())
            }
        }
        players.take(screen)
        onDispose { players.leave(screen) }
    }
}

/** Why there is no player to do an ask with. */
private fun PlayerViewModel.whyNoPlayer(): String {
    val state = state.value
    return when {
        playingElsewhere.value != null -> "too_many_streams"
        state is PlayerUiState.StreamStopped -> "session_ended"
        state is PlayerUiState.NotAvailable -> "title_not_found"
        state is PlayerUiState.Error && state.cause == StopCause.Removed -> "title_not_found"
        else -> "not_now"
    }
}

/** The state a player is in, as a beat and an answer name it. One at its end
 *  stands: it is paused, whatever it was told to do. */
internal fun stateOf(player: Player): String = when {
    !player.playWhenReady || player.playbackState == Player.STATE_ENDED -> "paused"
    player.playbackState == Player.STATE_BUFFERING || player.playbackState == Player.STATE_IDLE -> "loading"
    else -> "playing"
}

/**
 * A rendition as every player of the title names it (`/play/info`'s
 * `rendition`: "a0", "audio/1", "s0"): the folder of its playlist beside the
 * master. [formatId] is the Media3 track's, which side-loaded subtitles put a
 * number in front of. Null for one with no playlist of its own.
 */
@androidx.annotation.OptIn(UnstableApi::class)
internal fun renditionName(player: Player, formatId: String?): String? {
    val master = (player.currentManifest as? HlsManifest)?.multivariantPlaylist ?: return null
    val id = formatId ?: return null
    val rendition = (master.audios + master.subtitles)
        .firstOrNull { it.format.id == id || it.format.id == id.substringAfter(':') } ?: return null
    val beside = Uri.parse(master.baseUri).path?.substringBeforeLast('/') ?: return null
    val playlist = rendition.url?.path ?: return null
    if (!playlist.startsWith("$beside/")) return null
    return playlist.removePrefix("$beside/").substringBeforeLast('/', "").ifEmpty { null }
}

/** A sender's name as the line over the controls shows it: cut after 32
 *  characters. */
internal fun shownName(name: String): String =
    if (name.codePointCount(0, name.length) <= NAME_SHOWN) {
        name
    } else {
        name.substring(0, name.offsetByCodePoints(0, NAME_SHOWN)) + "…"
    }

private const val NAME_SHOWN = 32

/** How long the next title's player takes over the "from" of the ask that
 *  opened it. */
private const val FROM_CARRIED_MS = 20_000L

/** Who asked for the next or the previous title, held for the player that
 *  shows that title for that account. */
internal object CarriedFrom {
    private class Held(val from: String, val itemId: String, val accountId: String?, val at: Long)

    private var held: Held? = null

    /** [from] is empty where the ask named nobody. */
    fun hold(from: String, itemId: String, accountId: String?) {
        held = Held(from, itemId, accountId, SystemClock.elapsedRealtime())
    }

    /** Who asked for [itemId], played for [accountId]: taken once, and null
     *  for any other title or account. */
    fun take(itemId: String, accountId: String?): String? {
        val mine = held?.takeIf { it.itemId == itemId && it.accountId == accountId } ?: return null
        held = null
        return mine.from.takeIf { SystemClock.elapsedRealtime() - mine.at < FROM_CARRIED_MS }
    }
}
