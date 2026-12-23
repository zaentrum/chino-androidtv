package cloud.nalet.chino.tv.ui.browse

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import cloud.nalet.chino.tv.data.UserFlagsRepository
import cloud.nalet.chino.tv.data.api.ChinoApi
import cloud.nalet.chino.tv.data.api.GenresResponse
import cloud.nalet.chino.tv.data.api.ServerConfigResponse
import cloud.nalet.chino.tv.data.api.StreamTokenResponse
import cloud.nalet.chino.tv.data.auth.ActiveChoice
import cloud.nalet.chino.tv.data.auth.StreamTokenManager
import cloud.nalet.chino.tv.data.model.Item
import cloud.nalet.chino.tv.data.model.ItemsPage
import cloud.nalet.chino.tv.data.telemetry.Telemetry
import cloud.nalet.chino.tv.ui.theme.ChinoTvTheme
import cloud.nalet.chino.tv.ui.theme.ShellScreen
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 5.C23: the sorts "most watched by me" and "most watched here" on Movies and
 * Shows. They are offered where the server says features.most_watched; a card
 * says its number only while one is chosen; on a server without them such a
 * sort is "title". The titles are invented.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w960dp-h540dp-xhdpi")
class MostWatchedSortTest {
    @get:Rule val compose = createComposeRule()

    /** The sort of every list asked for. */
    private val sorts = CopyOnWriteArrayList<String>()

    @Volatile
    private var offered = true

    /** /api/config never answers. */
    private var configSilent = false

    private fun api(kind: String): ChinoApi = java.lang.reflect.Proxy.newProxyInstance(
        ChinoApi::class.java.classLoader, arrayOf(ChinoApi::class.java),
    ) { _, method, args ->
        when (method.name) {
            "serverConfig" -> if (configSilent) {
                kotlin.coroutines.intrinsics.COROUTINE_SUSPENDED
            } else {
                Json { ignoreUnknownKeys = true }
                    .decodeFromString<ServerConfigResponse>("""{"features":{"most_watched":$offered}}""")
            }
            "listItems" -> {
                val sort = args!!.filterIsInstance<String>().last()
                sorts += sort
                val times = when (sort) {
                    "watched_by_me" -> listOf("3", "1", "0")
                    "watched_here" -> listOf("12", if (kind == "series") "1.5" else "2", "0")
                    else -> null
                }
                ItemsPage(
                    listOf("Lantern Field", "Paper Tide", "Copper Hill").mapIndexed { i, name ->
                        val n = times?.let { ""","times_watched":${it[i]}""" }.orEmpty()
                        Json { ignoreUnknownKeys = true }
                            .decodeFromString<Item>("""{"id":"m$i","title":"$name","type":"$kind"$n}""")
                    },
                )
            }
            "listGenres" -> GenresResponse(listOf("Drama"))
            "mintStreamToken" -> StreamTokenResponse(token = "t")
            "hashCode" -> 0
            "equals" -> false
            "toString" -> "the server"
            else -> throw java.io.IOException("not asked here")
        }
    } as ChinoApi

    private fun show(offers: Boolean, kind: String = "movie"): BrowseViewModel {
        offered = offers
        val api = api(kind)
        val ctx = ApplicationProvider.getApplicationContext<android.app.Application>()
        val vm = BrowseViewModel(
            api = api,
            streamTokens = StreamTokenManager(api) { ActiveChoice("viewer", 0) },
            telemetry = Telemetry(ctx) { null },
            userFlags = UserFlagsRepository(api, activeChanges = { 0 }) { ActiveChoice("viewer", 0) },
            openedFor = { "viewer" },
            baseUrl = "https://media.test/api",
            type = "movie",
        )
        compose.setContent {
            ChinoTvTheme {
                ShellScreen {
                    BrowseScreen(
                        viewModel = vm, pageTitle = "Movies", type = "movie", onItemSelected = {},
                        onHomeNav = {}, onMoviesNav = {}, onSeriesNav = {}, onSearch = {}, onSettings = {},
                        onWatchlist = {}, onZapNav = {}, onAccountClick = {},
                    )
                }
            }
        }
        waitFor { shown("Lantern Field") }
        return vm
    }

    private fun waitFor(what: () -> Boolean) = compose.waitUntil(10_000) { what() }

    private fun shown(text: String) = compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty()

    /** OK on the chip [label], scrolled into the sort row first. */
    private fun choose(label: String) {
        val sortRow = hasScrollToNodeAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange) and
            hasAnyDescendant(hasText("year (newest)") or hasText("most watched by me"))
        compose.onNode(sortRow).performScrollToNode(hasText(label))
        compose.onNode(hasText(label) and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
    }

    private fun saysNoNumber() = listOf("0 times", "1 time", "2 times", "3 times", "12 times").forEach {
        compose.onNode(hasText(it)).assertDoesNotExist()
    }

    @Test
    fun `5_C23 the cards say the number only while a sort by how often watched is chosen`() {
        show(offers = true)
        saysNoNumber()

        choose("most watched by me")
        waitFor { shown("3 times") }
        compose.onNode(hasText("1 time")).assertExists()
        compose.onNode(hasText("0 times")).assertExists()
        assertEquals("watched_by_me", sorts.last())

        choose("most watched here")
        waitFor { shown("12 times") }
        compose.onNode(hasText("2 times")).assertExists()
        assertEquals("watched_here", sorts.last())

        choose("title")
        waitFor { sorts.last() == "title" && shown("Lantern Field") }
        saysNoNumber()
    }

    @Test
    fun `5_C23 a show says its average to one decimal`() {
        show(offers = true, kind = "series")
        choose("most watched here")
        waitFor { shown("12.0 times") }
        compose.onNode(hasText("1.5 times")).assertExists()
        compose.onNode(hasText("0.0 times")).assertExists()
    }

    @Test
    fun `5_C23 the titles don't wait for what the server offers`() {
        configSilent = true
        val vm = show(offers = true)
        compose.runOnIdle { vm.setFilters(BrowseFilters(sort = "rating")) }
        waitFor { sorts.size == 2 && shown("Lantern Field") }
        assertEquals("rating", sorts.last())
    }

    @Test
    fun `5_C23 a server that didn't offer them is asked again`() {
        val vm = show(offers = false)
        compose.onNode(hasText("most watched by me")).assertDoesNotExist()
        offered = true
        compose.runOnIdle { vm.setFilters(BrowseFilters(sort = "rating")) }
        waitFor { (vm.state.value as? BrowseUiState.Ready)?.mostWatched == true }
        choose("most watched by me")
        waitFor { shown("3 times") }
    }

    @Test
    fun `5_C23 on a server without them neither is offered and such a sort is title`() {
        val vm = show(offers = false)
        compose.onNode(hasText("most watched by me")).assertDoesNotExist()
        compose.runOnIdle { vm.setFilters(BrowseFilters(sort = "watched_by_me")) }
        waitFor { sorts.size == 2 }
        assertEquals("title", sorts.last())
        assertEquals("title", (vm.state.value as BrowseUiState.Ready).filters.sort)
    }
}
