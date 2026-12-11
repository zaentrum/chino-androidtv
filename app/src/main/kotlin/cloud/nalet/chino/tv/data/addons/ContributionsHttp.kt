package cloud.nalet.chino.tv.data.addons

import cloud.nalet.chino.tv.data.api.AccountBearers
import cloud.nalet.chino.tv.data.api.RequestAccount
import cloud.nalet.chino.tv.data.api.RetrofitFactory
import cloud.nalet.chino.tv.data.serverOrigin
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/*
 * The TV's calls to portal-api's contribution routes (19.4.1), on the
 * connected server's own origin and nowhere else: the list, a
 * contribution's content, and an action. Each carries the account it is asked for
 * ([RequestAccount]) and goes out with that account's bearer, never in the
 * address; and the person's languages, which portal-api passes on to the
 * addon.
 *
 * The client ([contributionsClient]) follows no redirect: a 3xx is an answer
 * like any other refusal, so the bearer never goes to an address the TV
 * didn't build. A 401 is renewed once and sent again; refused again, the
 * read fails and nobody is sent to sign in - portal-api isn't chino-api. A
 * renewal the sign-in service doesn't answer fails the read as one nothing
 * answered: whatever goes wrong on the way, the bearer's look-up included,
 * reaches the caller as an IOException and never the client's threads.
 */

private val answerJson = Json { ignoreUnknownKeys = true }

/** A body as the JSON object every answer of these routes is; null where
 *  it is none - kotlinx would read a bare word as a value. */
internal fun jsonOf(text: String): JsonObject? = try {
    answerJson.parseToJsonElement(text) as? JsonObject
} catch (e: Exception) {
    null
}

/** A character a path of the contribution routes is written in: what
 *  contentPath and the seals write, and nothing that could lead elsewhere. */
private fun pathCharacter(c: Char): Boolean =
    c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c == '/' || c == '-' || c == '_' || c == '.'

/** A character of a query as contentPath writes it ([formEncode]). */
private fun queryCharacter(c: Char): Boolean =
    c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c in "*-._+%=&"

/**
 * Whether [path] is one of portal-api's contribution routes - the list, a
 * content, a picture - written as the TV writes them: under
 * [CONTRIBUTIONS_PATH], with no empty or dot segment, nothing but letters,
 * digits and "/-_." before its query, and a query as a form writes one. The
 * bearer goes to no other.
 */
internal fun isContributionRoute(path: String): Boolean {
    val p = path.substringBefore('?')
    val query = path.substringAfter('?', "")
    if (p != CONTRIBUTIONS_PATH && !p.startsWith("$CONTRIBUTIONS_PATH/")) return false
    if (!p.all(::pathCharacter) || !query.all(::queryCharacter)) return false
    return p.removePrefix("/").split('/').none { it.isEmpty() || it == "." || it == ".." }
}

/** Whether [url] is one of the contribution routes on [origin]: its scheme,
 *  host and port, no credentials, and a path [isContributionRoute] takes. */
internal fun onContributionRoute(url: HttpUrl, origin: HttpUrl): Boolean {
    if (url.scheme != origin.scheme || url.host != origin.host || url.port != origin.port) return false
    if (url.username.isNotEmpty() || url.password.isNotEmpty() || url.fragment != null) return false
    val path = url.encodedPath + (url.encodedQuery?.let { "?$it" } ?: "")
    return isContributionRoute(path)
}

/**
 * The guard of the contribution client, first of its interceptors and again
 * before each request leaves the TV: a request to anything but a
 * contribution route on [origin], or one that carries no account, is not
 * sent. And anything that throws on the way, beneath it - the bearer's
 * look-up, the renewal of a 401 - is an IOException: the call fails, as one
 * nothing answered, and nothing escapes to OkHttp's threads.
 */
internal class OnlyContributionRoutes(private val origin: HttpUrl) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (!onContributionRoute(request.url, origin)) throw IOException("not a contribution route")
        if (request.tag(RequestAccount::class.java) == null) throw IOException("no account")
        return try {
            chain.proceed(request)
        } catch (e: IOException) {
            throw e
        } catch (e: Exception) {
            throw IOException("the call failed", e)
        }
    }
}

/** How long a call may take in all, a renewal of its sign-in included: past
 *  portal-api's own bounds (19.4.7), so that it is portal-api that says. */
const val CONTRIBUTION_CALL_MS = 15_000L

/**
 * The client of the contribution routes on [origin]: the bearer of the
 * account a request carries ([accounts], as an addon's: refused after a
 * renewal, nobody is sent to sign in), one renewal of a 401, no redirect
 * followed, and the guard ([OnlyContributionRoutes]) first and last.
 */
