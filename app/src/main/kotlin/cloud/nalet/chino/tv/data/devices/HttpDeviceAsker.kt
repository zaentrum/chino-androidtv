package cloud.nalet.chino.tv.data.devices

import cloud.nalet.chino.tv.data.api.RequestAccount
import cloud.nalet.chino.tv.data.api.RetrofitFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * `POST /v1/me/devices/{ref}/ask`, over [client] - the app's own, which signs
 * it with the account's bearer and renews that once on a 401.
 */
internal class HttpDeviceAsker(private val client: OkHttpClient, private val baseUrl: String) : DeviceAsker {
    override suspend fun ask(account: String, ref: String, by: String?, ask: Ask): AskReply {
        val url = "$baseUrl/v1/me/devices".toHttpUrl().newBuilder().addPathSegment(ref).addPathSegment("ask").build()
        val request = Request.Builder()
            .url(url)
            .tag(RequestAccount::class.java, RequestAccount(account))
            .post(askBody(by, ask).toString().toRequestBody("application/json".toMediaType()))
            .build()
        // The answer's body is read from the socket too: none of it on the
        // caller's thread, which is the main one.
        return withContext(Dispatchers.IO) { client.newCall(request).exchange() }
    }

    /** The call made and its answer read, both on this thread. Cancelled, the
     *  call is too, which ends a read that waits. */
    private suspend fun Call.exchange(): AskReply = suspendCancellableCoroutine { waiting ->
        waiting.invokeOnCancellation { cancel() }
        try {
            waiting.resume(execute().use { askReply(it.code, runCatching { it.body?.string() }.getOrNull()) })
        } catch (e: IOException) {
            waiting.resumeWithException(e)
        }
    }
}

/** An ask's body: only what its `do` takes, and a `track` of null written,
 *  which is no subtitles. */
internal fun askBody(by: String?, ask: Ask): JsonObject = buildJsonObject {
    by?.let { put("by", it) }
    put("do", ask.does)
    ask.positionSec?.let { put("positionSec", it) }
    ask.part?.let { put("part", it) }
    if (ask.does == "audio" || ask.does == "subtitles") put("track", JsonPrimitive(ask.track))
    ask.level?.let { put("level", it) }
    ask.muted?.let { put("muted", it) }
}

/** What an answer of [status] with [body] says. */
internal fun askReply(status: Int, body: String?): AskReply {
    val said = body?.let { runCatching { RetrofitFactory.json.parseToJsonElement(it) as? JsonObject }.getOrNull() }
    fun text(name: String) = (said?.get(name) as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
    return when {
        status in 200..299 -> AskReply(Outcome.Done, text("state"), (said?.get("positionSec") as? JsonPrimitive)?.doubleOrNull)
        status == 409 -> AskReply(
            when (text("reason")) {
                "cannot_play" -> Outcome.CannotPlay
                "needs_click" -> Outcome.NeedsClick
                else -> Outcome.Refused
            },
        )
        status == 429 -> AskReply(Outcome.Refused)
        else -> AskReply(Outcome.NoAnswer)
    }
}
