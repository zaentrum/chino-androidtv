package cloud.nalet.chino.tv.ui.library

import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import cloud.nalet.chino.tv.data.UserFlagsRepository
import cloud.nalet.chino.tv.data.api.ChinoApi
import cloud.nalet.chino.tv.data.api.ContinueWatchingItem
import cloud.nalet.chino.tv.data.api.ContinueWatchingResponse
import cloud.nalet.chino.tv.data.api.Episode
import cloud.nalet.chino.tv.data.api.GenresResponse
import cloud.nalet.chino.tv.data.api.NextEpisodeResponse
import cloud.nalet.chino.tv.data.api.ProgressResponse
import cloud.nalet.chino.tv.data.api.Season
import cloud.nalet.chino.tv.data.api.SeriesEpisodes
import cloud.nalet.chino.tv.data.api.StreamTokenResponse
import cloud.nalet.chino.tv.data.auth.ActiveChoice
import cloud.nalet.chino.tv.data.auth.StreamTokenManager
import cloud.nalet.chino.tv.data.model.Item
import cloud.nalet.chino.tv.data.model.ItemsPage
import cloud.nalet.chino.tv.data.telemetry.Telemetry
import cloud.nalet.chino.tv.ui.browse.BrowseUiState
import cloud.nalet.chino.tv.ui.browse.BrowseViewModel
import cloud.nalet.chino.tv.ui.detail.DetailUiState
import cloud.nalet.chino.tv.ui.detail.DetailViewModel
import cloud.nalet.chino.tv.ui.detail.Day
import kotlinx.coroutines.runBlocking
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import retrofit2.HttpException
import retrofit2.Response

/**
 * A show's mark is its episodes' too (change 6.C28): after mark, mark again
 * and unmark, the title page, Home's cards and Shows say what chino-api has
 * now, and a mark it refuses, with the catalog down, marks nothing. The
 * titles are invented.
 */
@RunWith(RobolectricTestRunner::class)
class MarkShow6C28Test {
    /** The show and its episodes are marked, as the server has them. */
    @Volatile private var marked = false

    /** The second episode has no mark of its own: added since the show was marked. */
    @Volatile private var added = false

    /** A write is answered 502, and nothing is written. */
    @Volatile private var catalogDown = false

    private var writes = 0

    private fun at(on: Boolean) = if (on) "2026-10-01T20:00:00Z" else null

    private fun show() = Item(id = "s1", title = "Paper Station", kind = "series", watchedAt = at(marked))

    private fun write(to: Boolean) {
        writes++
        if (catalogDown) throw HttpException(Response.error<Unit>(502, "".toResponseBody(null)))
        marked = to
        added = false
    }

    private val api = java.lang.reflect.Proxy.newProxyInstance(
        ChinoApi::class.java.classLoader, arrayOf(ChinoApi::class.java),
    ) { _, method, args ->
        when (method.name) {
            "getItem" -> show()
            "getProgress" -> ProgressResponse(positionSec = 0)
            "similar" -> ItemsPage()
            "listItems" -> ItemsPage(items = listOf(show()))
            "listGenres" -> GenresResponse(emptyList())
            "seriesEpisodes" -> SeriesEpisodes(
                listOf(
                    Season(
                        1,
                        (1..2).map { n ->
                            Episode(
                                id = "e$n", title = "Part $n", seasonNumber = 1, episodeNumber = n, parentId = "s1",
                                durationMs = 1_500_000L, watchedAt = at(marked && !(added && n == 2)),
                            )
                        },
                    ),
                ),
            )
            // The second episode stopped part way, until the show is marked.
            "continueWatching" -> ContinueWatchingResponse(
                if (marked) emptyList() else listOf(
                    ContinueWatchingItem(
                        id = "e2", title = "Part 2", type = "episode", parentId = "s1",
                        seasonNumber = 1, episodeNumber = 2, positionSec = 600, durationSec = 1500,
                    ),
                ),
            )
            "nextEpisode" -> NextEpisodeResponse()
            "mintStreamToken" -> StreamTokenResponse(token = "t")
            "postWatched", "postWatchedOn" -> write(true)
            "deleteWatched" -> write(false)
            "hashCode" -> 0
            "equals" -> false
            "toString" -> "the server"
            else -> throw java.io.IOException("not asked here")
        }
    } as ChinoApi

    private val ctx = ApplicationProvider.getApplicationContext<android.app.Application>()
    private fun tokens() = StreamTokenManager(api) { ActiveChoice("viewer", 0) }
    private fun flags() = UserFlagsRepository(api, activeChanges = { 0 }) { ActiveChoice("viewer", 0) }
    private fun telemetry() = Telemetry(ctx) { null }

