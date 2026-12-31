package cloud.nalet.chino.tv.data.devices

import kotlinx.serialization.Serializable

/*
 * The person's other devices as this TV knows them, and what of them is
 * shown: the list the connection brings (`hello`'s devices, `device`,
 * `gone`), which of them the button in the frame is about, and where each
 * one's title is. Pure: OtherDevicesTest runs it on the JVM.
 */

/** Another device of the person's, whole. */
@Serializable
data class OtherDevice(
    val ref: String,
    val name: String? = null,
    val kind: String? = null,
    /** False: it plays and has no connection just now. */
    val connected: Boolean = true,
    /** What it can be asked. */
    val can: List<String> = emptyList(),
    val playing: DevicePlaying? = null,
)

/** What a device plays. Where the server names no title to this account,
 *  [title] is null and so are the ids, the place, the length, the tracks and
 *  the part. */
@Serializable
data class DevicePlaying(
    val session: String? = null,
    val itemId: String? = null,
    val extraId: String? = null,
    val title: String? = null,
    val code: String? = null,
    /** `playing`, `paused` or `loading`. */
    val state: String? = null,
    val positionSec: Double? = null,
    /** How old [positionSec] was as this was written. */
    val ageMs: Double? = null,
    val durationSec: Double? = null,
    val rate: Double? = null,
    val audio: String? = null,
    /** Null is no subtitles. */
    val subtitle: String? = null,
    val volume: Double? = null,
    val muted: Boolean? = null,
    /** `intro`, `recap` or `credits` while that part plays. */
    val part: String? = null,
    val startedAt: String? = null,
) {
    /** The title an ask or a place is about: the extra where it is one, which
     *  has the item id of its film. */
    val titleKey: String? get() = extraId ?: itemId
}

/** The list of the event `hello`, beside the server's time ([DeviceHello]):
 *  this app's own [ref], and every other device there is. */
@Serializable
internal data class HelloDevices(val ref: String? = null, val devices: List<OtherDevice> = emptyList())

/** The event `gone`. */
@Serializable
internal data class DeviceGone(val ref: String)

/** What the connection says of the other devices, in the order it says it. */
internal interface DevicesHeard {
    fun hello(self: String?, devices: List<OtherDevice>)

    fun device(device: OtherDevice)

    fun gone(ref: String)

    /** The connection is over, or none came of the last try. */
    fun down()

    companion object {
        val NONE = object : DevicesHeard {
            override fun hello(self: String?, devices: List<OtherDevice>) = Unit
            override fun device(device: OtherDevice) = Unit
            override fun gone(ref: String) = Unit
            override fun down() = Unit
        }
    }
}

/** A device, and when and as which word it was last heard of: [word] grows
 *  with every word of any device. */
internal data class Known(val device: OtherDevice, val heardAtMs: Long, val word: Long)

/** What a device answered to an ask, shown until it is next heard of. */
internal data class Answered(
    val word: Long,
    val atMs: Long,
    val state: String? = null,
    val positionSec: Double? = null,
    val level: Int? = null,
    val muted: Boolean? = null,
)

/** Why an ask did not do what it asked, where there is a sentence for it. */
internal enum class Trouble { NoAnswer, CannotPlay, NeedsClick, TooManyStreams }

/** A [trouble] to say of [ref], until it is heard of again: [word] is its
 *  last one as the press was made. */
internal data class Notice(val ref: String, val trouble: Trouble, val word: Long)

/** What is pressed and not answered of one device: [seekSec] the place asked
 *  for last, in the title [seekTitle]. */
internal data class Pending(
    val controls: Set<Control> = emptySet(),
    val level: Int? = null,
    val muted: Boolean? = null,
    val seekSec: Int? = null,
    val seekTitle: String? = null,
)

/** Everything the frame's button, the controls and the list are drawn from. */
internal data class RemoteState(
    /** Whose devices these are. */
    val account: String? = null,
    /** This TV's own ref, which names it to a device it asks. */
    val self: String? = null,
    val devices: Map<String, Known> = emptyMap(),
    /** The list is the server's: `hello` came since the app was last in
     *  front, for this account. */
    val told: Boolean = false,
    /** Since when there is no connection to the server; null while there is
     *  one. */
    val downAtMs: Long? = null,
    /** There has been none for ten seconds. */
    val unreachable: Boolean = false,
    /** The device the person chose: in the list, or by moving a title there.
     *  Until it leaves, another choice, another account or the app's closing. */
    val chosen: String? = null,
    /** The device the full controls are about; null while they are closed. */
    val controls: String? = null,
    val answered: Map<String, Answered> = emptyMap(),
    val pending: Map<String, Pending> = emptyMap(),
    val notice: Notice? = null,
    /** The server starts titles on devices and moves them there. */
    val moves: Boolean = false,
    /** The start that is out. */
    val starting: Starting? = null,
    /** What is to be said of a press no controls of its own say anything of. */
    val said: Failed? = null,
    /** The press on a title's page that waits for the chosen device. */
    val waiting: PagePress? = null,
    /** [waiting] still waits for the server's list, not yet for the device. */
    val awaitingList: Boolean = false,
)

