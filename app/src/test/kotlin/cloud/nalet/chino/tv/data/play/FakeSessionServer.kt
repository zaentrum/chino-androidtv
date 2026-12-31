package cloud.nalet.chino.tv.data.play

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.ResponseBody.Companion.toResponseBody
import retrofit2.HttpException
import retrofit2.Response

/** A refusal as the play routes answer it. */
internal fun refusal(status: Int, body: String = "{}", retryAfter: Int? = null): HttpException {
    val raw = okhttp3.Response.Builder()
        .request(Request.Builder().url("http://localhost/api/v1/play/sessions").build())
        .protocol(Protocol.HTTP_1_1)
        .code(status)
        .message("refused")
        .apply { retryAfter?.let { header("Retry-After", it.toString()) } }
        .build()
    return HttpException(Response.error<Unit>(body.toResponseBody("application/json".toMediaType()), raw))
}

internal val ENDED_BY_ADMIN = """{"error":"session_ended","by":"admin","name":"Ada"}"""
internal val ENDED_BY_SELF = """{"error":"session_ended","by":"self"}"""
internal val ENDED_BY_TIME = """{"error":"session_ended","by":"timeout"}"""

/** What one request is answered with. */
internal sealed interface Answer {
    data object Ok : Answer
    data class Refused(val failure: Exception) : Answer
    data object Never : Answer
    data class Late(val ms: Long) : Answer
}

/** chino-api's play-session routes, as a test scripts them. The sessions are
 *  "s1", "s2", ... with the passes "pass-1", "pass-2", .... */
internal class FakeSessionServer : PlaySessionPort {
    val opens = mutableListOf<OpenPlaySession>()
    val beats = mutableListOf<Pair<String, PlayBeat>>()
    val ends = mutableListOf<String>()

    /** What the next openings, beats and ends answer; [Answer.Ok] where the
     *  list is empty. */
    val openAnswers = ArrayDeque<Answer>()
    val beatAnswers = ArrayDeque<Answer>()
    val endAnswers = ArrayDeque<Answer>()

    /** What every beat answers once [beatAnswers] is empty. */
    var everyBeat: Answer = Answer.Ok
    var everyOpen: Answer = Answer.Ok

    private var opened = 0

    override suspend fun open(body: OpenPlaySession): OpenedPlaySession {
        opens += body
        answer(openAnswers.removeFirstOrNull() ?: everyOpen)
        opened++
        return OpenedPlaySession(id = "s$opened", stream = "pass-$opened", from = body.from)
    }

    /** The takes, the session taken over and the one that takes it; answered
     *  from [takeAnswers]. */
    val takes = mutableListOf<Pair<String, String>>()
    val takeAnswers = ArrayDeque<Answer>()

    override suspend fun take(old: String, session: String): TookPlaySession {
        takes += old to session
        answer(takeAnswers.removeFirstOrNull() ?: Answer.Ok)
        return TookPlaySession(600, "paused")
    }

    override suspend fun beat(id: String, body: PlayBeat) {
        beats += id to body
        answer(beatAnswers.removeFirstOrNull() ?: everyBeat)
    }

    override suspend fun end(id: String) {
        ends += id
        answer(endAnswers.removeFirstOrNull() ?: Answer.Ok)
    }

    private suspend fun answer(answer: Answer) {
        when (answer) {
            Answer.Ok -> Unit
            is Answer.Refused -> throw answer.failure
            Answer.Never -> awaitCancellation()
            is Answer.Late -> delay(answer.ms)
        }
    }
}

/** A session of [server] in [scope], on the test's clock. */
internal fun TestScope.playSession(
    server: PlaySessionPort,
    scope: CoroutineScope = backgroundScope,
    openings: PlayOpenings = PlayOpenings(),
    keeps: MutableList<Boolean> = mutableListOf(),
    kind: String = "play",
    /** The server has kept sessions before. */
    known: Boolean = false,
    /** The server has `features.devices`. */
    tellsMore: Boolean = false,
    /** The session of another device it is opened to take over. */
    from: String? = null,
) = PlaySession(
    port = server,
    kind = kind,
    device = { PlayDevice("installation-1", "Living room TV", "tv") },
    client = "chino-androidtv test",
    scope = scope,
    openings = openings,
    now = { testScheduler.currentTime },
    serverKeeps = { keeps += it },
    known = { known },
    itemId = "t1",
    tellsMore = { tellsMore },
    from = from,
)
