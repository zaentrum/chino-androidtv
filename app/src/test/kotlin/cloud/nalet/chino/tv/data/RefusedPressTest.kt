package cloud.nalet.chino.tv.data

import cloud.nalet.chino.tv.data.api.ChinoApi
import cloud.nalet.chino.tv.data.api.RequestAccount
import cloud.nalet.chino.tv.data.api.UserFlagList
import cloud.nalet.chino.tv.data.api.Watchlist
import cloud.nalet.chino.tv.data.api.WatchlistDetail
import cloud.nalet.chino.tv.data.api.WatchlistsResponse
import cloud.nalet.chino.tv.data.auth.ActiveChoice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.IOException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * A flag pressed again while the write before is still out, one or both of
 * them refused: once both are answered it shows what the server has (issue
 * 113).
 */
class RefusedPressTest {
    @Volatile private var active = "parent"
    @Volatile private var changes = 0L

    /** What the server has of the title "title": the lists that hold it, and
     *  "like". */
    private val server: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** Whether the server takes a flag's write that turns it on (true) or off,
     *  answered once completed. */
    private val verdicts = ConcurrentHashMap<Pair<String, Boolean>, CompletableFuture<Boolean>>()
    private fun verdict(flag: String, on: Boolean) = verdicts.getOrPut(flag to on) { CompletableFuture() }

    /** The writes that reached the server, each with the account it carried. */
    private val asked = CopyOnWriteArrayList<Triple<String, Boolean, String>>()

    /** Holds a read of the lists overview until released. */
    @Volatile private var listsGate: CountDownLatch? = null

    /** A held read has reached the server. */
    @Volatile private var readIn = false

    private fun write(flag: String, on: Boolean, account: Any) {
        asked += Triple(flag, on, (account as RequestAccount).accountId)
        if (!verdict(flag, on).get(5, TimeUnit.SECONDS)) throw IOException("refused")
        if (on) server += flag else server -= flag
    }

    private val api: ChinoApi = java.lang.reflect.Proxy.newProxyInstance(
        ChinoApi::class.java.classLoader, arrayOf(ChinoApi::class.java),
    ) { _, method, args ->
        fun arg(i: Int) = args!![i] as String
        fun held(list: String) = if (list in server) listOf("title") else emptyList()
        when (method.name) {
            "getWatchlists" -> {
                listsGate?.let {
                    readIn = true
                    it.await(20, TimeUnit.SECONDS)
                }
                WatchlistsResponse(
                    listOf(Watchlist(id = "main", name = "Watchlist", isDefault = true), Watchlist(id = "later", name = "Later")),
                )
            }
            "getWatchlistDetail" -> WatchlistDetail(id = arg(0), name = arg(0), items = held(arg(0)))
            "getLikes" -> UserFlagList(held("like"))
            "addLike" -> write("like", true, args!![1])
            "removeLike" -> write("like", false, args!![1])
            "addToWatchlist" -> write("main", true, args!![1])
            "removeFromWatchlist" -> write("main", false, args!![1])
            "addItemToWatchlist" -> write(arg(0), true, args!![2])
            "removeItemFromWatchlist" -> write(arg(0), false, args!![2])
            "hashCode" -> 0
            "equals" -> false
            "toString" -> "chino-api"
            else -> throw IOException("not asked here")
        }
    } as ChinoApi

    private val job = SupervisorJob()

    /** How often the repository has read who is active. */
    private val choiceReads = AtomicInteger()
    private val repo = UserFlagsRepository(api, CoroutineScope(job + Dispatchers.IO), activeChanges = { changes }) {
        ActiveChoice(active, changes).also { choiceReads.incrementAndGet() }
    }

    private fun warm() = runBlocking { repo.warm() }

    /** Waits until only [left] writes are still out. */
    private fun awaitOut(left: Int) {
        val until = System.currentTimeMillis() + 5_000
        while (job.children.count() > left) {
            check(System.currentTimeMillis() < until) { "a write was never answered" }
            Thread.sleep(5)
        }
    }

