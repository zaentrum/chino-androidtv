package cloud.nalet.chino.tv.ui.library

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.junit4.createComposeRule
import cloud.nalet.chino.tv.data.api.ContinueWatchingItem
import cloud.nalet.chino.tv.data.model.Item
import cloud.nalet.chino.tv.ui.theme.ChinoTvTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A row of home the person switched off in settings is left out, as a row
 * with nothing in it is (change 4.C26 of the specification): the other rows
 * keep their order, the hero stays, and a choice changed shows at once.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w960dp-h540dp-xhdpi")
class HomeRowsSwitchedOffTest {
    @get:Rule val compose = createComposeRule()

    private val hero = Item(id = "m1", title = "Quiet Orchard", kind = "movie", year = 2021, rating = 7.4)
    private var hidden by mutableStateOf(emptySet<String>())

    private val rows = listOf(
        "continue watching", "next up", "recently added movies", "recently added shows", "top rated",
    )

    private var managed = 0

    private fun show(
        heroItem: Item? = hero,
        movies: List<Item> = listOf(Item(id = "m2", title = "Paper Station", kind = "movie", year = 2019)),
        series: List<Item> = listOf(Item(id = "s1", title = "Salt Road", kind = "series", year = 2020)),
        topRated: List<Item> = listOf(Item(id = "m3", title = "Glass Meadow", kind = "movie", year = 2018, rating = 8.6)),
        withContinue: Boolean = true,
    ) {
        val midway = ContinueWatchingItem(id = "c1", title = "Lanterns", positionSec = 600, durationSec = 5400, type = "movie")
        val upNext = ContinueWatchingItem(id = "c2", title = "Harbour Lights", type = "episode", upNext = true)
        compose.setContent {
            ChinoTvTheme {
                androidx.compose.ui.platform.LocalInputModeManager.current.let { m ->
                    androidx.compose.runtime.LaunchedEffect(Unit) { m.requestInputMode(androidx.compose.ui.input.InputMode.Keyboard) }
                }
                LibraryContent(
                    movies = movies, series = series,
                    continueWatching = if (withContinue) listOf(midway, upNext) else emptyList(),
                    topRated = topRated,
                    hiddenRows = hidden,
                    onManageHome = { managed++ },
                    watchlist = emptySet(), baseUrl = "https://media.test", streamToken = "t",
                    genres = emptyList(), filter = BrowseFilter(), heroItem = heroItem, heroCount = if (heroItem == null) 0 else 1,
                    onItemSelected = {}, onHeroPlay = {}, onSearch = {}, onSettings = {}, onWatchlist = {},
                    onAccountClick = {}, onMoviesNav = {}, onSeriesNav = {}, noticesBell = null,
                    activeAccount = null, onFilterChange = {}, onZap = {},
                )
            }
        }
        compose.waitForIdle()
    }

    /** The rows on the page, in the order it reads them. */
    private fun shown(): List<String> {
        val out = mutableListOf<String>()
        fun walk(node: SemanticsNode) {
            node.config.getOrNull(SemanticsProperties.Text)?.joinToString("") { it.text }
                ?.takeIf { it in rows }?.let { out += it }
            node.children.forEach(::walk)
        }
        walk(compose.onRoot().fetchSemanticsNode())
        return out
    }

    @Test
    fun `4_C26 with no row switched off every row of home shows, in its order`() {
        show()
        assertEquals(rows, shown())
    }

    @Test
    fun `4_C26 a row switched off is left out, the others keep their order and the hero stays`() {
        hidden = setOf("next-up", "recently-added-shows")
        show()
        assertEquals(listOf("continue watching", "recently added movies", "top rated"), shown())
        assertTrue(compose.onAllNodes(hasText("play")).fetchSemanticsNodes().isNotEmpty())
    }

    @Test
    fun `4_C26 a choice changed shows at once, without a reload, and a row switched on again comes back where it was`() {
        show()
        compose.runOnIdle { hidden = setOf("continue-watching") }
        compose.waitForIdle()
        assertEquals(rows - "continue watching", shown())
        compose.runOnIdle { hidden = emptySet() }
        compose.waitForIdle()
        assertEquals(rows, shown())
    }

    @Test
    fun `4_C26 with all five rows off home shows the hero alone`() {
        hidden = setOf("continue-watching", "next-up", "recently-added-movies", "recently-added-shows", "top-rated")
        show()
        assertEquals(emptyList<String>(), shown())
        assertTrue(compose.onAllNodes(hasText("play")).fetchSemanticsNodes().isNotEmpty())
    }

    private val allRows = setOf("continue-watching", "next-up", "recently-added-movies", "recently-added-shows", "top-rated")

    private fun has(text: String) = compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun `4_C26 no hero and every row that has titles switched off - the empty state, manage home with the focus, and it opens settings`() {
        hidden = allRows
        show(heroItem = null)
        assertTrue(has("nothing on home"))
        assertTrue(has("Every row is switched off in settings."))
        assertEquals(emptyList<String>(), shown())
        compose.onNode(hasText("manage home")).assertIsFocused()
        compose.onNode(hasText("manage home")).performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(1, managed)
    }

    @Test
    fun `4_C26 only the rows that have titles count - the rest switched off or not`() {
        // No titles in the shelves but continue watching, and it is switched off.
        hidden = setOf("continue-watching", "next-up")
        show(heroItem = null, movies = emptyList(), series = emptyList(), topRated = emptyList())
        assertTrue(has("nothing on home"))
        assertTrue(!has("No items yet."))
    }

    @Test
    fun `4_C26 a row still shown, or a hero, keeps home from the empty state`() {
        hidden = allRows - "top-rated"
        show(heroItem = null)
        assertTrue(!has("nothing on home"))
        assertEquals(listOf("top rated"), shown())
    }

    @Test
    fun `4_C26 with a hero and every row off home shows no empty state`() {
        hidden = allRows
        show()
        assertTrue(!has("nothing on home"))
    }

    @Test
    fun `4_C26 a library with no titles keeps its own state`() {
        hidden = allRows
        show(heroItem = null, movies = emptyList(), series = emptyList(), topRated = emptyList(), withContinue = false)
        assertTrue(!has("nothing on home"))
        assertTrue(has("No items yet."))
    }
}
