package cloud.nalet.chino.tv.data.play

import cloud.nalet.chino.tv.data.api.ChinoApi
import retrofit2.HttpException
import retrofit2.Response
import java.util.concurrent.CopyOnWriteArrayList

/**
 * chino-api as the players' and Zap's tests answer it: the play-session routes
 * here - the sessions "s1", "s2", ... with the passes "pass-1", "pass-2" -
 * and everything else by [other]. [PlaySessions] over it, as the app makes
 * them.
 */
internal class SessionApi(private val other: (method: String, args: Array<Any?>) -> Any?) {
    val opens = CopyOnWriteArrayList<OpenPlaySession>()
    val beats = CopyOnWriteArrayList<Pair<String, PlayBeat>>()
    val ends = CopyOnWriteArrayList<String>()

    /** The takes: the session taken over and the one that takes it. */
    val takes = CopyOnWriteArrayList<Pair<String, String>>()

    /** What a take is answered with. */
    @Volatile var onTake: () -> TookPlaySession = { TookPlaySession(600, "playing") }

    /** What the next openings and beats are refused with; answered where
     *  empty. */
    val openRefusals = CopyOnWriteArrayList<Exception>()
    val beatRefusals = CopyOnWriteArrayList<Exception>()

    /** What every opening, or beat, is refused with. */
    @Volatile var everyOpen: (() -> Exception)? = null
    @Volatile var everyBeat: (() -> Exception)? = null

    /** Run as a session's end is asked for, before it is answered: an answer
     *  is held back by waiting in here. */
    @Volatile var onEnd: (String) -> Unit = {}

    @Volatile private var opened = 0

    val api = java.lang.reflect.Proxy.newProxyInstance(
        ChinoApi::class.java.classLoader, arrayOf(ChinoApi::class.java),
    ) { _, method, args ->
        when (method.name) {
            "openPlaySession" -> {
                opens += args[0] as OpenPlaySession
                (openRefusals.removeFirstOrNull() ?: everyOpen?.invoke())?.let { throw it }
                opened++
                OpenedPlaySession(id = "s$opened", stream = "pass-$opened", from = (args[0] as OpenPlaySession).from)
            }
            "takePlaySession" -> {
                takes += args[0] as String to (args[1] as TakePlaySession).session
                onTake()
            }
            "beatPlaySession" -> {
                beats += args[0] as String to args[1] as PlayBeat
                val refused = beatRefusals.removeFirstOrNull() ?: everyBeat?.invoke()
                if (refused is HttpException) refused.response() else if (refused != null) throw refused else Response.success(Unit)
            }
            "endPlaySession" -> {
                ends += args[0] as String
                onEnd(args[0] as String)
                Response.success(Unit)
            }
            "hashCode" -> 0
            "equals" -> false
            "toString" -> "the server"
            else -> other(method.name, args ?: emptyArray())
        }
    } as ChinoApi

    private var keptServer: String? = null

    /** The server has `features.devices`. */
    @Volatile var devices = false

    fun sessions(
        scope: kotlinx.coroutines.CoroutineScope,
        clock: () -> Long = { System.nanoTime() / 1_000_000 },
    ) = PlaySessions(
        devices = { devices },
        api = api,
        scope = scope,
        device = { PlayDevice("installation-1", "Living room TV", "tv") },
        client = "chino-androidtv test",
        server = { "http://server" },
        kept = object : KeptSessionServer {
            override fun read() = keptServer
            override fun write(server: String?) {
                keptServer = server
            }
        },
        now = clock,
    )
}
