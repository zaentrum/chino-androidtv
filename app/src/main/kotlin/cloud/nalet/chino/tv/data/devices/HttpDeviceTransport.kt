package cloud.nalet.chino.tv.data.devices

import cloud.nalet.chino.tv.data.api.RequestAccount
import cloud.nalet.chino.tv.data.api.RetrofitFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Dispatcher
import okhttp3.EventListener
import okhttp3.Headers
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** What a refusal that names no wait is waited for. */
internal const val REFUSED_PAUSE_MS = 60_000L

/** The longest a refusal's own Retry-After is followed. */
private const val REFUSED_PAUSE_MAX_SEC = 300L

/** The server did not take a device's request: it is not asked again for
 *  [pauseMs]. */
internal class DeviceRefused(val status: Int, val pauseMs: Long = REFUSED_PAUSE_MS) : IOException("refused: $status")

/** The wait [headers] ask for with Retry-After, in seconds or as an HTTP
 *  date: at most five minutes, and a minute where they name none. */
private fun refusalPauseMs(headers: Headers): Long {
    val seconds = headers["Retry-After"]?.trim()?.toLongOrNull()
        ?: headers.getDate("Retry-After")?.let { (it.time - System.currentTimeMillis()) / 1000L }
    return seconds?.takeIf { it > 0 }?.coerceAtMost(REFUSED_PAUSE_MAX_SEC)?.times(1000L) ?: REFUSED_PAUSE_MS
}

/** Longer than the silence a connection is given up after, which is what
 *  ends a dead one; this only frees a read nobody waits for. */
private const val READ_LIMIT_SECONDS = 75L

private const val LINES_HELD = 64

/**
 * A device's two requests of [account] to chino-api at [baseUrl], over
 * [client] - the app's own, which signs them with that account's bearer and
 * renews it once on a 401. The connection stays open for as long as it
 * stands, so it has a dispatcher of its own: it takes none of the places the
 * app's other calls wait for.
 */
internal class HttpDeviceTransport(
    client: OkHttpClient,
    private val baseUrl: String,
    private val account: String,
    /** The clock an ask's time is told by. */
    private val now: () -> Long,
    /** Where the lines are read. */
    private val scope: CoroutineScope,
) : DeviceTransport {
    private val client = client.newBuilder()
        .dispatcher(Dispatcher())
        .readTimeout(READ_LIMIT_SECONDS, TimeUnit.SECONDS)
        .build()

    override suspend fun connect(body: ConnectDevice): DeviceLink {
        val sentAt = AtomicLong(now())
        val call = client.newBuilder()
            .eventListener(object : EventListener() {
                // Each time it goes out, the one after a 401 too: the last
                // is the one the server took.
                override fun requestHeadersStart(call: Call) {
                    sentAt.set(now())
                }
            })
            .build()
            .newCall(post("v1/me/devices/connect", ConnectDevice.serializer(), body))
        val response = call.answer()
        if (!response.isSuccessful) {
            withContext(Dispatchers.IO) { response.close() }
            throw DeviceRefused(response.code, refusalPauseMs(response.headers))
        }
        val lines = Channel<String>(LINES_HELD)
        scope.launch(Dispatchers.IO) {
            try {
                response.use {
                    val source = checkNotNull(it.body).source()
                    while (true) lines.send(source.readUtf8Line() ?: break)
                }
            } catch (e: IOException) {
                // Cut, or closed from here: the lines end.
            } finally {
                lines.close()
            }
        }
        return DeviceLink(lines, sentAt.get()) {
            call.cancel()
            lines.cancel()
        }
    }

    override suspend fun answer(askId: String, answer: AskAnswer) {
        val response = client.newCall(post("v1/me/devices/asks", AskAnswer.serializer(), answer, askId)).answer()
        // Closing reads what is left of the body: not on the caller's thread.
        withContext(Dispatchers.IO) {
            response.use { if (!it.isSuccessful) throw DeviceRefused(it.code) }
        }
    }

    /** [body] to [path], and [segment] after it, as one part of the address. */
    private fun <T> post(path: String, serializer: KSerializer<T>, body: T, segment: String? = null): Request {
        val url = "$baseUrl/$path".toHttpUrl().newBuilder().apply { segment?.let(::addPathSegment) }.build()
        return Request.Builder()
            .url(url)
            .tag(RequestAccount::class.java, RequestAccount(account))
            .post(RetrofitFactory.json.encodeToString(serializer, body).toRequestBody(JSON))
            .build()
    }

    private suspend fun Call.answer(): Response = suspendCancellableCoroutine { waiting ->
        // Ends the call, also one whose answer came and was not yet taken.
        waiting.invokeOnCancellation { cancel() }
        enqueue(object : Callback {
            override fun onResponse(call: Call, response: Response) {
                if (waiting.isActive) waiting.resume(response) else response.close()
            }

            override fun onFailure(call: Call, e: IOException) {
                if (waiting.isActive) waiting.resumeWithException(e)
            }
        })
    }

    private companion object {
        val JSON = "application/json".toMediaType()
    }
}
