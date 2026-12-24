package cloud.nalet.chino.tv.data

import cloud.nalet.chino.tv.data.api.ChinoApi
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
import java.util.concurrent.TimeUnit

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

    private fun write(flag: String, on: Boolean) {
        if (!verdict(flag, on).get(5, TimeUnit.SECONDS)) throw IOException("refused")
        if (on) server += flag else server -= flag
    }

    private val api: ChinoApi = java.lang.reflect.Proxy.newProxyInstance(
        ChinoApi::class.java.classLoader, arrayOf(ChinoApi::class.java),
    ) { _, method, args ->
        fun arg(i: Int) = args!![i] as String
        fun held(list: String) = if (list in server) listOf("title") else emptyList()
        when (method.name) {
            "getWatchlists" -> WatchlistsResponse(
                listOf(Watchlist(id = "main", name = "Watchlist", isDefault = true), Watchlist(id = "later", name = "Later")),
            )
            "getWatchlistDetail" -> WatchlistDetail(id = arg(0), name = arg(0), items = held(arg(0)))
            "getLikes" -> UserFlagList(held("like"))
            "addLike" -> write("like", true)
            "removeLike" -> write("like", false)
            "addToWatchlist" -> write("main", true)
            "removeFromWatchlist" -> write("main", false)
            "addItemToWatchlist" -> write(arg(0), true)
            "removeItemFromWatchlist" -> write(arg(0), false)
            "hashCode" -> 0
            "equals" -> false
            "toString" -> "chino-api"
            else -> throw IOException("not asked here")
        }
    } as ChinoApi

    private val job = SupervisorJob()
    private val repo = UserFlagsRepository(api, CoroutineScope(job + Dispatchers.IO), activeChanges = { changes }) {
        ActiveChoice(active, changes)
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
}
