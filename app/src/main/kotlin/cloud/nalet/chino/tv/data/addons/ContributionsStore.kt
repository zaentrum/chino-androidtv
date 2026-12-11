package cloud.nalet.chino.tv.data.addons

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

/*
 * The list of what the server's addons add, as the TV keeps it (docs/chino,
 * addons in the apps, 19.8 and change 19.C16).
 *
 * The list is the person's on one server: it is kept for the server and the
 * account it was answered for - one copy on the TV at a time, with the
 * answer's tag - and dropped when either changes: another account chosen on
 * who's watching, the account removed, deleted or signed out, another server
 * connected (the app starts over for it, this store with it). The copy is
 * drawn at once while the list is asked again with its tag; a 304 keeps it,
 * an answer replaces it, a 404 drops it, and an error keeps what shows.
 *
 * While the server can't be reached - a read of the list with no answer - no
 * contribution shows; the copy stays for the next answer.
 *
 * Every read is the account's and the server's it was asked for: an answer
 * that comes once another account is chosen, or after its own account left
 * the TV, keeps nothing and drops nothing; only the read asked last keeps
 * what it is answered. Nothing of a contribution's content is kept here: a
 * place asks for it when it opens.
 */

/** How often the list is asked again while the app is in front. */
const val CONTRIBUTIONS_POLL_MS = 5 * 60_000L

/** Whose list: the server the TV is connected to, and the account active on
 *  it - its OpenID subject. */
data class ListSubject(val server: String, val account: String)

/** What a read of the list came to, where something answered: the status,
 *  and for a 200 the answer's ETag and its body - null where it couldn't be
 *  read. A read that nothing answered throws. */
data class ListAnswer(val status: Int, val tag: String = "", val body: JsonElement? = null)

/** The copy the TV keeps: whose list it is, the answer's tag, and the answer
 *  as it came. */
data class KeptList(val server: String, val account: String, val tag: String, val body: String) {
    val subject: ListSubject get() = ListSubject(server, account)
}

/** Where the TV keeps its one copy of a list. */
interface KeptLists {
    /** The copy kept, of whichever server and account; null for none. */
    fun read(): KeptList?

    /** Keeps [copy], in the place of any other. */
    suspend fun keep(copy: KeptList)

    /** Drops the copy kept where it is [subject]'s. */
    suspend fun drop(subject: ListSubject)

    /** Drops the copy kept where it is anyone's but [subject]'s. */
    suspend fun dropAllBut(subject: ListSubject?)
}

/** What the TV knows of the list for the account active. */
sealed interface ListKnown {
    /** Not answered yet. */
    data object Waiting : ListKnown

    /** Answered with the list, an unchanged one, or none: after it an error
     *  keeps what shows. */
    data object Answered : ListKnown

    /** The server offers no list (features.extensions isn't true). */
    data object Off : ListKnown

    /** The server can't be reached: nothing shows. */
    data object Unreachable : ListKnown

    /** Before any answer, a read the server answered with an error, or with
     *  an answer that isn't a list (status 0). */
    data class Failed(val status: Int) : ListKnown
}

/** What the TV shows of the list, for the account active. */
data class ContributionsView(
    val contributions: List<Contribution>,
    /** When portal-api read the list shown; "" for none. */
    val readAt: String,
    val known: ListKnown,
)

/** What shows where nothing does. */
val NO_CONTRIBUTIONS = ContributionsView(emptyList(), "", ListKnown.Waiting)

/** The parts of the TV a store reads through. */
interface ContributionsParts {
    /** What the server says of features.extensions in /api/config: true
     *  where it says so, false where it answered without it, null where it
     *  hasn't answered in this session - a start without the server. Never
     *  throws. */
    fun offered(): Boolean?

    /** Asks the server what it offers where it hasn't said yet. Never throws
     *  but for cancellation. */
    suspend fun learnOffered() {}

