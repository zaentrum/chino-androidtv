package cloud.nalet.chino.tv.data

import cloud.nalet.chino.tv.data.api.AccountSignedOutException
import cloud.nalet.chino.tv.data.api.ChinoApi
import cloud.nalet.chino.tv.data.api.RequestAccount
import cloud.nalet.chino.tv.data.api.Watchlist
import cloud.nalet.chino.tv.data.auth.ActiveChoice
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CompletableJob
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * In-memory cache of the user's named watchlists + likes shared across the
 * whole app. Mirrors chino-web's hooks/useUserFlags pattern: one fetch per
 * kind on first access, optimistic toggle, server reconciliation: the writes
 * of one flag go one after another, and once all of them are answered it
 * shows what the server last had, so a refused press leaves no trace.
 *
 * Named lists: each user always has a default list ("Watchlist", isDefault).
 * We expose three derived StateFlows:
 *  - [savedItems]   — item ids in >=1 list.
 *  - [watchlist]    — item ids in the DEFAULT list only: what the bookmark
 *                     on a title's page, its episode rows, cards and Zap
 *                     shows and toggles (docs/chino, title actions).
 *  - [memberships]  — item id → the list ids that contain it (powers the
 *                     add-to-list picker checkmarks).
 * Plus [lists] for the watchlist surface chips.
 *
 * Lives in [AppContainer] so DetailScreen, library cards, and the watchlist
 * tab all see the same StateFlows.
 *
 * The cache holds one account's lists and likes: those of the choice of the
 * account that was active when they were loaded. Another account chosen on
 * who's watching starts it from nothing (change P.C16 of the specification),
 * and nothing read for one choice is shown under another: what is read is
 * published only once the choice is known to be the same.
 */
