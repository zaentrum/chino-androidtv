package cloud.nalet.chino.tv.data.devices

import cloud.nalet.chino.tv.data.api.RetrofitFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.channels.SendChannel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlin.coroutines.CoroutineContext

/** Nothing for this long - the server says something every 20 s - and the
 *  connection is taken for dead. */
internal const val DEVICE_SILENCE_MS = 45_000L

/** The pause before the next connection after one that was cut or got no
 *  answer: the first, the second, ... and the last for every one after. */
internal val DEVICE_PAUSES_MS = longArrayOf(1_000L, 2_000L, 4_000L, 8_000L)

/** Only after a connection that stood this long do the pauses start over: a
 *  server or a proxy that greets and closes at once is not asked every
 *  second. */
private const val DEVICE_STOOD_MS = 60_000L

/** How much longer a pause may be, so that the apps a server that stopped
 *  lost don't all come back at once. */
private const val DEVICE_SPREAD = 0.25

/** The longest an answer to an ask is tried. */
private const val ANSWER_LIMIT_MS = 5_000L

/** One open connection: its [lines] as they come, closed as it ends. */
internal class DeviceLink(
    val lines: ReceiveChannel<String>,
    /** The app's clock as the request for it was sent. */
    val sentAtMs: Long,
    val close: () -> Unit,
)

/** The two requests of a device. Each throws where it was not taken. */
internal interface DeviceTransport {
    suspend fun connect(body: ConnectDevice): DeviceLink

    suspend fun answer(askId: String, answer: AskAnswer)
}

private class Waiting(val ask: DeviceAsk, val late: () -> Boolean)

private enum class Ended { Replaced, Renewed, Lost }

/**
 * The connection a signed-in app keeps (`POST /v1/me/devices/connect`): held
 * open and opened again for as long as it runs, and the asks that come on it
 * done one after the other.
 */