    /** The server and the account active now; null for no account. Never
     *  throws. */
    fun subject(): ListSubject?

    /** GET /api/portal/contributions/chino?schema=1 under [account], with its
     *  bearer, naming the copy's [tag] where there is one. Throws where
     *  nothing answered - [account] signed out meanwhile among it. */
    suspend fun fetch(account: String, tag: String?): ListAnswer

    val kept: KeptLists
}

private val keptJson = Json { ignoreUnknownKeys = true }

/** The list a kept copy holds, null where it holds none the TV can read. */
internal fun listOfCopy(copy: KeptList?): ContributionList? =
    copy?.let { runCatching { contributionListOf(keptJson.parseToJsonElement(it.body)) }.getOrNull() }

/**
 * The store of the list for the TV's server and its account active: [view]
 * is what shows; [read] asks for the list again; [forget] drops an account's
 * list as it leaves the TV; [accountChanged] says that the account active
 * changed.
 */
class ContributionsStore(private val parts: ContributionsParts) {
    private val lock = Mutex()

    // The copy of the subject the TV is with now, as answered or kept;
    // another subject's is never held.
    private var answered: KeptList? = null

    // Per subject: the count of the read asked last, which alone keeps what
    // it is answered; and the count at the account's leaving, before which no
    // read keeps anything.
    private var asks = 0
    private val lastAsked = mutableMapOf<ListSubject, Int>()
    private val leftAt = mutableMapOf<ListSubject, Int>()

    // The server didn't answer the last read: nothing shows until one does.
    private var unreachable = false

    // The subjects whose list was answered; and why a read failed before one was.
    private val settled = mutableSetOf<ListSubject>()
    private val failedAs = mutableMapOf<ListSubject, Int>()

    // The subject the store was last told it is with.
    private var current: ListSubject? = null

    private val _view = MutableStateFlow(NO_CONTRIBUTIONS)

    /** The list for the account active, and what the TV knows of it. */
    val view: StateFlow<ContributionsView> = _view.asStateFlow()

    private fun copyOf(subject: ListSubject): KeptList? {
        answered?.let { if (it.subject == subject) return it }
        return runCatching { parts.kept.read() }.getOrNull()?.takeIf { it.subject == subject }
    }

    private fun known(subject: ListSubject?): ListKnown = when {
        parts.offered() == false -> ListKnown.Off
        subject == null -> ListKnown.Waiting
        unreachable -> ListKnown.Unreachable
        subject in settled -> ListKnown.Answered
        else -> failedAs[subject]?.let { ListKnown.Failed(it) } ?: ListKnown.Waiting
    }

    // The copy last read into a list, so an unchanged one is read once.
    private var parsed: Pair<KeptList, ContributionList?>? = null

    private fun listIn(copy: KeptList?): ContributionList? {
        if (copy == null) return null
        parsed?.let { (c, list) -> if (c == copy) return list }
        return listOfCopy(copy).also { parsed = copy to it }
    }

    /** What shows now: the copy of the account active, where the server
     *  offers the list and can be reached. */
    internal fun viewNow(): ContributionsView {
        val subject = parts.subject()
        val known = known(subject)
        val list = if (subject == null || known == ListKnown.Off || known == ListKnown.Unreachable) {
            null
        } else {
            listIn(copyOf(subject))
        }
        return ContributionsView(list?.contributions.orEmpty(), list?.readAt.orEmpty(), known)
    }

    private fun publish() {
        _view.value = viewNow()
    }

    /**
     * The account active, or the server, changed: the copy of anyone else
     * goes - from the TV, and from what the store holds - and what shows is
     * the new account's, nothing until its list is answered.
     */
    suspend fun accountChanged() {
        lock.withLock {
            val subject = parts.subject()
            if (subject != current) {
                // Nothing of the one before holds for this one: not its
                // list, nor that it was answered. A server that didn't
                // answer is out of reach for this one too, until it does.
                current = subject
                settled.clear()
                failedAs.clear()
            }
            if (answered?.subject != subject) answered = null
            runCatching { parts.kept.dropAllBut(subject) }
            publish()
        }
    }

