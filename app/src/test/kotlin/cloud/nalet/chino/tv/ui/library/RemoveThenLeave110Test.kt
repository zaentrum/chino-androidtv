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
import cloud.nalet.chino.tv.data.api.ProgressBody
import cloud.nalet.chino.tv.data.api.RequestAccount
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
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import kotlin.coroutines.Continuation
import kotlin.coroutines.intrinsics.startCoroutineUninterceptedOrReturn

/**
 * A removal from Continue Watching that was pressed is sent, also where home
 * is left while the request waits (issue 110), and a home built while it waits
 * reads the shelf after it (issue 112). The titles are invented.
 */
@RunWith(RobolectricTestRunner::class)
class RemoveThenLeave110Test {
    /** How long the card's title is; 0 where the server does not say. */
    private var durationSec = 5400

    /** The writes are answered only once this completes. */
    private val gate = CompletableDeferred<Unit>()

    /** A write is answered 502. */
    private var refuse = false

    /** The writes that got through to the server, refused ones too. */
    private val sent = CopyOnWriteArrayList<List<Any?>>()

    /** How many times continue watching was read. */
    @Volatile private var reads = 0

    private val store = ViewModelStore()

    /** The app's saves on their way, shared by every home built here. */
    private val progressSaves = ProgressSaves()

    /** The server took the removal: its shelf is without the card. */
    @Volatile private var removed = false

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
                    if (removed) emptyList() else listOf(
                        ContinueWatchingItem(
                            id = "m1", title = "Quiet Orchard", type = "movie",
                            positionSec = 600, durationSec = durationSec,
                        ),
                    ),
                )
            }
            "mintStreamToken" -> StreamTokenResponse(token = "t")
            "postProgress", "postWatched" -> {
                val call: suspend () -> Any = {
                    gate.await()
                    sent += listOf(method.name) + args.dropLast(1)
                    if (refuse) throw HttpException(Response.error<Unit>(502, "".toResponseBody(null)))
                    removed = true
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

    /** Home, its shelf shown, held in [store] so the test can leave it. */
    private fun home(openedFor: () -> String? = { "viewer" }): LibraryViewModel {
        val vm = build(openedFor)
        eventually("home never came up") { vm.state.value is LibraryUiState.Ready }
        return vm
    }

    /** A home built as the screen is, its shelves maybe not read yet. */
    private fun build(openedFor: () -> String? = { "viewer" }): LibraryViewModel {
        val ctx = ApplicationProvider.getApplicationContext<android.app.Application>()
        val factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = LibraryViewModel(
                api = api,
                streamTokens = StreamTokenManager(api) { ActiveChoice("viewer", 0) },
                telemetry = Telemetry(ctx) { null },
                baseUrl = "https://media.test/api",
                userFlags = UserFlagsRepository(api, activeChanges = { 0 }) { ActiveChoice("viewer", 0) },
                openedFor = openedFor,
                progressSaves = progressSaves,
            ) as T
        }
        return ViewModelProvider(store, factory).get(LibraryViewModel::class.java)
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

    /** Removes the card and leaves home while the request waits. */
    private fun removeFromHomeAndLeave(vm: LibraryViewModel) {
        vm.removeFromContinueWatching("m1")
        assertEquals(emptyList<String>(), vm.shelf())
        shadowOf(Looper.getMainLooper()).idle()
        store.clear()
    }

    /** As [removeFromHomeAndLeave], and then the server answers. */
    private fun removeAndLeave(vm: LibraryViewModel) {
        removeFromHomeAndLeave(vm)
        gate.complete(Unit)
        shadowOf(Looper.getMainLooper()).idle()
    }

    private val dismiss = listOf(
        "postProgress", "m1", ProgressBody(positionSec = 5400, durationSec = 5400, dismiss = true),
        RequestAccount("viewer"),
    )

    @Test
    fun `110 a removal is sent though home is left while it waits`() {
        removeAndLeave(home())
        eventually("the removal never reached the server") { sent.isNotEmpty() }
        assertEquals(listOf(dismiss), sent.toList())
    }

    @Test
    fun `110 a removal of a title of unknown length is sent though home is left`() {
        durationSec = 0
        removeAndLeave(home())
        eventually("the removal never reached the server") { sent.isNotEmpty() }
        assertEquals(listOf(listOf("postWatched", "m1", RequestAccount("viewer"))), sent.toList())
    }

    @Test
    fun `110 a removal pressed before the account is read is sent though home is left`() {
        val read = CountDownLatch(1)
        val vm = home(openedFor = { read.await(); "viewer" })
        removeAndLeave(vm)
        read.countDown()
        eventually("the removal never reached the server") { sent.isNotEmpty() }
        assertEquals(listOf(dismiss), sent.toList())
    }

    @Test
    fun `110 a removal refused after home is left changes nothing on it`() {
        refuse = true
        val vm = home()
        val readsBefore = reads
        removeAndLeave(vm)
        eventually("the removal never reached the server") { sent.isNotEmpty() }
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(emptyList<String>(), vm.shelf())
        assertEquals(readsBefore, reads)
    }

    /** Removes the card, leaves home and builds it anew while the request
     *  waits; the new home's shelf once the server has answered. */
    private fun removeAndRebuild(): List<String> {
        removeFromHomeAndLeave(home())
        val again = build()
        shadowOf(Looper.getMainLooper()).idle()
        gate.complete(Unit)
        eventually("home never came up again") { again.state.value is LibraryUiState.Ready }
        return again.shelf()
    }

    @Test
    fun `112 a removed card stays off the shelf of a home built while the removal waits`() {
        assertEquals(emptyList<String>(), removeAndRebuild())
        assertEquals(listOf(dismiss), sent.toList())
    }

    @Test
    fun `112 a removed title of unknown length stays off a home built while the removal waits`() {
        durationSec = 0
        assertEquals(emptyList<String>(), removeAndRebuild())
        assertEquals(listOf(listOf("postWatched", "m1", RequestAccount("viewer"))), sent.toList())
    }
}
