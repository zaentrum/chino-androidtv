package cloud.nalet.chino.tv.ui.addons

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import cloud.nalet.chino.tv.data.addons.ContentPlace
import cloud.nalet.chino.tv.data.addons.Contribution
import cloud.nalet.chino.tv.data.addons.Place
import cloud.nalet.chino.tv.data.addons.ScopeTimers
import cloud.nalet.chino.tv.data.addons.Shown
import cloud.nalet.chino.tv.data.addons.Timers
import cloud.nalet.chino.tv.data.addons.WordsPause
import cloud.nalet.chino.tv.data.addons.cardsShown
import cloud.nalet.chino.tv.data.addons.groupKey
import cloud.nalet.chino.tv.data.addons.groupWords
import cloud.nalet.chino.tv.data.addons.libraryDoneFor
import cloud.nalet.chino.tv.data.addons.saidFor
import cloud.nalet.chino.tv.data.addons.searchGroupsOf
import cloud.nalet.chino.tv.ui.theme.ReturnFocus

/*
 * An addon's group in search on a TV (docs/chino, addons in the apps,
 * 19.5.1, figure 19.3): after the library's own results, a group for each
 * contribution to `search.group`, two at the most, headed by the addon's
 * name and the group's title - one line of up to 20 cards as wide as the
 * library's posters, scrolling sideways. A group shows when it is answered
 * and holds something; one that waits, holds nothing, failed or wasn't
 * answered within 3 seconds is left out with its heading. The focus moves
 * down from the library's results into it; back from what a card opened
 * returns to the card.
 *
 * Its read is held by search, not by the grid's row it is drawn in: the grid
 * lets a row go when it scrolls out of sight, and the group keeps its answer.
 */

/** Where the focus comes back to in a group: its card's key starts so. */
const val GROUP_RETURN = "group"

/** A group in search as it stands now: its contribution, its key, its read,
 *  and what it shows. */
class SearchGroupNow(val contribution: Contribution, val key: String, val reads: ContentPlace, val shown: Shown) {
    /** The key the focus comes back to a card of this group by. */
    val returnKey: String get() = "$GROUP_RETURN/$key"
}

/** The groups of the search for some words that show, and what a screen
 *  reader hears of them. */
class SearchGroupsNow(val groups: List<SearchGroupNow>, val said: String)

/**
 * The groups of the server's addons for the search's [query]: asked with its
 * words a quarter of a second after the last key, from the second character
 * on ([WordsPause]); none for other words, at once. [libraryDone] says the
 * library's search is done for [query]: from then on a screen reader hears
 * the groups that show - after the library's results, once for the words.
 * [timers] are a test's clock; the screen's own else.
 */
@Composable
fun rememberSearchGroups(query: String, libraryDone: Boolean, timers: Timers? = null): SearchGroupsNow {
    val view = contributionsView()
    val groups = remember(view.contributions) { searchGroupsOf(view.contributions) }

    var words by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val pause = remember { WordsPause({ words = it }, timers ?: ScopeTimers(scope)) }
    LaunchedEffect(query) { pause.typed(query) }
    DisposableEffect(pause) { onDispose { pause.stop() } }

    val asked = words
    val now = if (asked == null) {
        emptyList()
    } else {
        groups.map { c ->
            val k = groupKey(c, asked)
            key(k) {
                val reads = rememberContentPlace(c, Place.Group, mapOf("words" to asked), timers)
                val shown by reads.shown.collectAsState()
                SearchGroupNow(c, k, reads, shown)
            }
        }
    }

    // The words the library's search is done for, kept while it searches
    // again for them, so the groups aren't said once more.
    var doneFor by remember { mutableStateOf<String?>(null) }
    val nowDoneFor = libraryDoneFor(doneFor, asked, libraryDone && groupWords(query) == asked)
    SideEffect { if (doneFor != nowDoneFor) doneFor = nowDoneFor }
    val counts = now.associate { it.key to cardsShown(it.shown) }
    val said = saidFor(groups, asked, counts, nowDoneFor != null && nowDoneFor == asked)
    return SearchGroupsNow(now.filter { it.shown is Shown.Drawn }, said)
}

/** The room between the library's posters in search, and between a group's
 *  cards. */
val SearchPosterGap: Dp = 20.dp

/** The library's posters to a line in search. */
const val SEARCH_POSTERS_IN_LINE = 6

/** A poster's width in search, in a line [width] wide: six to a line, the
 *  room between them taken out. */
fun searchPosterWidth(width: Dp): Dp = (width - SearchPosterGap * (SEARCH_POSTERS_IN_LINE - 1)) / SEARCH_POSTERS_IN_LINE

/**
 * A group drawn, its cards as wide as the library's posters in the width it
 * is given, its line running on [runOn] to the screen's edge. A card opens a
 * library title's page; [back] gives the focus back to it. [first] goes on
 * its first card, where DOWN from the search field lands where the library
 * found nothing; on the screen's [lastRow] DOWN stays on it.
 */
@Composable
fun AddonSearchGroup(
    group: SearchGroupNow,
    modifier: Modifier = Modifier,
    back: ReturnFocus? = null,
    first: FocusRequester? = null,
    lastRow: Boolean = false,
    runOn: Dp = 0.dp,
) {
    BoxWithConstraints(modifier = modifier) {
        AddonShown(
            contribution = group.contribution,
            shown = group.shown,
            onRetry = group.reads::retry,
            opens = rememberAddonOpens(group.contribution.addon),
            first = first,
            line = CardLine(
                cardWidth = searchPosterWidth(maxWidth),
                gap = SearchPosterGap,
                lastRow = lastRow,
                back = back,
                backKey = group.returnKey,
                runOn = runOn,
            ),
            // As the library's own groups are headed: cast & crew.
            headingStyle = MaterialTheme.typography.titleLarge.copy(fontSize = 22.sp),
        )
    }
}

/** What a screen reader hears, politely, when [said] changes - the web's
 *  role="status": never drawn, as the headings say it. */
@Composable
fun SaidPolitely(said: String, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier.size(1.dp).semantics {
            liveRegion = LiveRegionMode.Polite
            if (said.isNotEmpty()) contentDescription = said
        },
    )
}
