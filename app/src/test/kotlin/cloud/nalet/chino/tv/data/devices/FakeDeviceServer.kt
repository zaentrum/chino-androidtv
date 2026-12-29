package cloud.nalet.chino.tv.data.devices

import cloud.nalet.chino.tv.data.play.PlayDevice
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel

/** The server's time as a connection's request arrived: hours away from any
 *  clock of the app's, which has none to compare it with. */
internal const val SERVER_TIME = 1_800_000_000_000L

internal val TV = ConnectDevice(
    device = PlayDevice("0123456789abcdef0123456789abcdef", "Living Room TV", "tv"),
    client = "chino-androidtv test",
    shown = true,
    can = DEVICE_CAN,
)

/** The event `hello` as chino-api writes it, the request arrived at [arrived]. */
internal fun hello(arrived: Long = SERVER_TIME) =
    """
    event: hello
    data: {"arrived":$arrived,"ref":"d_7Qm…","devices":[{"ref":"d_x81…","name":"Living Room TV","kind":"tv","connected":true,"can":["play","pause","…"],"playing":{"session":"…","itemId":"…","extraId":null,"title":"Pioneer One","code":"S01E03","state":"playing","positionSec":1043,"ageMs":400,"durationSec":2483,"rate":1,"audio":"a0","subtitle":null,"volume":80,"muted":false,"part":null,"startedAt":"2026-11-15T18:42:00Z"}}]}
    """.trimIndent() + "\n\n"

/** The event `ask`: [rest] is what to do and its values. It holds 3 s after
 *  it was made, [madeAt] by the server's clock. */
internal fun ask(
    id: String,
    rest: String = """"do":"seek","positionSec":1200""",
    madeAt: Long = SERVER_TIME,
    from: String? = "Alex's phone",
) = "event: ask\ndata: {\"id\":\"$id\",\"from\":${from?.let { "\"$it\"" }},\"until\":${madeAt + 3_000},$rest}\n\n"

/** chino-api's two routes of a device, as a test scripts them. */
internal class FakeDeviceServer(private val now: () -> Long) : DeviceTransport {
    /** When each connection was asked for, and with what. */
    val connects = mutableListOf<Pair<Long, ConnectDevice>>()
    val answers = mutableListOf<Pair<String, AskAnswer>>()

    /** The connections the app closed, by their number from 0. */
    val closed = mutableSetOf<Int>()

    /** What the next connections are refused with. */
    val refusals = ArrayDeque<Exception>()

    /** While set, an answer sent is not taken until this completes. */
    var holdsAnswers: CompletableDeferred<Unit>? = null

    private val links = mutableListOf<Channel<String>>()

    /** How many connections stood. */
    val opened: Int get() = links.size

    override suspend fun connect(body: ConnectDevice): DeviceLink {
        connects += now() to body
        refusals.removeFirstOrNull()?.let { throw it }
        val lines = Channel<String>(Channel.UNLIMITED)
        links += lines
        val number = links.lastIndex
        return DeviceLink(lines, sentAtMs = now()) {
            closed += number
            lines.cancel()
        }
    }

    override suspend fun answer(askId: String, answer: AskAnswer) {
        answers += askId to answer
        holdsAnswers?.await()
    }

    /** Says [text] on the newest connection, line by line. */
    fun say(text: String) {
        text.removeSuffix("\n").split("\n").forEach { links.last().trySend(it) }
    }

    /** The newest connection ends, from the far side. */
    fun cut() {
        links.last().close()
    }
}