internal fun contributionsClient(accounts: AccountBearers, origin: HttpUrl): OkHttpClient =
    RetrofitFactory.httpClient(
        tokenProvider = { null },
        forceRefresh = { null },
        accounts = RetrofitFactory.addonBearers(accounts),
    )
        .apply { interceptors().add(0, OnlyContributionRoutes(origin)) }
        .addNetworkInterceptor(OnlyContributionRoutes(origin))
        .followRedirects(false)
        .followSslRedirects(false)
        .callTimeout(CONTRIBUTION_CALL_MS, TimeUnit.MILLISECONDS)
        .build()

/** [read] of the answer to this call, once it is answered: cancelled with
 *  the coroutine. Throws where nothing answered, an IOException, as does a
 *  [read] that throws. */
internal suspend fun <T> Call.answer(read: (Response) -> T): T = suspendCancellableCoroutine { cont ->
    cont.invokeOnCancellation { cancel() }
    enqueue(
        object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                cont.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                val result = try {
                    response.use(read)
                } catch (e: Exception) {
                    cont.resumeWithException(e as? IOException ?: IOException("the answer couldn't be read", e))
                    return
                }
                cont.resume(result)
            }
        },
    )
}

class ContributionsHttp internal constructor(
    apiBaseUrl: String,
    /** The client for the server's origin ([contributionsClient]). */
    clientFor: (origin: HttpUrl) -> OkHttpClient,
    /** The person's languages, as an Accept-Language; "" for none. */
    private val languages: () -> String,
) {
    /** The calls of the server at [apiBaseUrl], each with the bearer of the
     *  account it is asked for ([accounts]). */
    constructor(apiBaseUrl: String, accounts: AccountBearers, languages: () -> String) :
        this(apiBaseUrl, { contributionsClient(accounts, it) }, languages)

    private val origin: HttpUrl? = serverOrigin(apiBaseUrl)

    // Built on the first call: a TV without a server builds none.
    private val client: OkHttpClient? by lazy { origin?.let(clientFor) }

    /** The address of [path], one of portal-api's contribution routes, on the
     *  server's own origin; a path of anything else is refused. */
    internal fun addressOf(path: String): HttpUrl {
        val o = origin ?: throw IOException("no server")
        require(isContributionRoute(path)) { "not a contribution route" }
        return (o.toString().trimEnd('/') + path).toHttpUrlOrNull() ?: throw IOException("no address")
    }

    /** A request of [path] under [account]: JSON, and the languages. */
    private fun request(path: String, account: String): Request.Builder = Request.Builder()
        .url(addressOf(path))
        .tag(RequestAccount::class.java, RequestAccount(account))
        .header("Accept", "application/json")
        .apply { runCatching(languages).getOrNull()?.takeIf { it.isNotEmpty() }?.let { header("Accept-Language", it) } }

    private fun call(request: Request): Call = (client ?: throw IOException("no server")).newCall(request)

    /** GET the list under [account], with the highest schema the TV knows,
     *  naming the copy's [tag] so an unchanged list is a 304. Throws where
     *  nothing answered. */
    suspend fun list(account: String, tag: String?): ListAnswer {
        val request = request("$CONTRIBUTIONS_PATH?schema=$CONTRIBUTIONS_SCHEMA", account)
            .apply { if (!tag.isNullOrEmpty()) header("If-None-Match", tag) }
            .get()
            .build()
        return call(request).answer { response ->
            if (response.code != 200) return@answer ListAnswer(response.code)
            // An answer that couldn't be read is a read that failed.
            val body = jsonOf(response.body?.string().orEmpty()) ?: return@answer ListAnswer(0)
            ListAnswer(200, response.header("ETag").orEmpty(), body)
        }
    }

    /** GET a contribution's content at [path] ([contentPath]) under
     *  [account]. Throws where nothing answered. */
    suspend fun content(path: String, account: String): ContentAnswer {
        val request = request(path, account).get().build()
        return call(request).answer { response ->
            if (response.code != 200) return@answer ContentAnswer(response.code, null)
            ContentAnswer(200, jsonOf(response.body?.string().orEmpty()))
        }
    }

    /** POST an action at [path] ([actionPath]) under [account], its values
     *  as [body]: the status, and for a 2xx its body - null where it
     *  couldn't be read. Throws where nothing answered. */
    suspend fun action(path: String, body: String, account: String): ContentAnswer {
        val request = request(path, account).post(body.toRequestBody(JSON)).build()
        return call(request).answer { response ->
            if (response.code !in 200..299) return@answer ContentAnswer(response.code, null)
            ContentAnswer(response.code, jsonOf(runCatching { response.body?.string().orEmpty() }.getOrDefault("")))
        }
    }
}

private val JSON = "application/json".toMediaType()
