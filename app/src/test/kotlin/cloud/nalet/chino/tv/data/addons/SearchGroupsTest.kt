package cloud.nalet.chino.tv.data.addons

import kotlinx.serialization.json.Json
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue

/**
 * 19.C16: an addon's group in search (19.5.1) - the words it is asked with
 * and when, how many groups, and what a screen reader hears of them and
 * when - on a clock moved by hand.
 */
class SearchGroupsTest {
    private val list = contributionListOf(Json.parseToJsonElement(LIST))!!.contributions
    private val find = list.first { it.key == "find" }

    private fun group(key: String, title: String = key, addonTitle: String = "Sample addon") =
        Contribution("sample", addonTitle, key, Slot.SearchGroup, Template.Cards, title, "puzzle")

    @Test
    fun aGroupIsAskedFromTheSecondCharacterWithTwoHundredAtTheMost() {
        assertNull(groupWords(""))
        assertNull(groupWords("e"))
        assertNull(groupWords("  e  "))
        assertEquals("el", groupWords("el"))
        assertEquals("tears of steel", groupWords("  tears of steel\t"))
        assertEquals(200, codePointCount(groupWords("x".repeat(250))!!))
        // A character as people count it: an emoji is one.
        assertNull(groupWords("🎬"))
        assertEquals("🎬".repeat(200), groupWords("🎬".repeat(201)))
        assertEquals(2, GROUP_FROM_CHARACTERS)
        assertEquals(200, SEARCH_WORDS_LIMIT)
    }

    @Test
    fun searchShowsTwoGroupsInTheOrderOfTheList() {
        assertEquals(listOf(find), searchGroupsOf(list))
        val three = listOf(group("a"), group("b"), list.first { it.key == "about" }, group("c"))
        assertEquals(listOf("a", "b"), searchGroupsOf(three).map { it.key })
    }

    @Test
    fun aScreenReaderHearsEachGroupThatShowsOnceTheLibraryIsDone() {
        assertEquals("Sample addon · open titles, 3 results", groupSaid(find, 3))
        assertEquals("Sample addon · open titles, 1 result", groupSaid(find, 1))
        val other = group("other", title = "not in the library", addonTitle = "requests")
        val both = listOf(find to 3, other to 1)
        assertEquals("Sample addon · open titles, 3 results. requests · not in the library, 1 result", groupsSaid(both, libraryDone = true))
        assertEquals("", groupsSaid(both, libraryDone = false))
        // A group that shows nothing is left out of what is heard.
        assertEquals("requests · not in the library, 1 result", groupsSaid(listOf(find to 0, other to 1), libraryDone = true))
        assertEquals("", groupsSaid(listOf(find to 0), libraryDone = true))
    }

    @Test
    fun aCountIsSaidOnlyForTheWordsItWasGivenFor() {
        val counts = mapOf(groupKey(find, "el") to 3)
        assertEquals("sample/find el", groupKey(find, "el"))
        assertEquals("Sample addon · open titles, 3 results", saidFor(listOf(find), "el", counts, done = true))
        assertEquals("", saidFor(listOf(find), "ele", counts, done = true))
        assertEquals("", saidFor(listOf(find), null, counts, done = true))
        assertEquals("", saidFor(listOf(find), "el", counts, done = false))
    }

    @Test
    fun theLibraryIsDoneForTheWordsUntilTheyChange() {
        assertNull(libraryDoneFor(null, null, libraryDone = true))
        assertNull(libraryDoneFor(null, "el", libraryDone = false))
        assertEquals("el", libraryDoneFor(null, "el", libraryDone = true))
        // Searched again for the same words ("try again"): still done, not said again.
        assertEquals("el", libraryDoneFor("el", "el", libraryDone = false))
        // Other words: not done until the library is.
        assertNull(libraryDoneFor("el", "ele", libraryDone = false))
        assertEquals("ele", libraryDoneFor("el", "ele", libraryDone = true))
    }

    @Test
    fun theWordsAreHandedOverAQuarterOfASecondAfterTheLastKey() {
        val clock = HandClock()
        val handed = mutableListOf<String?>()
        val pause = WordsPause({ handed += it }, clock)
        pause.typed("e")
        assertEquals(0, clock.armed)
        pause.typed("el")
        clock.advance(249)
        assertTrue(handed.isEmpty())
        // Another key restarts the wait.
        pause.typed("ele")
        clock.advance(249)
        assertTrue(handed.isEmpty())
        assertEquals(1, clock.armed)
        clock.advance(1)
        assertEquals(listOf<String?>("ele"), handed)
        assertEquals(0, clock.armed)
        assertEquals(250L, GROUP_AFTER_KEY_MS)
    }

    @Test
    fun newWordsDropTheGroupsAtOnceAndTheSameWordsKeepThem() {
        val clock = HandClock()
        val handed = mutableListOf<String?>()
        val pause = WordsPause({ handed += it }, clock)
        pause.typed("el")
        clock.advance(250)
        assertEquals(listOf<String?>("el"), handed)
        // The same words, as typed with a space after them: nothing changes.
        pause.typed("el ")
        clock.advance(1_000)
        assertEquals(listOf<String?>("el"), handed)
        // Other words: none at once, then the new ones.
        pause.typed("ele")
        assertEquals(listOf<String?>("el", null), handed)
        clock.advance(250)
        assertEquals(listOf<String?>("el", null, "ele"), handed)
        // Down to one character: none, and nothing asked.
        pause.typed("e")
        assertEquals(listOf<String?>("el", null, "ele", null), handed)
        assertEquals(0, clock.armed)
    }

    @Test
    fun searchGoneHandsNothingOver() {
        val clock = HandClock()
        val handed = mutableListOf<String?>()
        val pause = WordsPause({ handed += it }, clock)
        pause.typed("el")
        pause.stop()
        assertEquals(0, clock.armed)
        clock.advance(1_000)
        assertTrue(handed.isEmpty())
    }
}