    private fun settle() = runBlocking { job.children.toList().joinAll() }

    private class Flag(val name: String, val press: (Boolean) -> Unit, val shows: () -> Boolean)

    private fun flags() = listOf(
        Flag("main", { repo.setWatchlist("title", it) }, { "title" in repo.watchlist.value }),
        Flag("like", { repo.setLike("title", it) }, { "title" in repo.likes.value }),
        Flag("later", { repo.setItemInList("later", "title", it) }, { "later" in repo.memberships.value["title"].orEmpty() }),
    )

    /** Presses each flag, from off and from on, twice; the server answers the
     *  first press and then the second as [takes] says. What shows then. */
    private fun pressTwice(takes: Pair<Boolean, Boolean>, expected: (had: Boolean) -> Boolean) {
        val wrong = mutableListOf<String>()
        for (had in listOf(false, true)) {
            for (flag in flags()) {
                verdicts.clear()
                if (had) server += flag.name else server -= flag.name
                runBlocking { repo.clear() }
                warm()
                flag.press(!had)
                flag.press(had)
                verdict(flag.name, !had).complete(takes.first)
                awaitOut(1)
                verdict(flag.name, had).complete(takes.second)
                settle()
                if (flag.shows() != expected(had)) wrong += "${flag.name} had=$had shows=${flag.shows()}"
            }
        }
        assertEquals(emptyList<String>(), wrong)
    }

    @Test
    fun `issue 113 two refused presses leave what the server had`() = pressTwice(false to false) { had -> had }

    @Test
    fun `issue 113 a refused press before a taken one leaves the taken one`() = pressTwice(false to true) { had -> had }

    @Test
    fun `issue 113 a taken press before a refused one leaves the taken one`() = pressTwice(true to false) { had -> !had }

    @Test
    fun `issue 113 a bookmark pressed before the lists were loaded and again after, both refused`() {
        repo.setWatchlist("title", true)
        warm()
        repo.setWatchlist("title", false)
        verdict("main", true).complete(false)
        verdict("main", false).complete(false)
        settle()
        assertEquals(emptySet<String>(), repo.watchlist.value)
        assertEquals(emptySet<String>(), repo.savedItems.value)
    }

    @Test
    fun `issue 113 lists read while presses are out keep the press, and are what shows once they are refused`() {
        warm()
        repo.setItemInList("later", "title", true)
        repo.setItemInList("later", "title", false)
        // Added on another device meanwhile.
        server += "later"
        repo.refreshLists()
        awaitOut(2)
        assertEquals(emptyMap<String, Set<String>>(), repo.memberships.value)
        verdict("later", true).complete(false)
        verdict("later", false).complete(false)
        settle()
        assertEquals(mapOf("title" to setOf("later")), repo.memberships.value)
    }

    @Test
    fun `issue 113 two refused presses are not undone into another account's flags`() {
        warm()
        repo.setLike("title", true)
        repo.setLike("title", false)
        active = "child"
        changes += 1
        repo.activeIs("child")
        warm()
        verdict("like", true).complete(false)
        verdict("like", false).complete(false)
        settle()
        assertEquals(emptySet<String>(), repo.likes.value)
    }

    private fun choose(account: String) {
        active = account
        changes += 1
        repo.activeIs(account)
    }

    private fun await(what: String, check: () -> Boolean) {
        val until = System.currentTimeMillis() + 5_000
        while (!check()) {
            check(System.currentTimeMillis() < until) { what }
            Thread.sleep(5)
        }
    }

    @Test
    fun `issue 113 a like pressed before the lists were loaded and again after, taken then refused`() {
        repo.setLike("title", true)
        warm()
        repo.setLike("title", false)
        verdict("like", true).complete(true)
        verdict("like", false).complete(false)
        settle()
        assertEquals(setOf("title"), repo.likes.value)
    }

    @Test
    fun `issue 113 a press before any load is not shared with another account's`() {
        repo.setLike("title", true)
        await("the parent's like never went out") { asked.size == 1 }
        choose("child")
        repo.setLike("title", false)
        verdict("like", true).complete(true)
        verdict("like", false).complete(false)
        settle()
        assertEquals(emptySet<String>(), repo.likes.value)
    }

