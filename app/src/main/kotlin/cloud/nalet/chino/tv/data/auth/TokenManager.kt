package cloud.nalet.chino.tv.data.auth

import cloud.nalet.chino.tv.data.api.AccountSignedOutException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Owns the access/refresh-token lifecycle for the currently active account.
 *
 * - [validAccessTokenBlocking] is what the OkHttp interceptor calls on every request.
 *   It returns a token guaranteed to be valid for at least [REFRESH_SLACK_MS] longer,
 *   refreshing under a mutex if the cached one is too close to expiry.
 * - [forceRefreshBlocking] is the Authenticator's path on a 401: try once more with a
 *   fresh token, give up if that fails too: the account's sign-in lapsed ([onLapsed]),
 *   and the app goes to sign-in for it (SignInLapses).
 * - [tokenOf] and [forceRefreshOf] do the same for the account a request was made
 *   under, whether or not it is the active one; a lapse is said only where it is.
 *
 * A renewal the provider gave no answer to ([Renewal.NoAnswer]: an unknown host, no
 * connection, a timeout, a server error - anything but its refusal of the grant) is no
 * lapse, and the account stays signed in as it is. Asked
 * for a token then, [validAccessTokenBlocking] and [tokenOf] give the one the account
 * has and let no exception out: the request goes out with it, and the renewal is tried
 * again after pauses that grow, at once after a person's press ([RenewalPauses]).
 * After a 401 nothing mends the request: [forceRefreshBlocking] and
 * [forceRefreshOf] end it as one that did not reach the server (see [unanswered]).
 *
 * When the user switches accounts via the picker, [AccountStore.setActive] flips the
 * active id and subsequent calls here naturally read tokens for the new account —
 * no rewiring of the OkHttpClient needed. A call already made stays the account's it
 * began for.
 */