class UserFlagsRepository(
    private val api: ChinoApi,
    /** Where the toggles' requests run. */
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    /** How often the active account has changed so far, read without the
     *  store ([cloud.nalet.chino.tv.data.auth.AccountStore.activeChangesNow]):
     *  a press made after another account was chosen is never marked with the
     *  one before, also before the change has reached [activeIs]. */
    private val activeChanges: () -> Long,
    /** Who is active now, and which choice of them; blocking, so it is read
     *  off the main thread. */
    private val activeChoice: () -> ActiveChoice,
) {
    private val mutex = Mutex()

    /** A flag a press writes: [itemId] in the list [list] ([DEFAULT_LIST] for
     *  the default list, loaded or not), or liked where [list] is null. */
    private data class Flag(val list: String?, val itemId: String)

    /** The writes of one flag not answered yet, pressed while the active
     *  account had changed [changes] times: under one choice of one account,
     *  also where the cache did not hold that choice yet. */
    private class Out(
        val changes: Long,
        /** Whose they are; null until the first of them knows. */
        var accountId: String?,
        /** What the server last had. */
        var server: Boolean,
    ) {
        /** What the latest press asked for. */
        var pressed = server

        /** How many are not answered yet. */
        var count = 0

        /** How often the active account had changed as the last of them was
         *  taken; null while none was. From then on a read of their choice,
         *  which may have been asked before it, says nothing newer. */
        var takenAt: Long? = null
    }

    /** The flags with writes out; also the lock under which they and the flows
     *  change together. */
    private val out = mutableMapOf<Flag, Out>()

    /** A write's place among those of its flag: [account], whose it is (null:
     *  nobody's, not sent), and [answered], done once it is. */
    private class Turn(
        val account: CompletableDeferred<String?> = CompletableDeferred(),
        val answered: CompletableJob = Job(),
    )

    /** The writes of each flag not answered yet, in the order pressed. A press
     *  goes after those of its own account, never after another's. Touched by
     *  the presses alone. */
    private val turns = mutableMapOf<Flag, List<Turn>>()

    /** The choice the cache holds, or null while it holds nothing. Written
     *  under [mutex]. */
    @Volatile
    private var cachedFor: ActiveChoice? = null

    /** How often the active account had changed in the newest choice
     *  [activeIs] found active: a press is made under the choice the cache
     *  holds only where that one is as new, never under one gone by then. */
    @Volatile
    private var newestChoice: Long = Long.MIN_VALUE

    private suspend fun choiceNow(): ActiveChoice = withContext(Dispatchers.IO) { activeChoice() }

    /** All of the user's lists — default first, then others by createdAt asc. */
    private val _lists = MutableStateFlow<List<Watchlist>>(emptyList())
    val lists: StateFlow<List<Watchlist>> = _lists.asStateFlow()

    /** item id → list ids containing it. The authoritative membership cache. */
    private val _memberships = MutableStateFlow<Map<String, Set<String>>>(emptyMap())
    val memberships: StateFlow<Map<String, Set<String>>> = _memberships.asStateFlow()

    /** Item ids in >=1 list — the "saved" set for badges + the detail icon. */
    private val _savedItems = MutableStateFlow<Set<String>>(emptySet())
    val savedItems: StateFlow<Set<String>> = _savedItems.asStateFlow()

    /** Item ids in the DEFAULT list (back-compat with the old single watchlist). */
    private val _watchlist = MutableStateFlow<Set<String>>(emptySet())
    val watchlist: StateFlow<Set<String>> = _watchlist.asStateFlow()
    private var watchlistLoaded = false

    private val _likes = MutableStateFlow<Set<String>>(emptySet())
    val likes: StateFlow<Set<String>> = _likes.asStateFlow()
    private var likesLoaded = false

    val defaultListId: String?
        get() = _lists.value.firstOrNull { it.isDefault }?.id

    /** Idempotent — call from screens that need the flags. Returns when cache is warm. */
    suspend fun warm() {
        mutex.withLock {
            val choice = choiceNow()
            if (cachedFor != choice) {
                resetLocked()
                cachedFor = choice
            }
            // Read into locals: nothing is shown before the choice is checked.
            var lists: Lists? = null
            var flatWatchlist: Set<String>? = null
            var likes: Set<String>? = null
            if (!watchlistLoaded) {
                // The named-lists overview gives us the default list + its
                // item ids in one place; the flat /watchlist GET stays the
                // back-compat fallback if the lists endpoint isn't reachable.
                lists = runCatching { fetchLists() }.getOrNull()
                if (lists == null) flatWatchlist = runCatching { api.getWatchlist().items.toSet() }.getOrNull()
            }
            if (!likesLoaded) likes = runCatching { api.getLikes().items.toSet() }.getOrNull()
            // Chosen anew while they were read: they are another choice's, and
            // none of it is shown.
            if (choiceNow() != choice) {
                resetLocked()
                return@withLock
            }
            lists?.let(::publishLocked)
            flatWatchlist?.let { ids ->
                synchronized(out) {
                    _watchlist.value = ids
                    _savedItems.value = ids
                    keepPressedLocked { flag -> if (flag.list == DEFAULT_LIST) flag.itemId in ids else null }
                }
                watchlistLoaded = true
            }
            likes?.let { ids ->
                synchronized(out) {
                    _likes.value = ids
                    keepPressedLocked { flag -> if (flag.list == null) flag.itemId in ids else null }
                }
                likesLoaded = true
            }
        }
    }

    /** The lists overview with what each list holds; [unread]: the lists
     *  whose contents could not be read. */
    private class Lists(
        val lists: List<Watchlist>,
        val memberships: Map<String, Set<String>>,
        val defaultIds: Set<String>,
        val unread: Set<String>,
    )

    /** Reads the lists overview + their contents; shows nothing. */
    private suspend fun fetchLists(): Lists {
        val lists = api.getWatchlists().lists
        // Fan out the per-list contents so we can rebuild the membership map +
        // the default/saved sets. Lists are bounded (<=50) and each is a small
        // id array, so the serial walk stays cheap.
        val membership = mutableMapOf<String, MutableSet<String>>()
        var defaultIds: Set<String> = emptySet()
        val unread = mutableSetOf<String>()
        for (list in lists) {
            val detail = runCatching { api.getWatchlistDetail(list.id) }.getOrNull()
            if (detail == null) {
                unread += list.id
                continue
            }
            if (list.isDefault) defaultIds = detail.items.toSet()
            for (id in detail.items) membership.getOrPut(id) { mutableSetOf() }.add(list.id)
        }
        return Lists(lists, membership.mapValues { it.value.toSet() }, defaultIds, unread)
    }

    /** Shows [l]. Must hold [mutex]. */
    private fun publishLocked(l: Lists) {
        synchronized(out) {
            _lists.value = l.lists
            _memberships.value = l.memberships
            _savedItems.value = l.memberships.keys
            _watchlist.value = l.defaultIds
            val defId = defaultListId
            keepPressedLocked { flag ->
                val id = if (flag.list == DEFAULT_LIST) defId else flag.list
                when {
                    id == null || id in l.unread -> null
                    id == defId -> flag.itemId in l.defaultIds
                    else -> id in l.memberships[flag.itemId].orEmpty()
                }
            }
        }
        watchlistLoaded = true
    }

    /** Something was just read from the server: a flag of the cache's choice
     *  with a write out goes on showing its press, and what [read] gives for it
     *  (null: not covered) is what the server has, unless it took one of the
     *  writes since. Must hold [mutex] and [out]. */
    private fun keepPressedLocked(read: (Flag) -> Boolean?) {
        for ((flag, writes) in out) {
            if (writes.changes != cachedFor?.changes) continue
            if (writes.takenAt == null) read(flag)?.let { writes.server = it }
            show(flag, if (writes.count > 0) writes.pressed else writes.server)
        }
    }

    /** Reads the lists again and shows them, where the cache still holds the
     *  choice that is active once they are read. Must hold [mutex]. */
    private suspend fun reloadListsLocked() {
        val choice = cachedFor ?: return
        val lists = runCatching { fetchLists() }.getOrNull() ?: return
        if (cachedFor == choice && choiceNow() == choice) publishLocked(lists)
    }

    /** Forgets the cached lists and likes: the account they belong to is
     *  signed out, or another account is chosen. The next [warm] loads them
     *  for whoever is active then. */
    suspend fun clear() {
        mutex.withLock { resetLocked() }
    }

    /** [accountId] is the active account now: lists and likes of another are
     *  gone from the screens at once, before any screen of the new one asks,
     *  and forgotten once a read in flight for them has let go of the cache;
     *  a press from then on goes out under the account active as its request
     *  is made, not under theirs.
     *  Where the cache is the active choice's already - a change that came
     *  late, after the account was chosen again and loaded anew - nothing
     *  goes. Waits for nothing; reads the account store, so it is called off
     *  the main thread. */
    fun activeIs(accountId: String?) {
        val held = cachedFor
        val now = runCatching(activeChoice).getOrNull()
        // From here on a press is not made under a choice before the active
        // one, though the cache still holds it while a read for it holds the
        // cache - the reset below waits for that read.
        val newest = now?.changes ?: held?.takeIf { it.accountId != accountId }?.let { it.changes + 1 }
        if (newest != null && newest > newestChoice) newestChoice = newest
        val current = held != null && (if (now != null) held == now else held.accountId == accountId)
        if (current) return
        // Also where the cache holds nothing: a toggle made before any warm
        // shows in the flows all the same.
        emptyFlows()
        if (held == null) return
        scope.launch {
            // Whoever is active when this runs: a cache loaded anew for the
            // active choice in between stays.
            mutex.withLock { if (cachedFor.let { it != null && it != choiceNow() }) resetLocked() }
        }
    }

    /** The choice a press is made under: the one the cache holds, unless
     *  another was found active since ([activeIs]) - the cache may still hold
     *  the one before while a read for it runs - and then none. */
    private fun pressedUnder(): ActiveChoice? =
        cachedFor?.takeIf { it.changes >= maxOf(newestChoice, runCatching(activeChanges).getOrDefault(Long.MIN_VALUE)) }

    /** The account a press was made under: the one of the choice it was
     *  made under ([pressedUnder]), or, without one, the one active as its
     *  request is made. Its request goes out with that account's bearer. */
    private fun madeUnder(choice: ActiveChoice?): RequestAccount {
        val id = (choice ?: activeChoice()).accountId ?: throw AccountSignedOutException("")
        return RequestAccount(id)
    }

    /** How often the active account has changed by now. */
    private fun changesNow(): Long = runCatching(activeChanges).getOrDefault(Long.MIN_VALUE)

    /** Shows [present] for a flag at once and sends [send] for it, once the
     *  writes of that flag still out are answered. */
    private fun press(
        choice: ActiveChoice?,
        list: String?,
        itemId: String,
        present: Boolean,
        send: suspend (RequestAccount) -> Unit,
    ) {
        val flag = Flag(list, itemId)
        val changes = choice?.changes ?: changesNow()
        val writes = synchronized(out) {
            val writes = out[flag]?.takeIf { it.changes == changes }
                ?: Out(changes, choice?.accountId, server = shows(flag)).also { out[flag] = it }
            writes.pressed = present
            writes.count++
            show(flag, present)
            writes
        }
        val earlier = turns[flag].orEmpty().filterNot { it.answered.isCompleted }
        val turn = Turn()
        turns[flag] = earlier + turn
        scope.launch {
            // Who it goes out as is settled now, not when its turn comes.
            val account = runCatching { madeUnder(choice) }
            val accountId = account.getOrNull()?.accountId
            turn.account.complete(accountId)
            synchronized(out) { if (writes.accountId == null) writes.accountId = accountId }
            earlier.forEach { if (it.account.await() == accountId) it.answered.join() }
            val taken = runCatching { send(account.getOrThrow()) }.isSuccess
            count(flag, writes, accountId, present, taken)
            // The next one goes now; showing the outcome waits for a read in
            // flight, which the next write must not.
            turn.answered.complete()
            mutex.withLock { settle(flag, writes) }
        }.invokeOnCompletion {
            turn.account.complete(null)
            turn.answered.complete()
        }
    }

    /** A write of [flag] for [accountId], counted in [writes], was answered. */
    private fun count(flag: Flag, writes: Out, accountId: String?, present: Boolean, taken: Boolean) {
        synchronized(out) {
            if (taken) {
                // Also for those of another choice of the account: it is what
                // the server has now.
                for (w in listOfNotNull(writes, out[flag]?.takeIf { it !== writes && it.accountId == accountId })) {
                    w.server = present
                    w.takenAt = changesNow()
                }
            }
            writes.count--
        }
    }

    /** Once all of [writes] are answered, [flag] shows what the server has,
     *  where the choice they were pressed under is still the active one. After
     *  another choice it does so where the cache is the same account's again
     *  and one of them was taken since that choice: never into another
     *  account's. Must hold
     *  [mutex], so that a read in flight has been shown by now. */
    private fun settle(flag: Flag, writes: Out) {
        synchronized(out) {
            if (writes.count > 0) return
            val current = out[flag]
            if (current === writes) out.remove(flag)
            // Pressed again by the account under a later choice: that one shows.
            else if (current != null && current.accountId == writes.accountId) return
            val cached = cachedFor
            val changes = changesNow()
            val shown = if (writes.changes == changes) {
                cached == null || cached.changes == changes
            } else {
                // One taken before the switch, like one refused, says nothing
                // newer than what was read since.
                writes.takenAt == changes && cached?.changes == changes && cached.accountId == writes.accountId
            }
            if (shown && shows(flag) != writes.server) show(flag, writes.server)
        }
    }

    /** What the flows show of [flag]. */
    private fun shows(flag: Flag): Boolean = when (flag.list) {
        null -> flag.itemId in _likes.value
        DEFAULT_LIST -> flag.itemId in _watchlist.value
        else -> flag.list in _memberships.value[flag.itemId].orEmpty()
    }

    /** Puts [present] into the flows for [flag]. */
    private fun show(flag: Flag, present: Boolean) {
        val id = flag.itemId
        if (flag.list == null) {
            _likes.value = if (present) _likes.value + id else _likes.value - id
            return
        }
        // The default list's change shows in [watchlist] too.
        applyMembership(id, if (flag.list == DEFAULT_LIST) defaultListId ?: DEFAULT_LIST else flag.list, present)
    }

    /** Shows nothing. */
    private fun emptyFlows() {
        _lists.value = emptyList()
        _memberships.value = emptyMap()
        _savedItems.value = emptySet()
        _watchlist.value = emptySet()
        _likes.value = emptySet()
    }

    /** Holds nothing again. Must hold [mutex]. */
    private fun resetLocked() {
        emptyFlows()
        watchlistLoaded = false
        likesLoaded = false
        cachedFor = null
    }

    /** Force a refresh of the lists + memberships (e.g. after the watchlist
     *  surface mutates lists out-of-band). Safe to call off any screen. */
    fun refreshLists() {
        scope.launch { mutex.withLock { reloadListsLocked() } }
    }

    /** The bookmark's press: add [itemId] to the Watchlist (the default
     *  list) or take it off - that list only; other lists are left as they
     *  are, the picker's to change. Optimistic. */
    fun setWatchlist(itemId: String, present: Boolean) {
        val defId = defaultListId
        if (defId == null) {
            // Lists not warm yet — fall back to the legacy default-list route.
            press(pressedUnder(), DEFAULT_LIST, itemId, present) { account ->
                if (present) api.addToWatchlist(itemId, account) else api.removeFromWatchlist(itemId, account)
            }
            return
        }
        setItemInList(defId, itemId, present)
    }

    /** Toggle an item's membership in a specific named list. Optimistic; a
     *  refused write leaves what the server had. */
    fun setItemInList(listId: String, itemId: String, present: Boolean) {
        val list = if (listId == defaultListId) DEFAULT_LIST else listId
        press(pressedUnder(), list, itemId, present) { account ->
            if (present) api.addItemToWatchlist(listId, itemId, account)
            else api.removeItemFromWatchlist(listId, itemId, account)
        }
    }

    /** Mutate the membership map + the derived default/saved sets in place. */
    private fun applyMembership(itemId: String, listId: String, present: Boolean) {
        val current = _memberships.value.toMutableMap()
        val forItem = current[itemId]?.toMutableSet() ?: mutableSetOf()
        val wasPresent = listId in forItem
        if (present) forItem.add(listId) else forItem.remove(listId)
        if (forItem.isEmpty()) current.remove(itemId) else current[itemId] = forItem
        _memberships.value = current
        _savedItems.value = current.keys.toSet()
        // Keep the default-list back-compat set in sync.
        if (listId == defaultListId || listId == DEFAULT_LIST) {
            _watchlist.value = if (present) _watchlist.value + itemId else _watchlist.value - itemId
        }
        // Nudge the matching list's itemCount so chips reflect the change without
        // a full refetch — only when membership actually flipped.
        if (wasPresent != present) {
            val delta = if (present) 1 else -1
            _lists.value = _lists.value.map { l ->
                if (l.id != listId) l else l.copy(itemCount = (l.itemCount + delta).coerceAtLeast(0))
            }
        }
    }

    /** The account a change of the lists themselves - one made, renamed or
     *  deleted - goes out under: as a press's ([pressedUnder], [madeUnder]),
     *  so that it goes out with that account's bearer, or not at all where
     *  nobody is. Where no choice holds it reads who is active: off the main
     *  thread. */
    private suspend fun listsChangedUnder(): RequestAccount {
        val choice = pressedUnder()
        return withContext(Dispatchers.IO) { madeUnder(choice) }
    }

    /** Create a new named list, then refresh. Returns the new list (or null on
     *  failure, e.g. duplicate name / too many lists). */
    suspend fun createList(name: String): Watchlist? {
        val created = runCatching {
            api.createWatchlist(cloud.nalet.chino.tv.data.api.WatchlistNameBody(name.trim()), listsChangedUnder())
        }.getOrNull() ?: return null
        mutex.withLock { reloadListsLocked() }
        return created
    }

    /** Rename a list, then refresh. Returns false on failure. */
    suspend fun renameList(listId: String, name: String): Boolean {
        val ok = runCatching {
            api.renameWatchlist(listId, cloud.nalet.chino.tv.data.api.WatchlistNameBody(name.trim()), listsChangedUnder())
        }.isSuccess
        if (ok) mutex.withLock { reloadListsLocked() }
        return ok
    }

    /** Delete a list (cannot delete the default), then refresh. */
    suspend fun deleteList(listId: String): Boolean {
        val ok = runCatching { api.deleteWatchlist(listId, listsChangedUnder()) }.isSuccess
        if (ok) mutex.withLock { reloadListsLocked() }
        return ok
    }

    fun setLike(itemId: String, present: Boolean) {
        press(pressedUnder(), null, itemId, present) { account ->
            if (present) api.addLike(itemId, account) else api.removeLike(itemId, account)
        }
    }

    private companion object {
        // The default list, whatever its id: a press on it is one flag before
        // and after the lists overview has loaded. Until then it is also the
        // synthetic id in the optimistic membership map, so the badge
        // fills/empties. Never sent to the server.
        const val DEFAULT_LIST = "__default__"
    }
}
