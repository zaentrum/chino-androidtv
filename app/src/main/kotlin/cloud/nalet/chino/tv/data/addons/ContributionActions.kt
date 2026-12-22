package cloud.nalet.chino.tv.data.addons

import cloud.nalet.chino.tv.data.encodeUriComponent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/*
 * An addon's actions on a TV (docs/chino, addons in the apps, 19.7): a button
 * on a page for one thing, an item of a list row's actions, which a held OK
 * opens. An action is sent to portal-api alone - POST /api/portal/
 * contributions/chino/{addon}/{key}/actions/{action}, with the values of its
 * `with` as its body - with the bearer of the account it was pressed for
 * (ContributionsHttp.action); portal-api signs a pass of its own for the
 * addon's call, so the person's token never reaches the addon (19.4.1,
 * 19.4.2). A sign-in that ran out (401) is renewed by the client, once, and
 * the action sent again; refused again, the addon refused it.
 *
 * While an action is sent its button rests, so a second press sends nothing
 * (ActionRuns), for 15 seconds at the most (withinTime). Once the addon took
 * it the TV shows the declared toast and reads the contribution again,
 * keeping what shows until the new answer is in (afterReread); where it
 * failed, the warning banner says so in the app's own sentence (19.13), no
 * toast, and nothing on the page changes. As the phone's, and chino-web's
 * lib/contributionActions.ts.
 */

// ─── the request ─────────────────────────────────────────────────────────────

/** portal-api's route for action [action] of contribution [c]. */
fun actionPath(c: Contribution, action: String): String =
    "$CONTRIBUTIONS_PATH/${encodeUriComponent(c.addon)}/${encodeUriComponent(c.key)}/actions/${encodeUriComponent(action)}"

/** What an action is sent with: the values of its `with`, as JSON. */
fun actionBody(action: ContentAction): String = JsonObject(action.with).toString()

// ─── what it came to ─────────────────────────────────────────────────────────

/** What an action came to. */
sealed interface ActionOutcome {
    /** Taken, with the toast portal-api filled; "" where the addon declares none. */
    data class Done(val toast: String) : ActionOutcome

    /** Failed: refused where portal-api or the addon said no (a 4xx), else
     *  not answered - nothing answered ([status] null), or a 5xx. */
    data class Failed(val refused: Boolean, val status: Int?) : ActionOutcome

    /** Not sent, for the account it was pressed for: another is active now.
     *  Nothing is said. */
    data object Dropped : ActionOutcome
}

/** The toast of an answer: `done.toast`, plain text, 120 characters at the
 *  most; "" where there is none. */
fun toastOf(body: JsonElement?): String {
    val done = (body as? JsonObject)?.get("done") as? JsonObject ?: return ""
    return trimText(plainText(done["toast"], ContentLimits.ACTION_TOAST))
}

/** What an answer of [status] comes to, its [body] read where it was taken;
 *  [status] null where nothing answered. */
fun outcomeOf(status: Int?, body: JsonElement?): ActionOutcome =
    if (status != null && status in 200..299) {
        ActionOutcome.Done(toastOf(body))
    } else {
        ActionOutcome.Failed(refused = status != null && status in 400..499, status = status)
    }

/** Not answered: nothing came, in time or at all. */
val NOT_ANSWERED: ActionOutcome = outcomeOf(null, null)

/** How long an action is waited for: portal-api gives the addon ten
 *  seconds, and a connection that hangs past that is no answer. */
const val ACTION_TIMEOUT_MS = 15_000L

/**
 * What [block] came to, or [late] where nothing came within [ms] on
 * [timers] - then [block] is stopped - or where it stopped by itself. What
 * it comes to after that counts for nothing; one that came in time stops
 * the timer. Stopping the caller stops [block].
 */
suspend fun <T> inTime(timers: Timers, ms: Long, late: T, block: suspend () -> T): T = coroutineScope {
    val came = CompletableDeferred<T>()
    val running = launch {
        try {
            came.complete(block())
        } finally {
            came.complete(late)
        }
    }
    // Late: the wait ends, and the block is stopped below.
    val timer = timers.after(ms) { came.complete(late) }
    try {
        came.await()
    } finally {
        timers.cancel(timer)
        running.cancel()
    }
}

/**
 * What [send] came to, or not answered where nothing came within [ms] on
 * [timers]: then the request is stopped, and an action's button never rests
 * for ever. A send that broke, or stopped by itself, is not answered.
 */
suspend fun withinTime(timers: Timers, ms: Long, send: suspend () -> ActionOutcome): ActionOutcome =
    inTime(timers, ms, NOT_ANSWERED) {
        try {
            send()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            NOT_ANSWERED
        }
    }

