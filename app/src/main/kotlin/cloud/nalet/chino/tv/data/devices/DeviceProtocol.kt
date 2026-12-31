package cloud.nalet.chino.tv.data.devices

import cloud.nalet.chino.tv.data.play.PlayDevice
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

/** What this app can be asked: the body says it as it connects. Volume is not
 *  among it - the TV's volume belongs to its own remote. */
internal val DEVICE_CAN = listOf(
    "play", "pause", "seek", "back", "forward", "skip", "next", "previous", "audio", "subtitles", "stop",
)

/** The same where the server starts a title on a device and moves one there
 *  ([moves]). */
internal fun deviceCan(moves: Boolean): List<String> = if (moves) DEVICE_CAN + listOf("start", "handover") else DEVICE_CAN

/** `POST /v1/me/devices/connect`: who connects, whether it shows on the
 *  account's other devices, and what it can be asked. */
@Serializable
data class ConnectDevice(
    val device: PlayDevice,
    val client: String,
    val shown: Boolean,
    val can: List<String>,
)

/** What another device asks of this one (the event `ask`). */
@Serializable
data class DeviceAsk(
    val id: String,
    /** The asking device's name; null where it keeps no connection. */
    val from: String? = null,
    /** The server's time, in milliseconds, after which it no longer holds. */
    val until: Long? = null,
    @SerialName("do") val what: String,
    /** `seek`: where to. `start`: where to begin; none is the title's own
     *  saved place. */
    val positionSec: Int? = null,
    /** `skip`: the part it means - a late one skips nothing else. */
    val part: String? = null,
    /** `audio` and `subtitles`: the track, as the title's tracks are named;
     *  none is no subtitles. */
    val track: String? = null,
    /** `start` and `handover`: the title, or one of its extras. */
    val itemId: String? = null,
    val extraId: String? = null,
    /** `start`: the audio track; none is this device's own choice. */
    val audio: String? = null,
    /** `start`: with [subtitleSaid], none is no subtitles; else this device's
     *  own choice. */
    val subtitle: String? = null,
    /** `start`: the title is to stand. */
    val paused: Boolean? = null,
    /** `start`: the play session to take over. */
    val session: String? = null,
    /** Whether the ask names a subtitle at all: it may name none, by null. */
    @Transient val subtitleSaid: Boolean = false,
    /** [until] by this app's clock, set as the ask arrives; null where it
     *  can't be told. */
    @Transient val endsAtMs: Long? = null,
)

/** The answer to an ask: the state after it, or why it could not be. */
@Serializable
data class AskAnswer(
    val done: Boolean,
    val state: String? = null,
    val positionSec: Int? = null,
    val reason: String? = null,
) {
    companion object {
        fun done(state: String? = null, positionSec: Int? = null) = AskAnswer(true, state, positionSec)
        fun refused(reason: String) = AskAnswer(false, reason = reason)

        /** It can't be done just now. */
        val NOT_NOW = refused("not_now")
    }
}

/** The first event of a connection: [arrived] is the server's time as the
 *  request for it arrived. */
@Serializable
internal data class DeviceHello(val arrived: Long? = null)

/** One thing a `text/event-stream` said. */
internal sealed interface Said {
    data class Event(val name: String, val data: String) : Said

    data class Comment(val text: String) : Said
}

/** Reads a `text/event-stream` a line at a time. An event is said at the
 *  blank line that ends it: one the connection was cut in is never said. */
internal class EventStreamReader {
    private var name = ""
    private val data = StringBuilder()
    private var hasData = false

    fun line(line: String): Said? {
        if (line.isEmpty()) {
            val said = if (hasData) Said.Event(name.ifEmpty { "message" }, data.toString()) else null
            name = ""
            data.setLength(0)
            hasData = false
            return said
        }
        if (line.startsWith(":")) return Said.Comment(line.substring(1).trim())
        val field = line.substringBefore(':')
        val value = if (':' in line) line.substringAfter(':').removePrefix(" ") else ""
        when (field) {
            "event" -> name = value
            "data" -> {
                if (hasData) data.append('\n')
                data.append(value)
                hasData = true
            }
        }
        return null
    }
}