/** The device the frame's button is about: the chosen one while it plays,
 *  else the one that began last; none while nothing plays elsewhere, before
 *  the server has told, or without it for ten seconds. */
internal fun RemoteState.elsewhere(): Known? {
    if (!told || unreachable) return null
    val playing = devices.values.filter { it.device.playing != null }
    return playing.firstOrNull { it.device.ref == chosen }
        ?: playing.maxWithOrNull(compareBy<Known> { began(it) }.thenBy { it.device.ref })
}

/** What the frame's button says of its device. */
internal enum class About {
    /** A title is on its way to it. */
    Loading,

    /** It plays. */
    Plays,

    /** It is chosen, and nothing plays elsewhere. */
    Ready,
}

internal data class Button(val ref: String, val about: About)

/** The button in the frame: none while the list is not the server's, or while
 *  there is nothing to say. */
internal fun RemoteState.button(): Button? {
    if (!told || unreachable) return null
    starting?.let { return Button(it.ref, About.Loading) }
    elsewhere()?.let { return Button(it.device.ref, About.Plays) }
    val ready = chosen?.takeIf { moves && it in devices } ?: return null
    return Button(ready, About.Ready)
}

private fun began(known: Known): Long =
    known.device.playing?.startedAt?.let { runCatching { java.time.Instant.parse(it).toEpochMilli() }.getOrNull() } ?: 0L

/** The other devices in the list's order: the one the list is [about] first,
 *  the others by name. */
internal fun RemoteState.listed(about: String? = controls): List<OtherDevice> =
    devices.values.map { it.device }.sortedWith(
        compareByDescending<OtherDevice> { it.ref == about }
            .thenBy { it.name.orEmpty().lowercase() }
            .thenBy { it.name.orEmpty() }
            .thenBy { it.ref },
    )

/** What a device is shown to do, [nowMs]: what it said last, or what it
 *  answered since. */
internal data class Shown(
    val state: String?,
    /** Where its title is, counted on between two reports. */
    val positionSec: Double?,
    val level: Int?,
    val muted: Boolean?,
)

internal fun RemoteState.shown(ref: String, nowMs: Long): Shown? {
    val known = devices[ref] ?: return null
    val playing = known.device.playing ?: return null
    val answer = answered[ref]?.takeIf { it.word == known.word }
    val ask = pending[ref]
    val state = answer?.state ?: playing.state
    val base = answer?.positionSec ?: playing.positionSec
    val position = base?.let {
        val moving = state == "playing"
        // Without a connection to it the place stands where it was told;
        // without one to the server it stands where that went.
        val since = if (!known.device.connected) 0L else {
            ((downAtMs?.let { down -> minOf(down, nowMs) } ?: nowMs) - (answer?.takeIf { a -> a.positionSec != null }?.atMs ?: known.heardAtMs))
                .coerceAtLeast(0L)
        }
        val age = if (answer?.positionSec != null) 0.0 else playing.ageMs ?: 0.0
        val on = if (moving) (age + since) * (playing.rate ?: 1.0) / 1000.0 else 0.0
        (it + on).coerceIn(0.0, playing.durationSec?.takeIf { d -> d > 0 } ?: Double.MAX_VALUE)
    }
    return Shown(
        state = state,
        positionSec = position,
        level = ask?.level ?: answer?.level ?: playing.volume?.toInt(),
        muted = ask?.muted ?: answer?.muted ?: playing.muted,
    )
}

/** What is to be said of a press that came to nothing: a device that didn't
 *  answer and is heard of again takes that away. */
internal fun RemoteState.failed(): Failed? =
    said?.takeIf { it.trouble != Trouble.NoAnswer || devices[it.ref]?.word == it.word }

/** The sentence to say under the controls, where nothing newer than its press
 *  has been heard of the device. */
internal fun RemoteState.trouble(): Trouble? =
    notice?.takeIf { it.ref == controls && devices[it.ref]?.word == it.word }?.trouble
