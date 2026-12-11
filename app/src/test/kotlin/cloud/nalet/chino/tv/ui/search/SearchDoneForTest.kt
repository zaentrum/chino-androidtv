package cloud.nalet.chino.tv.ui.search

import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import cloud.nalet.chino.tv.data.SlotActions
import cloud.nalet.chino.tv.data.UserFlagsRepository
import cloud.nalet.chino.tv.data.api.ChinoApi
import cloud.nalet.chino.tv.data.api.SearchResponse
import cloud.nalet.chino.tv.data.api.StreamTokenResponse
import cloud.nalet.chino.tv.data.auth.ActiveChoice
import cloud.nalet.chino.tv.data.auth.StreamTokenManager
import cloud.nalet.chino.tv.data.model.Item
import cloud.nalet.chino.tv.data.telemetry.Telemetry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.time.Duration
import java.util.concurrent.ConcurrentHashMap

/**
 * 19.C16, 19.5.1: the words the library's search is done for - found,
 * found nothing, or failed - and none while it searches: a screen reader
 * hears the addons' groups after it.
 */
@RunWith(RobolectricTestRunner::class)
class SearchDoneForTest {
    /** The library's answers by the words, held until the test gives them. */
    private val answers = ConcurrentHashMap<String, CompletableDeferred<SearchResponse>>()

    private fun answerFor(q: String) = answers.getOrPut(q) { CompletableDeferred() }

    private val api = java.lang.reflect.Proxy.newProxyInstance(
        ChinoApi::class.java.classLoader, arrayOf(ChinoApi::class.java),
    ) { _, method, args ->
        when (method.name) {
            "search" -> runBlocking { answerFor(args[0] as String).await() }
            "mintStreamToken" -> StreamTokenResponse(token = "t")
            "hashCode" -> 0
            "equals" -> false
            "toString" -> "the server"
            else -> throw java.io.IOException("not asked here")
        }
    } as ChinoApi

    private fun eventually(check: () -> Boolean) {
        val until = System.currentTimeMillis() + 5_000
        while (true) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50))
            if (check()) return
            check(System.currentTimeMillis() < until) { "never got there" }
            Thread.sleep(10)
        }
    }

    private fun viewModel(): SearchViewModel {
        val ctx = ApplicationProvider.getApplicationContext<android.app.Application>()
        return SearchViewModel(
            api = api,
            streamTokens = StreamTokenManager(api) { ActiveChoice("viewer", 0) },
            telemetry = Telemetry(ctx) { null },
            baseUrl = "https://media.example/api",
            slotActions = SlotActions(OkHttpClient()),
            userFlags = UserFlagsRepository(api, activeChanges = { 0 }) { ActiveChoice("viewer", 0) },
            appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
            openedFor = { "viewer" },
        )
    }

    @Test
    fun theLibrarysSearchIsDoneForTheWordsItFoundSomethingFoundNothingOrFailedFor() {
        answerFor("pioneer").complete(SearchResponse(items = listOf(Item(id = "i1", title = "Pioneer One"))))
        answerFor("ee").complete(SearchResponse())
        answerFor("eel").completeExceptionally(IllegalStateException("the library didn't answer"))
        val vm = viewModel()
        vm.onQueryChange("pioneer")
        assertNull("while it searches", vm.searchedFor.value)
        eventually { vm.state.value is SearchUiState.Results }
        assertEquals("pioneer", vm.searchedFor.value)

        // Other words: not done for them, at once.
        vm.onQueryChange("ee")
        assertNull(vm.searchedFor.value)
        eventually { vm.state.value == SearchUiState.NoMatches }
        assertEquals("found nothing", "ee", vm.searchedFor.value)

        vm.onQueryChange("eel")
        assertNull(vm.searchedFor.value)
        eventually { vm.state.value is SearchUiState.Error }
        assertEquals("failed", "eel", vm.searchedFor.value)

        vm.onQueryChange("")
        assertNull("no words", vm.searchedFor.value)
    }
}
