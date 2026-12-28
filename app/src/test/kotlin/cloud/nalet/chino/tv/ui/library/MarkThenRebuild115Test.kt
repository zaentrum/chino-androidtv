package cloud.nalet.chino.tv.ui.library

import android.os.Looper
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import cloud.nalet.chino.tv.data.ProgressSaves
import cloud.nalet.chino.tv.data.UserFlagsRepository
import cloud.nalet.chino.tv.data.api.ChinoApi
import cloud.nalet.chino.tv.data.api.ContinueWatchingItem
import cloud.nalet.chino.tv.data.api.ContinueWatchingResponse
import cloud.nalet.chino.tv.data.api.GenresResponse
import cloud.nalet.chino.tv.data.api.StreamTokenResponse
import cloud.nalet.chino.tv.data.auth.ActiveChoice
import cloud.nalet.chino.tv.data.auth.StreamTokenManager
import cloud.nalet.chino.tv.data.model.ItemsPage
import cloud.nalet.chino.tv.data.telemetry.Telemetry
import kotlinx.coroutines.CompletableDeferred
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import retrofit2.HttpException
import retrofit2.Response
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.Continuation
import kotlin.coroutines.intrinsics.startCoroutineUninterceptedOrReturn

/**
 * A card taken off Continue Watching stays off it (issue 115): a home built,
 * or read again, while a card's watched mark waits reads the shelf after the
 * mark, and the read after one removal waits for a second removal still out.
 * The titles are invented.
 */
@RunWith(RobolectricTestRunner::class)
class MarkThenRebuild115Test {
    /** A card's write is answered only once its gate completes. */
    private val gates = ConcurrentHashMap<String, CompletableDeferred<Unit>>()

    private fun gate(id: String) = gates.getOrPut(id) { CompletableDeferred() }

    /** A write is answered 502. */
    @Volatile private var refuse = false

    /** The cards the server has taken off its shelf. */
    private val gone = ConcurrentHashMap.newKeySet<String>()

    /** How many times continue watching was read. */
    @Volatile private var reads = 0

    private val store = ViewModelStore()

    /** The app's saves on their way, shared by every home built here. */
    private val progressSaves = ProgressSaves()

    private fun card(id: String, title: String) =
        ContinueWatchingItem(id = id, title = title, type = "movie", positionSec = 600, durationSec = 5400)

    @Suppress("UNCHECKED_CAST")
    private val api = java.lang.reflect.Proxy.newProxyInstance(
        ChinoApi::class.java.classLoader, arrayOf(ChinoApi::class.java),
    ) { _, method, args ->
        when (method.name) {
            "listItems" -> ItemsPage()
            "listGenres" -> GenresResponse()
            "continueWatching" -> {
                reads++
                ContinueWatchingResponse(
                    listOf(card("m1", "Quiet Orchard"), card("m2", "Paper Station")).filterNot { it.id in gone },
                )
            }
            "mintStreamToken" -> StreamTokenResponse(token = "t")
            "postProgress", "postWatched" -> {
                val id = args[0] as String
                val call: suspend () -> Any = {
                    gate(id).await()
                    if (refuse) throw HttpException(Response.error<Unit>(502, "".toResponseBody(null)))
                    gone += id
                    Unit
                }
                call.startCoroutineUninterceptedOrReturn(args.last() as Continuation<Any>)
            }
            "hashCode" -> 0
            "equals" -> false
            "toString" -> "the server"
            else -> throw java.io.IOException("not asked here")
        }
    } as ChinoApi

    /** A home built as the screen is, its shelves maybe not read yet. */
    private fun build(): LibraryViewModel {
        val ctx = ApplicationProvider.getApplicationContext<android.app.Application>()
        val factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = LibraryViewModel(
                api = api,
                streamTokens = StreamTokenManager(api) { ActiveChoice("viewer", 0) },
                telemetry = Telemetry(ctx) { null },
                baseUrl = "https://media.test/api",
                userFlags = UserFlagsRepository(api, activeChanges = { 0 }) { ActiveChoice("viewer", 0) },
                openedFor = { "viewer" },
                progressSaves = progressSaves,
            ) as T
        }
        return ViewModelProvider(store, factory).get(LibraryViewModel::class.java)
    }

    private fun home(): LibraryViewModel {
        val vm = build()
        eventually("home never came up") { vm.state.value is LibraryUiState.Ready }
        // The screen's first resume, which the first load covers.
        vm.onScreenResumed()
        return vm
    }

    private fun LibraryViewModel.shelf() = (state.value as LibraryUiState.Ready).continueWatching.map { it.id }

    private fun eventually(what: String, check: () -> Boolean) {
        val until = System.currentTimeMillis() + 5_000
        while (true) {
            shadowOf(Looper.getMainLooper()).idle()
            if (check()) return
            check(System.currentTimeMillis() < until) { what }
            Thread.sleep(10)
        }
    }

    /** Runs the main thread's queue for [ms]. */
    private fun runFor(ms: Long) {
        val until = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < until) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
    }

    private fun markFirst(vm: LibraryViewModel) {
        vm.toggleWatched("m1", markWatched = true)
        assertEquals(listOf("m2"), vm.shelf())
        runFor(100)
    }

    @Test
    fun `115 a marked card stays off the shelf of a home built while the mark waits`() {
        markFirst(home())
        // Home is left and built anew.
        store.clear()
        val again = build()
        runFor(200)
        gate("m1").complete(Unit)
        eventually("home never came up again") { again.state.value is LibraryUiState.Ready }
        assertEquals(listOf("m2"), again.shelf())
    }

    @Test
    fun `115 a marked card stays off the shelf of the same home loaded again while the mark waits`() {
        val vm = home()
        markFirst(vm)
        vm.applyFilter(BrowseFilter(type = "movie"))
        runFor(200)
        // Not shown at all, or shown without the card.
        (vm.state.value as? LibraryUiState.Ready)?.let { assertEquals(listOf("m2"), vm.shelf()) }
        gate("m1").complete(Unit)
        eventually("home never came up again") { vm.state.value is LibraryUiState.Ready }
        assertEquals(listOf("m2"), vm.shelf())
    }

    @Test
    fun `115 a marked card stays off the shelf read as home resumes while the mark waits`() {
        val vm = home()
        markFirst(vm)
        vm.onScreenResumed()
        runFor(200)
        assertEquals(listOf("m2"), vm.shelf())
        val before = reads
        gate("m1").complete(Unit)
        eventually("the shelf was not read after the mark") { reads > before }
        assertEquals(listOf("m2"), vm.shelf())
    }

    @Test
    fun `115 a refused mark puts the card back on a home that waited for it`() {
        refuse = true
        val vm = home()
        markFirst(vm)
        gate("m1").complete(Unit)
        eventually("the card never came back") { vm.shelf() == listOf("m1", "m2") }
    }

    @Test
    fun `115 the read after one removal waits for a second removal still out`() {
        val vm = home()
        vm.removeFromContinueWatching("m1")
        vm.removeFromContinueWatching("m2")
        runFor(100)
        assertEquals(emptyList<String>(), vm.shelf())
        val before = reads
        gate("m1").complete(Unit)
        runFor(300)
        assertEquals("the second card must not come back", emptyList<String>(), vm.shelf())
        gate("m2").complete(Unit)
        eventually("the shelf was not read after the removals") { reads > before }
        runFor(100)
        assertEquals(emptyList<String>(), vm.shelf())
    }
}