/**
 * Sends [action] of [c] at portal-api: what it came to. [signedIn] says, at
 * the moment of the send, whether the account it was pressed for is still
 * the one active - where it isn't, nothing is sent, and it is dropped.
 * [post] sends a path and a body under that account, with its bearer,
 * renewed where it ran out. Nothing but a send stopped leaves it: whatever
 * throws on the way - the look at who is active included - is not answered.
 */
suspend fun sendAction(
    signedIn: suspend () -> Boolean,
    post: suspend (path: String, body: String) -> ContentAnswer,
    c: Contribution,
    action: ContentAction,
): ActionOutcome {
    val answer = try {
        if (!signedIn()) return ActionOutcome.Dropped
        post(actionPath(c, action.key), actionBody(action))
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        return NOT_ANSWERED
    }
    return outcomeOf(answer.status, answer.body)
}

// ─── the question ────────────────────────────────────────────────────────────

/** The question before an action (figure 19.19, 19.13): its title and its
 *  confirming button are the action's label, its sentence the addon's, and
 *  the confirming button is the danger button where the addon marks the
 *  action so, else the emphasized one, after **cancel**. */
data class Question(val title: String, val sentence: String, val cancel: String, val confirm: String, val danger: Boolean)

const val CANCEL = "cancel"

/** The question [action] asks first; null where the addon declares none:
 *  the action is sent at once. */
fun questionOf(action: ContentAction): Question? {
    if (action.confirm.isEmpty()) return null
    return Question(title = action.label, sentence = action.confirm, cancel = CANCEL, confirm = action.label, danger = action.danger)
}

/** "That didn't work: requests refused it." or "… didn't answer." (19.13). */
fun actionFailed(refused: Boolean, addonTitle: String): String =
    "That didn't work: $addonTitle ${if (refused) "refused it." else "didn't answer."}"

// ─── one at a time ───────────────────────────────────────────────────────────

/** One button: an action by its key and its values, so a list's rows, each
 *  with its own values, are buttons of their own. */
fun actionId(action: ContentAction): String =
    "${action.key} ${action.with.keys.sorted().joinToString(",") { "$it=${action.with.getValue(it)}" }}"

// ─── one row, from one read to the next ──────────────────────────────────────

/** A list as one read showed it, its rows followed from the read before. */
data class FollowedRows(
    val items: List<ListItem>,
    /** Each row's own key, no two alike: the same as long as it is the same row. */
    val keys: List<String>,
    /** Each row's count of the reads its open menu had to close at. */
    val closes: List<Int>,
    /** The number of the next key told apart by one. */
    val next: Int,
)

private fun canonical(values: Map<String, Any>): String = values.toSortedMap().toString()

/** What a row is known by, and its title: all it takes to find it again. */
data class RowKnown(val by: String, val title: String)

/** What a row is known by: where it leads and the values its actions carry,
 *  not their names; its title where it has neither. */
fun knownRow(row: ListItem): RowKnown {
    val values = row.actions.filter { it.with.isNotEmpty() }.map { canonical(it.with) }.distinct().sorted()
    val open = when (val o = row.open) {
        is ContentOpen.Item -> "item ${o.item}"
        is ContentOpen.Page -> "page ${o.key} ${canonical(o.with)}"
        null -> null
    }
    val by = if (open == null && values.isEmpty()) "title ${row.title}" else "row $open ${values.joinToString(" ")}"
    return RowKnown(by, row.title)
}

/** The places of each of [names], by name. */
private fun placesBy(names: List<String>): Map<String, List<Int>> = names.indices.groupBy { names[it] }

/** For each row of [now], the place in [was] of the row it is, null for a new
 *  one; and what rows were known by where one of several so known left. */
private fun matchRows(was: List<RowKnown>, now: List<RowKnown>): Pair<Array<Int?>, Set<String>> {
    val from = arrayOfNulls<Int>(now.size)
    val taken = HashSet<Int>()
    fun match(j: Int, i: Int) {
        from[j] = i
        taken += i
    }
    val parted = HashSet<String>()
    val byNow = placesBy(now.map { it.by })
    for ((id, olds) in placesBy(was.map { it.by })) {
        val news = byNow[id].orEmpty()
        if (olds.size == 1 && news.size == 1) {
            match(news[0], olds[0])
            continue
        }
        val free = news.toMutableList()
        val pairs = mutableListOf<Pair<Int, Int>>()
        for (i in olds) {
            val at = free.indexOfFirst { now[it].title == was[i].title }
            if (at >= 0) pairs += free.removeAt(at) to i
        }
        if (pairs.size == olds.size) {
            pairs.forEach { (j, i) -> match(j, i) }
        } else if (olds.size > 1) {
            parted += id
        }
    }
    val titles = placesBy(now.map { it.title })
    for ((title, olds) in placesBy(was.map { it.title })) {
        val news = titles[title].orEmpty()
        if (olds.size == 1 && news.size == 1 && olds[0] !in taken && from[news[0]] == null) match(news[0], olds[0])
    }
    return from to parted
}