internal class DeviceConnection(
    private val transport: DeviceTransport,
    private val players: AskedPlayers,
    /** A clock that runs on while the TV sleeps. */
    private val now: () -> Long,
    /** Where the player is told. */
    private val main: CoroutineContext,
    /** Returns once the next connection has a new bearer to go with: the
     *  one that is open is then ended for it. */
    private val awaitNewBearer: suspend () -> Unit = { awaitCancellation() },
    /** 0 to 1, how far this pause is stretched. */
    private val spread: () -> Double = Math::random,
    /** What it says of the person's other devices; told on [main]. */
    private val heard: DevicesHeard = DevicesHeard.NONE,
    /** Whose connection it is: a start is for this account. */
    private val account: String = "",
    /** Where a start runs and is answered: it outlives the connection, which
     *  is let go of where the app leaves the front. Null: in the connection's
     *  own. */
    private val outlives: CoroutineScope? = null,
) {
    /** Keeps [body]'s connection until it is cancelled; returns only where the
     *  server said another one took its place: then no other is opened. */
    suspend fun run(body: ConnectDevice): Unit = coroutineScope {
        val asks = Channel<Waiting>(Channel.UNLIMITED)
        val doing = launch { for (waiting in asks) obey(waiting) }
        var failures = 0
        while (true) {
            val link = try {
                transport.connect(body)
            } catch (e: CancellationException) {
                throw e
            } catch (e: DeviceRefused) {
                // An answer, and it says no: not the pauses of a cut line.
                tell { down() }
                delay(e.pauseMs)
                continue
            } catch (e: Exception) {
                null
            }
            if (link == null) tell { down() }
            if (link != null) {
                val opened = now()
                val ended = read(link, asks)
                // A connection that stood: the next pause is the first again.
                // One greeted and closed at once did not.
                if (now() - opened >= DEVICE_STOOD_MS) failures = 0
                when (ended) {
                    Ended.Replaced -> {
                        tell { down() }
                        break
                    }
                    Ended.Renewed -> continue
                    Ended.Lost -> tell { down() }
                }
            }
            val pause = DEVICE_PAUSES_MS[failures.coerceAtMost(DEVICE_PAUSES_MS.lastIndex)]
            failures++
            delay(pause + (pause * DEVICE_SPREAD * spread()).toLong())
        }
        doing.cancel()
    }

    /** Reads [link] to its end: how it ended. */
    private suspend fun read(link: DeviceLink, asks: SendChannel<Waiting>): Ended = coroutineScope {
        var renewed = false
        val renewal = launch {
            awaitNewBearer()
            renewed = true
            link.close()
        }
        val reader = EventStreamReader()
        // How far the server's clock is ahead of this app's: too much by the
        // time the request was on its way, so an ask counts as older than it
        // is, never as younger.
        var ahead: Long? = null
        var ended: Ended? = null
        try {
            while (ended == null) {
                val line = withTimeoutOrNull(DEVICE_SILENCE_MS) { link.lines.receiveCatching() }?.getOrNull()
                if (line == null) {
                    ended = if (renewed) Ended.Renewed else Ended.Lost
                    break
                }
                when (val said = reader.line(line)) {
                    is Said.Comment -> if (said.text == "replaced") ended = Ended.Replaced
                    is Said.Event -> when (said.name) {
                        "hello" -> {
                            ahead = decode(DeviceHello.serializer(), said.data)?.arrived?.minus(link.sentAtMs)
                            decode(HelloDevices.serializer(), said.data)?.let { tell { hello(it.ref, it.devices) } }
                        }
                        "device" -> decode(OtherDevice.serializer(), said.data)?.let { tell { device(it) } }
                        "gone" -> decode(DeviceGone.serializer(), said.data)?.let { tell { gone(it.ref) } }
                        "ask" -> decodeAsk(said.data)?.let { ask ->
                            val ends = ask.until?.let { until -> ahead?.let { until - it } }
                            asks.trySend(Waiting(ask.copy(endsAtMs = ends), lateness(ask.until, ahead)))
                        }
                    }
                    null -> Unit
                }
            }
        } finally {
            renewal.cancel()
            link.close()
        }
        ended!!
    }

    /** Whether an ask that holds [until] no longer does, asked as it is about
     *  to be done. Where either time is missing it can't be told, and counts
     *  as late: a TV never starts or pauses by itself. */
    private fun lateness(until: Long?, ahead: Long?): () -> Boolean =
        { until == null || ahead == null || now() + ahead > until }

    private suspend fun CoroutineScope.obey(waiting: Waiting) {
        if (waiting.late()) return
        // A start takes its time, and a stop may end it meanwhile: the asks
        // that come then don't wait in line behind either.
        if (waiting.ask.what == "start" || withContext(main) { players.starting != null }) {
            (outlives ?: this).launch { done(waiting)?.let { answer(waiting.ask, it) } }
            return
        }
        val answer = done(waiting) ?: return
        // The next ask doesn't wait for the answer to be there.
        launch { answer(waiting.ask, answer) }
    }

    /** Does what [waiting] asks: the answer, or null where it gets none. */
    private suspend fun done(waiting: Waiting): AskAnswer? = try {
        withContext(main) { players.obey(waiting.ask, account, waiting.late) }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        AskAnswer.NOT_NOW
    }

    private suspend fun answer(ask: DeviceAsk, answer: AskAnswer) {
        withTimeoutOrNull(ANSWER_LIMIT_MS) {
            try {
                transport.answer(ask.id, answer)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Whoever asked was told there was no answer.
            }
        }
    }

    /** The ask [data] says, with whether it names a subtitle at all. */
    private fun decodeAsk(data: String): DeviceAsk? = decode(DeviceAsk.serializer(), data)?.let { ask ->
        val named = runCatching { RetrofitFactory.json.parseToJsonElement(data) as? JsonObject }.getOrNull()
        ask.copy(subtitleSaid = named?.containsKey("subtitle") == true)
    }

    private suspend fun tell(what: DevicesHeard.() -> Unit) {
        if (heard !== DevicesHeard.NONE) withContext(main) { heard.what() }
    }

    private fun <T> decode(serializer: kotlinx.serialization.KSerializer<T>, data: String): T? =
        runCatching { RetrofitFactory.json.decodeFromString(serializer, data) }.getOrNull()
}
