package cloud.nalet.chino.tv.data

import cloud.nalet.chino.tv.data.api.ChinoApi
import cloud.nalet.chino.tv.data.api.RequestAccount
import cloud.nalet.chino.tv.data.model.WrongSaid
import cloud.nalet.chino.tv.data.model.WrongState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicLong

/** How long a press waits for its answer before it counts as not sent. */
const val WRONG_WAITS_MS = 15_000L

/** A title as one account sees it. */
data class WrongKey(val accountId: String, val itemId: String)

/** What a title's menu shows of the person's word: null for none; [failed]
 *  where the last press didn't arrive. The state is then as before it, so the
 *  next press makes the same one again. */
data class WrongShown(val state: WrongState? = null, val failed: Boolean = false)

/**
 * What each account said of each title (docs/chino, title actions 6.5.5),
 * kept while the app runs and by no screen: a row drawn anew, a season closed
 * and opened, or a page left and opened again shows the same, and an answer
 * that comes late goes to the account that pressed.
 */
class WrongTitles(
    private val api: ChinoApi,
    /** Where the presses run: no screen's. */
    private val scope: CoroutineScope,
) {
    private class Title {
        var pressing = false

        /** While a press is on its way: what stands if it doesn't arrive. */
        var fallback: WrongState? = null

        /** [mark] as the newest word taken was asked for, or answered. */
        var newest = 0L
    }

    /** Also the lock under which [_shown] changes. */
    private val titles = mutableMapOf<WrongKey, Title>()
    private val clock = AtomicLong()

    private val _shown = MutableStateFlow<Map<WrongKey, WrongShown>>(emptyMap())
    val shown: StateFlow<Map<WrongKey, WrongShown>> = _shown.asStateFlow()

    /** A read notes this as it is asked ([read]). */
    fun mark(): Long = clock.incrementAndGet()

    /**
     * A read of [itemId] under [accountId], asked at [askedAt], said [said].
     * One asked before the newest word taken is left out: it can't know it.
     * A state other than the one shown leaves no failed press behind; the
     * same one keeps "not sent". While a press is on its way it is only kept
     * for that press's failure.
     */
    fun read(accountId: String, itemId: String, said: WrongSaid, askedAt: Long) {
        val state = (said as? WrongSaid.Says ?: return).state
        val key = WrongKey(accountId, itemId)
        synchronized(titles) {
            val title = titles.getOrPut(key) { Title() }
            if (askedAt < title.newest) return
            title.newest = askedAt
            if (title.pressing) title.fallback = state
            else if (state != of(key).state) show(key, WrongShown(state))
        }
    }

    /**
     * A press on the item of [itemId], under [account], with its bearer: a
     * reported title's word is taken back, anything else reports it. It shows
     * what it asks at once, then what the server answers; one that doesn't
     * arrive goes back and says so. One at a time for each title and account.
     * Nothing of it is logged.
     */
    fun press(account: RequestAccount, itemId: String) {
        val key = WrongKey(account.accountId, itemId)
        val before: WrongState?
        val report: Boolean
        val pressed: Title
        synchronized(titles) {
            val title = titles.getOrPut(key) { Title() }
            pressed = title
            if (title.pressing) return
            before = of(key).state
            report = before != WrongState.Reported
            title.pressing = true
            title.fallback = before
            show(key, WrongShown(WrongState.Reported.takeIf { report }))
        }
        scope.launch {
            val answer = send(account, itemId, report)
            synchronized(titles) {
                // The account has left meanwhile ([forget]): nothing to keep.
                if (titles[key] !== pressed) return@synchronized
                val title = pressed
                title.pressing = false
                if (answer == null) {
                    // A read meanwhile that says another state has the
                    // server's word, and the press is moot.
                    show(key, WrongShown(title.fallback, failed = title.fallback == before))
                } else {
                    title.newest = mark()
                    show(key, WrongShown(answer.state))
                }
            }
        }
    }

    /** [accountId] has left this TV: what it said of any title goes with it,
     *  and so does the answer of a press still on its way. */
    fun forget(accountId: String) {
        synchronized(titles) {
            titles.keys.removeAll { it.accountId == accountId }
            _shown.value = _shown.value.filterKeys { it.accountId != accountId }
        }
    }

    /** The state the server answers, or null for a press that didn't arrive:
     *  anything but a 200 that says one, and no answer in [WRONG_WAITS_MS]. */
    private suspend fun send(account: RequestAccount, itemId: String, report: Boolean): WrongSaid.Says? = try {
        withTimeoutOrNull(WRONG_WAITS_MS) {
            val response = if (report) api.reportWrong(itemId, account) else api.takeBackWrong(itemId, account)
            response.body()?.state?.takeIf { response.code() == 200 } as? WrongSaid.Says
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    private fun of(key: WrongKey): WrongShown = _shown.value[key] ?: WrongShown()

    private fun show(key: WrongKey, shown: WrongShown) {
        _shown.value = _shown.value + (key to shown)
    }
}