class TokenManager(
    private val accounts: AccountStore,
    private val oidc: OidcDeviceClient,
    /** The account's sign-in lapsed: no refresh token, or the provider refused
     *  it. Not where the provider gave no answer: the sign-in stands then. */
    private val onLapsed: (accountId: String) -> Unit = {},
) : cloud.nalet.chino.tv.data.api.AccountBearers {
    private val mutex = Mutex()

    /** The tokens given to calls that name no account, the last [KEPT_GIVEN],
     *  each with the account it is of: a 401 says only the bearer, also of an
     *  account that has left the device since. */
    private val givenTo = LinkedHashMap<String, String>()

    /** The active account's token for a call that names no account. The call is
     *  that account's from then on: whoever is active by the time its turn to
     *  renew comes, it gets this account's token or none. Where the account
     *  leaves the device before that, or while the renewal runs, the call is
     *  not sent ([AccountSignedOutException]): sent without a token, its 401
     *  would be answered with another account's. */
    fun validAccessTokenBlocking(): String? = runBlocking {
        val current = accounts.activeAccount.first() ?: return@runBlocking null
        val callingId = current.id
        if (System.currentTimeMillis() < current.expiresAtEpochMillis - REFRESH_SLACK_MS) {
            return@runBlocking given(callingId, current.accessToken)
        }
        mutex.withLock {
            val target = accounts.accountBlocking(callingId) ?: throw AccountSignedOutException(callingId)
            if (System.currentTimeMillis() < target.expiresAtEpochMillis - REFRESH_SLACK_MS) {
                return@runBlocking given(callingId, target.accessToken)
            }
            val rt = target.refreshToken ?: return@runBlocking null
            val token = when (val renewal = oidc.refresh(rt)) {
                is Renewal.Renewed -> kept(target, renewal)
                // The 401 that follows says the lapse ([forceRefreshBlocking]).
                Renewal.Refused -> refused(target) {}
                is Renewal.NoAnswer -> target.accessToken
            }
            if (accounts.accountBlocking(callingId) == null) throw AccountSignedOutException(callingId)
            given(callingId, token)
        }
    }

    /** Called by the OkHttp Authenticator on a 401 to a call that names no
     *  account, [sent] the bearer it went out with: a fresh access token of
     *  the account that bearer is of, whoever is active - never of another -,
     *  or null. Where that account has left the device the call ends there
     *  ([AccountSignedOutException]). */
    fun forceRefreshBlocking(sent: String? = null): String? = runBlocking {
        val callingId = sent?.let { synchronized(givenTo) { givenTo[it] } }
            ?: accounts.activeAccount.first()?.id
            ?: return@runBlocking null
        mutex.withLock {
            val account = accounts.accountBlocking(callingId) ?: throw AccountSignedOutException(callingId)
            val rt = account.refreshToken ?: run {
                lapsedIfActive(callingId)
                return@runBlocking null
            }
            val token = when (val renewal = oidc.refresh(rt)) {
                is Renewal.Renewed -> kept(account, renewal)
                Renewal.Refused -> refused(account, ::lapsedIfActive)
                is Renewal.NoAnswer -> throw unanswered(renewal)
            }
            if (accounts.accountBlocking(callingId) == null) throw AccountSignedOutException(callingId)
            given(callingId, token)
        }
    }

    /** chino-api refused the fresh token [sent] too, of a call that names no
     *  account: the sign-in of the account it is of lapsed, said where that one
     *  is active ([lapsedIfActive]) - not of whoever else is by now. */
    fun refusedBearer(sent: String?) {
        val accountId = sent?.let { synchronized(givenTo) { givenTo[it] } }
            ?: accounts.snapshotBlocking().activeAccount?.id
        accountId?.let(::lapsedIfActive)
    }

    /** [token], remembered as [accountId]'s ([givenTo]). */
    private fun given(accountId: String, token: String?): String? {
        if (token != null) {
            synchronized(givenTo) {
                givenTo.remove(token)
                givenTo[token] = accountId
                if (givenTo.size > KEPT_GIVEN) givenTo.remove(givenTo.keys.first())
            }
        }
        return token
    }

    /** [accountId]'s access token, whether or not it is the active account,
     *  renewed where it is close to expiry: for a request made under it
     *  ([cloud.nalet.chino.tv.data.api.RequestAccount]). Null where it is no
     *  longer signed in on this device, or its sign-in lapsed: no refresh
     *  token, or the provider refused it - said where it is the active
     *  account's ([lapsedIfActive]). The token it has where the provider gave
     *  no answer. */
    override fun tokenOf(accountId: String): String? = runBlocking {
        val acct = accounts.accountBlocking(accountId) ?: return@runBlocking null
        if (System.currentTimeMillis() < acct.expiresAtEpochMillis - REFRESH_SLACK_MS) {
            return@runBlocking acct.accessToken
        }
        mutex.withLock {
            val latest = accounts.accountBlocking(accountId) ?: return@runBlocking null
            if (System.currentTimeMillis() < latest.expiresAtEpochMillis - REFRESH_SLACK_MS) {
                return@runBlocking latest.accessToken
            }
            renewLocked(latest) { latest.accessToken }
        }
    }

    /** After a 401 to a request made under [accountId]: its fresh access
     *  token; null as [tokenOf]'s. */
    override fun forceRefreshOf(accountId: String): String? = runBlocking {
        mutex.withLock {
            val latest = accounts.accountBlocking(accountId) ?: return@runBlocking null
            renewLocked(latest) { throw unanswered(it) }
        }
    }

    /** chino-api refused [accountId]'s fresh token too: its sign-in lapsed. */
    override fun refusedAfterRefresh(accountId: String) = lapsedIfActive(accountId)

    /** [account]'s access token renewed with its refresh token, and kept for
     *  it; null where it has none or the provider refused it: the sign-in
     *  lapsed ([lapsedIfActive]). Where the provider gave no answer it is no
     *  lapse, and [noAnswer] says what the caller gets. Must hold [mutex]. */
    private suspend fun renewLocked(account: Account, noAnswer: (Renewal.NoAnswer) -> String?): String? =
        when (val renewal = account.refreshToken?.let { oidc.refresh(it) } ?: Renewal.Refused) {
            is Renewal.Renewed -> kept(account, renewal)
            Renewal.Refused -> refused(account, ::lapsedIfActive)
            is Renewal.NoAnswer -> noAnswer(renewal)
        }

    /** What a refused renewal of [account] comes to. Where it still holds the
     *  refresh token that was sent, its sign-in [lapsed] and there is no
     *  token. A sign-in made while the renewal was under way is not the one
     *  refused: its access token. Nothing is said of an account that has left
     *  the device. */
    private fun refused(account: Account, lapsed: (accountId: String) -> Unit): String? {
        val now = accounts.accountBlocking(account.id) ?: return null
        if (now.refreshToken != account.refreshToken) return now.accessToken
        lapsed(account.id)
        return null
    }

    /** The renewed tokens kept for [account], on disk before they are used,
     *  written off the main thread: the access token the account has then.
     *  That is the renewal's - or, where the person signed in again while it
     *  was under way, that sign-in's, which the renewal does not replace; null
     *  where the account has left the device. */
    private suspend fun kept(account: Account, renewal: Renewal.Renewed): String? =
        withContext(Dispatchers.IO) {
            // What was renewed with: none of the callers renews without one.
            accounts.updateTokensForBlocking(account.id, renewal.tokens, replacing = account.refreshToken.orEmpty())
                ?.accessToken
        }

    /** What ends a request that a 401 was answered to where the renewal got
     *  no answer: the renewal's own failure, which the HTTP client takes as
     *  the request's - it did not reach the server, and the screen says so.
     *  Returning null there would hand the 401 on, and the screen would say
     *  the person is signed out. */
    private fun unanswered(renewal: Renewal.NoAnswer): java.io.IOException = renewal.cause

    /** The sign-in of [accountId] lapsed: said where it is the active
     *  account's, whose screens go to sign-in; another's is found out when
     *  it is chosen. */
    private fun lapsedIfActive(accountId: String) {
        if (accounts.snapshotBlocking().activeAccount?.id == accountId) onLapsed(accountId)
    }

    companion object {
        // Refresh once we're within 60 s of expiry. Keycloak access tokens default to
        // 5 min so this is a comfortable margin.
        private const val REFRESH_SLACK_MS = 60_000L

        /** How many given tokens [givenTo] keeps: those of the requests that
         *  can be on their way while tokens are renewed. */
        private const val KEPT_GIVEN = 16
    }
}
