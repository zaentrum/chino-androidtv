package cloud.nalet.chino.tv.ui.library

import android.os.Looper
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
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
 * is left while the request waits (issue 110). The titles are invented.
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
                    listOf(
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
            ) as T
        }
        val vm = ViewModelProvider(store, factory).get(LibraryViewModel::class.java)
        eventually("home never came up") { vm.state.value is LibraryUiState.Ready }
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

    /** Removes the card and leaves home while the request waits. */
    private fun removeAndLeave(vm: LibraryViewModel) {
        vm.removeFromContinueWatching("m1")
        assertEquals(emptyList<String>(), vm.shelf())
        shadowOf(Looper.getMainLooper()).idle()
        store.clear()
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
}
