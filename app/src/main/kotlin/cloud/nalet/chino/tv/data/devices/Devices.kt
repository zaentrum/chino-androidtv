package cloud.nalet.chino.tv.data.devices

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged

/** The pause before a server that couldn't be asked about devices is asked
 *  again: doubled each time, up to the second. */
private const val ASK_AGAIN_MS = 1_000L
private const val ASK_AGAIN_MAX_MS = 60_000L

/** This long before a bearer runs out it is renewed: within the slack the
 *  account's sign-in renews it in. */
internal const val BEARER_AHEAD_MS = 45_000L

/** No sooner than this after the last one: a bearer that is as good as out
 *  is not asked about over and over. */
private const val BEARER_SOONEST_MS = 30_000L

/**
 * When the app's connection stands, the one for the whole app: while the app
 * is in front, for the account that is active, on a server with
 * `features.devices`. Put away, or another account chosen, or **Show on my
 * other devices** switched: what stood is closed, and only then is another
 * opened.
 */
internal class Devices(
    private val inFront: Flow<Boolean>,
    /** The active account's id. Asked for only once the app is in front. */
    private val account: () -> Flow<String?>,
    /** **Show on my other devices**. */
    private val shown: () -> Flow<Boolean>,
    /** `features.devices`; null where the server couldn't be asked. */
    private val offered: suspend () -> Boolean?,
    /** Keeps [account]'s connection until it is cancelled; returns only where
     *  another one took its place on the server. */
    private val keep: suspend (account: String, shown: Boolean) -> Unit,
) {
    /** The accounts whose connection here was replaced: not opened again until
     *  the app was put away and comes to the front anew. Two connections
     *  opened one right after the other can reach the server in the wrong
     *  order, and the one told so is then the one that lives. */
    private val replaced = mutableSetOf<String>()

    suspend fun run() {
        inFront.distinctUntilChanged().collectLatest { front ->
            if (!front) {
                replaced.clear()
                return@collectLatest
            }
            combine(account(), shown(), ::Pair).distinctUntilChanged().collectLatest { (id, shown) ->
                if (id != null && id !in replaced && isOffered()) {
                    keep(id, shown)
                    replaced += id
                }
            }
        }
    }

    private suspend fun isOffered(): Boolean {
        var pause = ASK_AGAIN_MS
        while (true) {
            offered()?.let { return it }
            delay(pause)
            pause = (pause * 2).coerceAtMost(ASK_AGAIN_MAX_MS)
        }
    }
}

/**
 * Returns once the bearer that runs out at [expiresAt] has been renewed, so
 * that the next connection goes with the new one before the server ends the
 * one that is open. Where it can't be told, or isn't renewed, it doesn't
 * return: the server ends the connection as the bearer runs out.
 */
internal suspend fun awaitNewBearer(
    expiresAt: suspend () -> Long?,
    renew: suspend () -> Unit,
    /** The clock [expiresAt] is told by. */
    wallClock: () -> Long,
) {
    val before = expiresAt() ?: awaitCancellation()
    delay((before - wallClock() - BEARER_AHEAD_MS).coerceAtLeast(BEARER_SOONEST_MS))
    renew()
    val after = expiresAt()
    if (after == null || after <= before) awaitCancellation()
}
