package cloud.nalet.chino.tv.ui.addons

import cloud.nalet.chino.tv.data.addons.ContentRead
import cloud.nalet.chino.tv.data.addons.Contribution
import cloud.nalet.chino.tv.data.addons.ContributionsView
import cloud.nalet.chino.tv.data.addons.Leads
import cloud.nalet.chino.tv.data.addons.ListKnown
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.concurrent.CopyOnWriteArrayList

/*
 * What the slots' tests ask through: the person's list of contributions, a
 * read answered as the test says, and where a card went.
 */

/**
 * An [AddonReads] for the account "viewer" with [list] as the person's list:
 * each read is recorded ("key words" or "key title"), and answered with what
 * [answer] says for the contribution and its values - at once, or once the
 * test answers it where [answer] gives null ([held]). The list is as [known]
 * says until the test sets another ([listNow]); each time the list is asked
 * for again is counted.
 */
internal class ListedReads(
    list: List<Contribution>,
    known: ListKnown = ListKnown.Answered,
    private val answer: (Contribution, Map<String, String>) -> ContentRead? = { _, _ -> null },
) : AddonReads {
    val asked = CopyOnWriteArrayList<String>()
    val held = HashMap<String, CompletableDeferred<ContentRead?>>()
    val listNow = MutableStateFlow(ContributionsView(list, "2026-11-02T12:00:00Z", known))
    var listAskedAgain = 0
        private set
    override val origin: String = ORIGIN
    override val view: StateFlow<ContributionsView> = listNow
    override fun account(): String = "viewer"
    override fun askListAgain() {
        listAskedAgain++
    }

    override suspend fun read(account: String, c: Contribution, values: Map<String, String>): ContentRead? {
        val what = "${c.key} ${values.values.joinToString()}"
        asked += what
        answer(c, values)?.let { return it }
        val later = CompletableDeferred<ContentRead?>()
        synchronized(held) { held[what] = later }
        return later.await()
    }

    /** Answers the read held for [what] ("key words"). */
    fun answer(what: String, read: ContentRead) = synchronized(held) { held.getValue(what) }.complete(read)
}

/** Where cards went: the TV's way, recorded - a library title's page, and
 *  an addon's page where [pages]. */
internal class RecordedGo(private val pages: Boolean = false, private val then: (Leads) -> Unit = {}) : AddonGo {
    val went = CopyOnWriteArrayList<Leads>()
    override fun goes(leads: Leads): Boolean = leads is Leads.Title || pages
    override fun go(leads: Leads) {
        went += leads
        then(leads)
    }
}
