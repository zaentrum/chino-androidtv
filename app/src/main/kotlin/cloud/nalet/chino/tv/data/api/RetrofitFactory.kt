package cloud.nalet.chino.tv.data.api

import cloud.nalet.chino.tv.data.play.redactAddresses
import com.jakewharton.retrofit2.converter.kotlinx.serialization.asConverterFactory
import kotlinx.serialization.json.Json
import okhttp3.Authenticator
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.Route
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import java.util.concurrent.TimeUnit

object RetrofitFactory {
    /** How every chino-api response is decoded (internal: the DTO contract
     *  test decodes with exactly this). */
    internal val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        coerceInputValues = true
    }

    /**
     * @param tokenProvider returns the current valid access token (auto-refreshed when close to expiry).
     * @param forceRefresh called by the Authenticator on a 401 to a request that carries no
     *        account, with the bearer it went out with — returns a freshly minted token, or
     *        null if the refresh failed (server returns 401, the caller drops to AUTH). A refresh
     *        the provider gave no answer to is no such failure: it throws an IOException, and the
     *        request ends as one that did not reach the server.
     * @param accounts the bearer of the account a request carries ([RequestAccount]), in place
     *        of the active account's. Always given: a client without it sends no such request
     *        ([AccountBearers.None], for one that never makes any).
     * @param onAccountDeleted chino-api answered a request that carries no account
     *        that its account is deleted (401 `account_deleted`): the bearer it went
     *        out with. A request that carries one says so to [accounts].
     */
    fun create(
        baseUrl: String,
        tokenProvider: () -> String?,
        forceRefresh: (sent: String?) -> String?,
        accounts: AccountBearers,
        onRefusedAfterRefresh: (sent: String?) -> Unit = {},
        onAccountDeleted: (bearer: String) -> Unit = {},
    ): Retrofit = retrofit(
        baseUrl,
        httpClient(tokenProvider, forceRefresh, accounts, onRefusedAfterRefresh, onAccountDeleted).build(),
    )

    /** Retrofit over [client], decoding as every chino-api response is decoded. */
    internal fun retrofit(baseUrl: String, client: OkHttpClient): Retrofit =
        Retrofit.Builder()
            .baseUrl(baseUrl)
            .client(client)
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build()

    /** The client an addon's slot action is sent with
     *  ([cloud.nalet.chino.tv.data.SlotActions]): the bearer and the refresh
     *  of every call - an action carries the account it was pressed under
     *  ([RequestAccount]) and goes out with that account's - but it follows
     *  no redirect: one could carry the bearer somewhere the URL check never
     *  saw. */
    fun actionClient(
        tokenProvider: () -> String?,
        forceRefresh: (sent: String?) -> String?,
        accounts: AccountBearers,
    ): OkHttpClient = httpClient(tokenProvider, forceRefresh, addonBearers(accounts))
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    /** [accounts] for what goes to an addon - a slot's action, and portal-api's
     *  contribution routes: an addon that refuses a call with the renewed
     *  token too has refused the call, not the person's sign-in - it fails,
     *  and nobody is sent to sign in; and only chino-api says an account is
     *  deleted - an addon's answer signs nobody out. */
    internal fun addonBearers(accounts: AccountBearers): AccountBearers = object : AccountBearers by accounts {
        override fun refusedAfterRefresh(accountId: String) {}
        override fun deleted(accountId: String) {}
    }

    /** The request and answer lines in logcat, of this client and the
     *  players': no pass and no session id in them ([redactAddresses]). */
    internal fun playLogging(
        out: HttpLoggingInterceptor.Logger = HttpLoggingInterceptor.Logger.DEFAULT,
    ): HttpLoggingInterceptor =
        HttpLoggingInterceptor { out.log(redactAddresses(it)) }.apply { level = HttpLoggingInterceptor.Level.BASIC }

    /** The client every chino-api call goes through: the bearer on every
     *  request - of the account it carries ([accounts]), else the active
     *  account's - one refresh-and-retry on a 401, and [onRefusedAfterRefresh]
     *  where chino-api refuses the fresh token too. A 401 `account_deleted`
     *  is neither refreshed nor sent again: it is said to [accounts] for the
     *  account the request carries, else to [onAccountDeleted] with the
     *  bearer it went out with. Internal: tests answer on top of exactly
     *  this client. */
    internal fun httpClient(
        tokenProvider: () -> String?,
        forceRefresh: (sent: String?) -> String?,
        accounts: AccountBearers,
        onRefusedAfterRefresh: (sent: String?) -> Unit = {},
        onAccountDeleted: (bearer: String) -> Unit = {},
    ): OkHttpClient.Builder {
        val logging = playLogging()
        return OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .readableRetryAfter()
            .addInterceptor { chain ->
                // A request that carries its account goes out with that
                // account's bearer, whoever is active now; every other with
                // the active account's.
                val account = chain.request().tag(RequestAccount::class.java)
                val bearer = if (account != null) {
                    accounts.tokenOf(account.accountId) ?: throw AccountSignedOutException(account.accountId)
                } else {
                    tokenProvider()
                }
                val req = chain.request().newBuilder().apply {
                    bearer?.let { header("Authorization", "Bearer $it") }
                    header("Accept", "application/json")
                }.build()
                chain.proceed(req)
            }
            // OkHttp Authenticator: invoked only on a 401 from the server. We trade
            // the refresh_token for a fresh access_token and replay the request once.
            // If forceRefresh returns null (refresh itself failed), returning null
            // makes OkHttp give up and propagate the 401 to the app, which sends the
            // user back to AUTH: the token manager says the sign-in lapsed, and so
            // does a fresh token chino-api refuses too (onRefusedAfterRefresh).
            .authenticator(object : Authenticator {
                override fun authenticate(route: Route?, response: Response): Request? {
                    val account = response.request.tag(RequestAccount::class.java)
                    // The account is deleted on the server (section 16.5.6):
                    // no fresh token mends that, so none is asked for and the
                    // request is not sent again. The account goes from this
                    // TV: the one the request carries, else the one whose
                    // bearer it went out with.
                    if (response.saysAccountDeleted()) {
                        if (account != null) {
                            accounts.deleted(account.accountId)
                        } else {
                            response.request.header("Authorization")?.removePrefix("Bearer ")?.let(onAccountDeleted)
                        }
                        return null
                    }
                    if (response.request.header("X-Auth-Retry") != null) {
                        if (account != null) {
                            accounts.refusedAfterRefresh(account.accountId)
                        } else {
                            onRefusedAfterRefresh(response.request.header("Authorization")?.removePrefix("Bearer "))
                        }
                        return null
                    }
                    val sent = response.request.header("Authorization")?.removePrefix("Bearer ")
                    val fresh = (if (account != null) accounts.forceRefreshOf(account.accountId) else forceRefresh(sent))
                        ?: return null
                    // A call that went with no token is no account's: it is
                    // not sent again with one's. The renewal was asked for
                    // above, which is where a lapse is said.
                    if (account == null && sent == null) return null
                    return response.request.newBuilder()
                        .header("Authorization", "Bearer $fresh")
                        .header("X-Auth-Retry", "1")
                        .build()
                }
            })
            .addInterceptor(logging.butForPresses())
    }

    /** [this] for every request but a press on wrong movie, wrong show or
     *  wrong episode: nothing is logged of one, neither the title nor what
     *  became of it (6.C31). */
    private fun Interceptor.butForPresses() = Interceptor { chain ->
        if (chain.request().url.pathSegments.lastOrNull() == "wrong") chain.proceed(chain.request())
        else intercept(chain)
    }
}
