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
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * `POST /v1/me/devices/{ref}/ask`, over [client] - the app's own, which signs
 * it with the account's bearer and renews that once on a 401.
 */
internal class HttpDeviceAsker(private val client: OkHttpClient, private val baseUrl: String) : DeviceAsker, DeviceStarter {
    /** A start's answer is as long coming as the start takes: no read gives up
     *  before the start does. */
    private val patient by lazy {
        client.newBuilder().readTimeout(DEVICE_START_MS + 4_000, TimeUnit.MILLISECONDS).build()
    }

    override suspend fun ask(account: String, ref: String, by: String?, ask: Ask): AskReply =
        post(client, account, ref, askBody(by, ask), ::askReply)

    override suspend fun start(account: String, ref: String, by: String?, wish: StartWish): StartReply =
        post(patient, account, ref, startBody(by, wish), ::startReply)

    private suspend fun <T> post(
        client: OkHttpClient,
        account: String,
        ref: String,
        body: JsonObject,
        said: (status: Int, body: String?) -> T,
    ): T {
        val url = "$baseUrl/v1/me/devices".toHttpUrl().newBuilder().addPathSegment(ref).addPathSegment("ask").build()
        val request = Request.Builder()
            .url(url)
            .tag(RequestAccount::class.java, RequestAccount(account))
            .post(body.toString().toRequestBody("application/json".toMediaType()))
            .build()
        // The answer's body is read from the socket too: none of it on the
        // caller's thread, which is the main one.
        return withContext(Dispatchers.IO) { client.newCall(request).exchange(said) }
    }

    /** The call made and its answer read, both on this thread. Cancelled, the
     *  call is too, which ends a read that waits. */
    private suspend fun <T> Call.exchange(said: (status: Int, body: String?) -> T): T = suspendCancellableCoroutine { waiting ->
        waiting.invokeOnCancellation { cancel() }
        try {
            waiting.resume(execute().use { said(it.code, runCatching { it.body?.string() }.getOrNull()) })
        } catch (e: IOException) {
            waiting.resumeWithException(e)
        }
    }
}

/** A start's body: what is not told is left out, and a subtitle that is said
 *  and is null is none. */
internal fun startBody(by: String?, wish: StartWish): JsonObject = buildJsonObject {
    put("do", "start")
    by?.let { put("by", it) }
    put("itemId", wish.itemId)
    wish.extraId?.let { put("extraId", it) }
    wish.positionSec?.let { put("positionSec", it) }
    wish.audio?.let { put("audio", it) }
    if (wish.subtitleSaid) put("subtitle", JsonPrimitive(wish.subtitle))
    put("paused", wish.paused)
    wish.session?.let { put("session", it) }
}

/** What an answer of [status] with [body] says of a start. */
internal fun startReply(status: Int, body: String?): StartReply = when {
    status in 200..299 -> StartReply()
    status == 409 -> StartReply(startTroubleOf(reasonOf(body)))
    else -> StartReply(Trouble.NoAnswer)
}

private fun reasonOf(body: String?): String? {
    val said = body?.let { runCatching { RetrofitFactory.json.parseToJsonElement(it) as? JsonObject }.getOrNull() }
    return (said?.get("reason") as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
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