    /**
     * Asks for the list again, for the account active; nothing where the
     * server doesn't offer it - and a copy kept from before it stopped
     * offering it goes - and nothing without an account active. Where the
     * server hasn't said yet and doesn't answer the question, the copy stays
     * for when it does, and nothing shows meanwhile: the server can't be
     * reached.
     */
    suspend fun read() {
        if (parts.offered() == null) parts.learnOffered()
        val me = parts.subject()
        when (parts.offered()) {
            false -> {
                lock.withLock {
                    if (me != null) {
                        if (answered?.subject == me) answered = null
                        runCatching { parts.kept.drop(me) }
                    }
                    publish()
                }
                return
            }
            null -> {
                lock.withLock {
                    unreachable = true
                    publish()
                }
                return
            }
            true -> Unit
        }
        if (me == null) return
        val (mine, copy) = lock.withLock {
            val n = ++asks
            lastAsked[me] = n
            n to copyOf(me)
        }
        val answer = try {
            parts.fetch(me.account, copy?.tag?.takeIf { it.isNotEmpty() })
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            lock.withLock {
                // As an answer: a later read, the account gone meanwhile, or
                // another active - this one marks nothing.
                if (lastAsked[me] != mine || (leftAt[me] ?: 0) >= mine) return
                if (parts.subject() != me) return
                if (!unreachable) {
                    unreachable = true
                    publish()
                }
            }
            return
        }
        lock.withLock {
            // A later read answers, or the account left meanwhile, or another
            // is active now, or the TV is with another server: this one keeps
            // nothing, and drops nothing.
            if (lastAsked[me] != mine || (leftAt[me] ?: 0) >= mine) return
            if (parts.subject() != me) return
            unreachable = false
            val list = if (answer.status == 200) contributionListOf(answer.body) else null
            if (list != null || answer.status == 304 || answer.status == 404) {
                settled += me
                failedAs.remove(me)
            } else if (me !in settled) {
                // A body that isn't a list is the server's failure.
                failedAs[me] = if (answer.status == 200) 0 else answer.status
            }
            when {
                list != null -> {
                    val kept = KeptList(me.server, me.account, answer.tag, answer.body.toString())
                    answered = kept
                    runCatching { parts.kept.keep(kept) }
                }
                // The copy is the list.
                answer.status == 304 -> if (copy != null) answered = copy
                // No list here: a server that serves none, whatever it said.
                answer.status == 404 -> {
                    answered = null
                    runCatching { parts.kept.drop(me) }
                }
            }
            publish()
        }
    }

    /** The account [account] left the TV - removed on who's watching,
     *  deleted, signed out, or cleared by Change server: its list goes, held
     *  and kept, and no read asked before keeps anything. */
    suspend fun forget(account: String) {
        lock.withLock {
            // The copy kept from an earlier start too, which no read of this
            // one may have touched.
            val keptBefore = runCatching { parts.kept.read()?.subject }.getOrNull()
            val subjects = (lastAsked.keys + settled + failedAs.keys + listOfNotNull(answered?.subject, parts.subject(), keptBefore))
                .filter { it.account == account }
                .toSet()
            for (s in subjects) {
                settled -= s
                failedAs -= s
                leftAt[s] = ++asks
                runCatching { parts.kept.drop(s) }
            }
            if (answered?.account == account) answered = null
            publish()
        }
    }
}

/**
 * Reads the list once now and then every [everyMs] for as long as it is let
 * run - while the app is in front: the app shown again reads at once, and
 * the next timed read is [everyMs] after it.
 */
suspend fun keepReading(read: suspend () -> Unit, everyMs: Long = CONTRIBUTIONS_POLL_MS) {
    while (true) {
        read()
        delay(everyMs)
    }
}