    @Test
    fun `issue 113 the next press is sent while a read of the lists is still out`() {
        warm()
        repo.setLike("title", true)
        repo.setLike("title", false)
        await("the first press never went out") { asked.size == 1 }
        val read = CountDownLatch(1)
        listsGate = read
        repo.refreshLists()
        await("the lists were never read") { readIn }
        verdict("like", false).complete(true)
        verdict("like", true).complete(true)
        try {
            await("the second press waited for the read") { asked.size == 2 }
        } finally {
            read.countDown()
        }
        settle()
        assertEquals(emptySet<String>(), repo.likes.value)
    }

    @Test
    fun `issue 113 a read asked before a taken press does not undo it`() {
        warm()
        val read = CountDownLatch(1)
        listsGate = read
        repo.refreshLists()
        await("the lists were never read") { readIn }
        repo.setItemInList("later", "title", true)
        verdict("later", true).complete(true)
        await("the press never went out") { asked.size == 1 }
        read.countDown()
        settle()
        assertEquals(mapOf("title" to setOf("later")), repo.memberships.value)
    }

    @Test
    fun `issue 113 a press waiting behind an earlier one goes for its account after a switch`() {
        warm()
        repo.setLike("title", true)
        repo.setLike("title", false)
        await("the first press never went out") { asked.size == 1 }
        choose("child")
        warm()
        verdict("like", true).complete(true)
        verdict("like", false).complete(true)
        settle()
        assertEquals(listOf(Triple("like", true, "parent"), Triple("like", false, "parent")), asked.toList())
        assertEquals(emptySet<String>(), repo.likes.value)
    }

    /** The parent presses a like twice, around a switch to the child and back,
     *  and the child presses it then, the parent's first write still out. */
    private fun childPressesWhileTheParentsWriteHangs(loaded: Boolean) {
        val load = { if (loaded) warm() }
        load()
        repo.setLike("title", true)
        await("the parent's like never went out") { asked.size == 1 }
        choose("child")
        choose("parent")
        load()
        // Behind the parent's first write, also after the switch.
        val read = choiceReads.get()
        repo.setLike("title", false)
        // Before any load, whose it is is read as it is queued.
        if (!loaded) await("whose press it is was never read") { choiceReads.get() > read }
        choose("child")
        load()
        repo.setLike("title", false)
        try {
            await("the child's press waited for the parent's write") { asked.any { it.third == "child" } }
            assertEquals(listOf(Triple("like", true, "parent"), Triple("like", false, "child")), asked.toList())
        } finally {
            verdict("like", true).complete(true)
            verdict("like", false).complete(true)
        }
        settle()
        assertEquals(
            listOf(Triple("like", true, "parent"), Triple("like", false, "child"), Triple("like", false, "parent")),
            asked.toList(),
        )
    }

    @Test
    fun `issue 113 a press does not wait for another account's write`() = childPressesWhileTheParentsWriteHangs(loaded = true)

    @Test
    fun `issue 113 a press before any load does not wait for another account's write`() =
        childPressesWhileTheParentsWriteHangs(loaded = false)

    /** Another account chosen and then the parent again, each loading its own,
     *  as the screens do. */
    private fun awayAndBack() {
        choose("child")
        warm()
        choose("parent")
        warm()
    }

    /** Presses each flag, from off and from on, and switches away and back
     *  while the write waits; [then] runs before it is [taken] or refused. */
    private fun pressAndSwitchBack(taken: Boolean, then: (Flag) -> Unit, expected: (had: Boolean) -> Boolean) {
        val wrong = mutableListOf<String>()
        for (had in listOf(false, true)) {
            for (flag in flags()) {
                verdicts.clear()
                asked.clear()
                if (had) server += flag.name else server -= flag.name
                runBlocking { repo.clear() }
                warm()
                flag.press(!had)
                await("the press never went out") { asked.size == 1 }
                awayAndBack()
                then(flag)
                verdict(flag.name, !had).complete(taken)
                settle()
                if (flag.shows() != expected(had)) wrong += "${flag.name} had=$had shows=${flag.shows()}"
            }
        }
        assertEquals(emptyList<String>(), wrong)
    }