/** Where the row that stood at [at] of the rows [was] stands in [items] now:
 *  itself where it can be followed, else the one in its place. Past the
 *  list's end, the last where something is on its way (19.8), else null. */
fun rowFoundAgain(was: List<RowKnown>, at: Int, items: List<ListItem>): Int? {
    val followed = matchRows(was, items.map(::knownRow)).first.indexOf(at)
    if (followed >= 0) return followed
    if (at < items.size) return at
    return items.lastIndex.takeIf { it >= 0 && items.any { row -> row.progress != null } }
}

/**
 * The rows of a list just read, followed from the read [before] (null for the
 * first), as chino-web's followRows. A row is the one known by the same
 * ([knownBy]). Rows known by the same are told apart by their titles; where
 * one of them left, no menu of theirs stays open. A row that can't be matched
 * so is the one of its title, where that title stands once in both reads. Any
 * other row is a new one. A new row's key is made of what it is known by and
 * its title, so a page drawn anew knows its rows again.
 */
fun followRows(before: FollowedRows?, items: List<ListItem>): FollowedRows {
    val known = items.map(::knownRow)
    val old = before?.items.orEmpty().map(::knownRow)
    val (from, parted) = matchRows(old, known)
    var next = before?.next ?: 2
    // No new row takes the key of a row of the read before.
    val used = HashSet(before?.keys.orEmpty())
    val keys = items.indices.map { j ->
        from[j]?.let { return@map before!!.keys[it] }
        val base = "${known[j].by} ${known[j].title}"
        var key = base
        while (!used.add(key)) key = "$base #${next++}"
        key
    }
    val closes = from.map { i -> if (i == null) 0 else before!!.closes[i] + (if (old[i].by in parted) 1 else 0) }
    return FollowedRows(items, keys, closes, next)
}

/**
 * The actions of one page: [run] sends an action in [scope] while its button
 * rests ([busy]), unless that button is sent already; [changed] is called
 * whenever one starts or stops resting. Once [stop]ped - the page went -
 * what an action under way comes to settles nothing; the request is not
 * stopped, as it may have reached the addon already. Used from one thread.
 */
class ActionRuns(private val scope: CoroutineScope, private val changed: () -> Unit) {
    private val sent = mutableSetOf<String>()
    private var open = true

    /** Whether the button of [action] is sent now. */
    fun busy(action: ContentAction): Boolean = actionId(action) in sent

    /** Sends [action] with [send] and hands [settle] what it came to; false,
     *  and nothing sent, where its button is sent already or the page went. */
    fun run(action: ContentAction, send: suspend () -> ActionOutcome, settle: (ActionOutcome) -> Unit): Boolean {
        val id = actionId(action)
        if (!open || id in sent) return false
        sent += id
        changed()
        scope.launch {
            val outcome = try {
                send()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                NOT_ANSWERED
            }
            sent -= id
            if (!open) return@launch
            changed()
            settle(outcome)
        }
        return true
    }

    /** The page went: nothing settles any more. */
    fun stop() {
        open = false
        sent.clear()
    }
}

// ─── the content read again ──────────────────────────────────────────────────

/**
 * What a page shows once its content, read again after an action, came to:
 * the new answer; that the contribution is gone, where the read says so
 * (404); and otherwise what it showed before - a read again that failed
 * changes nothing on the page.
 */
fun afterReread(before: ContentRead, again: ContentRead): ContentRead = when {
    again is ContentRead.Answered -> again
    again is ContentRead.Failed && again.status == 404 -> again
    else -> before
}

// ─── the toasts ──────────────────────────────────────────────────────────────

/** How long a toast stays, and how many show at once (the design system's). */
const val TOAST_MS = 5_000L
const val TOASTS_AT_ONCE = 3

data class Toast(val id: Int, val text: String)

/** The toasts that show, the newest last; each leaves by itself after five
 *  seconds on [timers]. [changed] is told whenever they change. */
class Toasts(private val timers: Timers, private val changed: (List<Toast>) -> Unit) {
    private var list: List<Toast> = emptyList()
    private var next = 1
    private val timer = mutableMapOf<Int, Any>()

    val shown: List<Toast> get() = list

    private fun drop(id: Int) {
        timer.remove(id)?.let(timers::cancel)
        list = list.filter { it.id != id }
    }

    /** Shows [text]; nothing for none. The oldest goes where more than three would show. */
    fun show(text: String) {
        if (text.isEmpty()) return
        val id = next++
        list = list + Toast(id, text)
        while (list.size > TOASTS_AT_ONCE) drop(list.first().id)
        timer[id] = timers.after(TOAST_MS) {
            if (timer.containsKey(id)) {
                drop(id)
                changed(list)
            }
        }
        changed(list)
    }

    /** Every toast goes now, and none of their timers runs. */
    fun clear() {
        timer.keys.toList().forEach(::drop)
        list = emptyList()
        changed(list)
    }
}
