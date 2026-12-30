package cloud.nalet.chino.tv.ui.devices

import cloud.nalet.chino.tv.data.devices.Ask
import cloud.nalet.chino.tv.data.devices.Control
import cloud.nalet.chino.tv.data.devices.OtherDevice
import cloud.nalet.chino.tv.data.devices.RemoteState
import cloud.nalet.chino.tv.data.devices.shown

/*
 * What the full controls draw and ask, of one device and the state of the
 * connections. Pure: ControlsViewTest runs it on the JVM.
 */

/** A step of back and forward, and of the level. */
internal const val STEP_SECONDS = 10
internal const val LEVEL_STEP = 10

internal data class ControlsView(
    val ref: String,
    /** The title an ask is tied to. */
    val titleKey: String?,
    /** The device is paused: the button says play. */
    val paused: Boolean,
    /** Every button but close and devices does nothing. */
    val off: Boolean,
    val devicesOff: Boolean,
    val canToggle: Boolean,
    val previous: Boolean,
    val back: Boolean,
    val forward: Boolean,
    val next: Boolean,
    val stop: Boolean,
    /** The part a skip would leave: `intro` or `recap`. */
    val skip: String?,
    /** The menus' button is there; [tracksRead]: and their rows are. */
    val tracks: Boolean,
    val tracksRead: Boolean,
    val volume: Boolean,
    /** The level and whether the sound is off, as they will be once what is
     *  asked is done. */
    val level: Int,
    val muted: Boolean,
    val positionSec: Double?,
    val durationSec: Double?,
    /** The seek bar is there, this long: also while the list is not the
     *  server's, when it says no place. */
    val barSec: Double?,
    /** Left and right on the seek bar ask with `seek`: the device steps no
     *  other way. */
    val seeks: Boolean,
    val busy: Set<Control>,
) {
    /** Whether left and right on the seek bar do anything. */
    val steps: Boolean get() = back || forward || seeks
}

/** [device] with [title] as it is known, [state]'s connections and asks.
 *  [blank]: the list is not the server's any more, so nothing of the title is
 *  drawn - every button stays where it was, off. */
internal fun controlsView(
    state: RemoteState,
    device: OtherDevice,
    title: RemoteTitle,
    nowMs: Long,
    blank: Boolean = false,
): ControlsView {
    val playing = device.playing
    val shown = if (blank) null else state.shown(device.ref, nowMs)
    val can = device.can.toSet()
    val paused = (shown?.state ?: playing?.state) == "paused"
    val level = shown?.level ?: playing?.volume?.toInt()
    val length = playing?.durationSec?.takeIf { it > 0 && playing.positionSec != null }
    val duration = length?.takeIf { !blank }
    val off = blank || !device.connected || state.unreachable
    val part = playing?.part?.takeIf { it == "intro" || it == "recap" }
    // A place that is asked for and not answered yet is where the next step
    // starts from, and where the bar stands.
    val asked = state.pending[device.ref]?.takeIf { it.seekTitle == playing?.titleKey }?.seekSec
    return ControlsView(
        ref = device.ref,
        titleKey = playing?.titleKey,
        paused = paused,
        off = off,
        devicesOff = blank || state.unreachable,
        canToggle = if (paused) "play" in can else "pause" in can,
        previous = "previous" in can && title.hasPrevious,
        back = "back" in can,
        forward = "forward" in can,
        next = "next" in can && title.hasNext,
        stop = "stop" in can,
        skip = part.takeIf { "skip" in can },
        tracks = ("audio" in can || "subtitles" in can) && title.hasTracks,
        tracksRead = ("audio" in can && title.audio.isNotEmpty()) || ("subtitles" in can && title.subtitles != null),
        volume = "volume" in can && playing?.volume != null,
        level = level ?: 0,
        muted = (shown?.muted ?: playing?.muted) == true,
        positionSec = if (blank) null else asked?.toDouble() ?: shown?.positionSec,
        durationSec = duration,
        barSec = length,
        // A place in a title of no told length isn't offered.
        seeks = "back" !in can && "forward" !in can && "seek" in can && length != null,
        busy = state.pending[device.ref]?.controls.orEmpty(),
    )
}

internal fun ControlsView.toggle(): Ask = Ask(Control.Toggle, if (paused) "play" else "pause")

/** A step of ten seconds, back with -1 and forward with 1; null where the
 *  device can't. */
internal fun ControlsView.step(direction: Int): Ask? {
    if (direction < 0 && back) return Ask(Control.Back, "back", titleKey)
    if (direction > 0 && forward) return Ask(Control.Forward, "forward", titleKey)
    val at = positionSec ?: return null
    val length = durationSec ?: return null
    if (!seeks) return null
    val to = (at.toInt() + direction * STEP_SECONDS).coerceIn(0, length.toInt())
    return Ask(Control.Seek, "seek", titleKey, positionSec = to)
}

/** A step of the level. While it is muted a step up is one over the level
 *  the person set last, where the device hasn't said it yet, else the
 *  device's, and brings the sound back; a step down asks nothing: an ask has
 *  a level or `muted`, never both. */
internal fun ControlsView.levelStep(direction: Int): Ask? {
    val to = if (muted) {
        if (direction < 0) return null
        (level + LEVEL_STEP).coerceAtMost(100)
    } else {
        (level + direction * LEVEL_STEP).coerceIn(0, 100).takeIf { it != level } ?: return null
    }
    return Ask(Control.Volume, "volume", level = to)
}

internal fun ControlsView.mute(): Ask = Ask(Control.Mute, "volume", muted = !muted)

internal fun ControlsView.skipAsk(): Ask? = skip?.let { Ask(Control.Skip, "skip", titleKey, part = it) }

internal fun ControlsView.previousEpisode(): Ask = Ask(Control.Previous, "previous", titleKey)

internal fun ControlsView.nextEpisode(): Ask = Ask(Control.Next, "next", titleKey)

internal fun ControlsView.stopAsk(): Ask = Ask(Control.Stop, "stop")