    @Test
    fun `issue 116 a press taken after a switch away and back shows`() =
        pressAndSwitchBack(taken = true, then = {}) { had -> !had }

    @Test
    fun `issue 116 a press refused after a switch back leaves what was read since`() = pressAndSwitchBack(
        taken = false,
        // Changed on another device meanwhile, and read again.
        then = { flag ->
            if (flag.name in server) server -= flag.name else server += flag.name
            runBlocking { repo.clear() }
            warm()
        },
    ) { had -> !had }

    /** Presses each flag on and off again; the server takes the first before a
     *  switch away and back, or between two of them, and refuses the second
     *  after the flag was taken off elsewhere and read anew. */
    private fun takenBeforeTheLastSwitch(switchedBeforeTaken: Boolean) {
        val wrong = mutableListOf<String>()
        for (flag in flags()) {
            verdicts.clear()
            asked.clear()
            server -= flag.name
            runBlocking { repo.clear() }
            warm()
            flag.press(true)
            flag.press(false)
            await("the first press never went out") { asked.size == 1 }
            if (switchedBeforeTaken) awayAndBack()
            verdict(flag.name, true).complete(true)
            await("the second press never went out") { asked.size == 2 }
            choose("child")
            warm()
            server -= flag.name
            choose("parent")
            warm()
            verdict(flag.name, false).complete(false)
            settle()
            if (flag.shows()) wrong += flag.name
        }
        assertEquals(emptyList<String>(), wrong)
    }

    @Test
    fun `issue 116 a press taken before the switch does not undo what was read since`() =
        takenBeforeTheLastSwitch(switchedBeforeTaken = false)

    @Test
    fun `issue 116 a press taken between two switches does not undo what was read since`() =
        takenBeforeTheLastSwitch(switchedBeforeTaken = true)

    /** A press, a switch away and back, and a press of the same flag again,
     *  its answer there before the first one's: the server is asked in the
     *  order pressed, and what it then has shows. */
    private fun pressAgainAfterSwitchingBack(takes: Pair<Boolean, Boolean>, expected: Boolean) {
        warm()
        repo.setLike("title", true)
        await("the press never went out") { asked.size == 1 }
        awayAndBack()
        // The heart is off: the server has not taken the first press yet.
        repo.setLike("title", true)
        repo.setLike("title", false)
        verdict("like", false).complete(takes.second)
        verdict("like", true).complete(takes.first)
        settle()
        assertEquals(expected, "like" in server)
        assertEquals(if (expected) setOf("title") else emptySet<String>(), repo.likes.value)
    }

    @Test
    fun `issue 116 a later press after the switch back is what shows`() =
        pressAgainAfterSwitchingBack(true to true, expected = false)

    @Test
    fun `issue 116 a refused later press leaves the one taken from before the switch`() =
        pressAgainAfterSwitchingBack(true to false, expected = true)

    @Test
    fun `issue 116 a press taken after the other account pressed the same title shows after the switch back`() {
        warm()
        repo.setLike("title", true)
        await("the press never went out") { asked.size == 1 }
        choose("child")
        warm()
        repo.setLike("title", false)
        verdict("like", false).complete(true)
        awaitOut(1)
        choose("parent")
        warm()
        verdict("like", true).complete(true)
        settle()
        assertEquals(setOf("title"), repo.likes.value)
    }

    @Test
    fun `issue 116 a press taken after a switch is never shown to the other account`() {
        warm()
        repo.setLike("title", true)
        repo.setWatchlist("title", true)
        repo.setItemInList("later", "title", true)
        await("the presses never went out") { asked.size == 3 }
        choose("child")
        warm()
        for (flag in listOf("like", "main", "later")) verdict(flag, true).complete(true)
        settle()
        assertEquals(emptyList<Boolean>(), flags().map { it.shows() }.filter { it })
    }
}