    private fun eventually(check: () -> Boolean) {
        val until = System.currentTimeMillis() + 5_000
        while (true) {
            shadowOf(Looper.getMainLooper()).idle()
            if (check()) return
            check(System.currentTimeMillis() < until) { "never got there" }
            Thread.sleep(10)
        }
    }

    private fun titlePage(): DetailViewModel {
        val vm = DetailViewModel(
            api = api, streamTokens = tokens(), userFlags = flags(), openedFor = { "viewer" },
            telemetry = telemetry(), baseUrl = "https://media.test/api", itemId = "s1",
            playCaps = { throw IllegalStateException("no caps here") },
        )
        eventually { vm.state.value is DetailUiState.Ready }
        return vm
    }

    private fun DetailViewModel.ready() = state.value as DetailUiState.Ready
    private fun DetailViewModel.checks() = ready().seasons.flatMap { it.episodes }.map { it.watchedAt != null }
    private fun DetailViewModel.showsMarked() =
        checks() == listOf(true, true) && ready().episodeResume.isEmpty() && ready().seriesPlay?.positionSec == 0
    private fun DetailViewModel.showsUnmarked() =
        checks() == listOf(false, false) && "e2" in ready().episodeResume && ready().seriesPlay?.positionSec == 600

    @Test
    fun `6C28 a show's mark and unmark show on its rows, resume and first button`() {
        val vm = titlePage()
        assertEquals(true, vm.showsUnmarked())
        vm.toggleWatched()
        eventually { vm.showsMarked() }
        assertNotNull(vm.ready().item.watchedAt)
        vm.toggleWatched()
        eventually { vm.showsUnmarked() }
        assertNull(vm.ready().item.watchedAt)
    }

    @Test
    fun `6C28 a show marked on a chosen day shows on its rows`() {
        val vm = titlePage()
        runBlocking { vm.markWatchedOn(null, Day(2026, 10, 1)) }
        eventually { vm.showsMarked() }
    }

    @Test
    fun `6C28 mark again with Today marks the episode added since`() {
        marked = true
        added = true
        val vm = titlePage()
        assertEquals(listOf(true, false), vm.checks())
        vm.markAgainToday(null)
        eventually { vm.checks() == listOf(true, true) }
    }

    @Test
    fun `6C28 a show's mark that gets a 502 does not look marked`() {
        catalogDown = true
        val vm = titlePage()
        vm.toggleWatched()
        eventually { writes == 1 && vm.ready().item.watchedAt == null }
        assertEquals(true, vm.showsUnmarked())
    }

    @Test
    fun `6C28 a show's unmark that gets a 502 stays marked`() {
        marked = true
        catalogDown = true
        val vm = titlePage()
        vm.toggleWatched()
        eventually { writes == 1 && vm.ready().item.watchedAt != null }
        assertEquals(listOf(true, true), vm.checks())
    }

    private fun home(): LibraryViewModel {
        val vm = LibraryViewModel(
            api = api, streamTokens = tokens(), telemetry = telemetry(), baseUrl = "https://media.test/api",
            userFlags = flags(), openedFor = { "viewer" },
        )
        eventually { vm.state.value is LibraryUiState.Ready }
        return vm
    }

    private fun LibraryViewModel.ready() = state.value as LibraryUiState.Ready

    @Test
    fun `6C28 a show marked from its card leaves continue watching at once`() {
        val vm = home()
        assertEquals(listOf("e2"), vm.ready().continueWatching.map { it.id })
        vm.toggleWatched("s1", markWatched = true)
        eventually { vm.ready().continueWatching.isEmpty() }
    }

    @Test
    fun `6C28 a show's card comes back when its mark gets a 502`() {
        catalogDown = true
        val vm = home()
        vm.toggleWatched("s1", markWatched = true)
        eventually { writes == 1 && vm.ready().series.map { it.id } == listOf("s1") }
        assertNull(vm.ready().series.single().watchedAt)
    }

    @Test
    fun `6C28 a show's card on Shows does not look marked after a 502`() {
        catalogDown = true
        val vm = BrowseViewModel(
            api = api, streamTokens = tokens(), telemetry = telemetry(), userFlags = flags(),
            baseUrl = "https://media.test/api", type = "series", openedFor = { "viewer" },
        )
        eventually { vm.state.value is BrowseUiState.Ready }
        vm.toggleWatched("s1", markWatched = true)
        eventually { writes == 1 && (vm.state.value as BrowseUiState.Ready).items.single().watchedAt == null }
    }
}
