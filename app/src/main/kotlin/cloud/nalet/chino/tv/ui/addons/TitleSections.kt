package cloud.nalet.chino.tv.ui.addons

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.relocation.BringIntoViewResponder
import androidx.compose.foundation.relocation.bringIntoViewResponder
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cloud.nalet.chino.tv.data.addons.ContentPlace
import cloud.nalet.chino.tv.data.addons.Contribution
import cloud.nalet.chino.tv.data.addons.ContributionContent
import cloud.nalet.chino.tv.data.addons.Place
import cloud.nalet.chino.tv.data.addons.Shown
import cloud.nalet.chino.tv.data.addons.Timers
import cloud.nalet.chino.tv.data.addons.sectionGroups
import cloud.nalet.chino.tv.data.addons.sectionValues
import cloud.nalet.chino.tv.data.addons.titleSectionsOf
import cloud.nalet.chino.tv.ui.theme.ReturnFocus
import kotlin.math.max
import kotlin.math.min

/*
 * An addon's sections on a title's page on a TV (docs/chino, addons in the
 * apps, 19.5.2, figure 19.6): after "more like this", or last on the page,
 * a section for each contribution to `title.section`, three at the most -
 * lines of facts, or a row of cards as "more like this" draws its row. A
 * section shows when it is answered and holds something; one that waits,
 * holds nothing or failed is left out with its heading, and takes no room.
 * Nothing of an addon joins the row of actions.
 *
 * The focus moves down from "more like this" into a section of cards, card
 * by card. Facts take no focus: they come into view with the row after them,
 * and the facts after the last row with the rows before them
 * ([factsComeAlong]).
 */

/** Where the focus comes back to on a title's page: a section's card's key
 *  starts so. */
const val SECTION_RETURN = "section"

/** A section of a title's page as it stands now: its contribution, its read,
 *  and what it shows. */
class SectionNow(val contribution: Contribution, val reads: ContentPlace, val shown: Shown) {
    /** A row of cards the focus moves into, not facts. */
    val isRow: Boolean get() = (shown as? Shown.Drawn)?.content is ContributionContent.Cards

    /** The key the focus comes back to a card of this section by. */
    val returnKey: String get() = "$SECTION_RETURN/${contribution.addon}/${contribution.key}"
}

/**
 * The sections of the server's addons for the title of catalog id [titleId]
 * ([cloud.nalet.chino.tv.data.addons.sectionTitleId]): none for null. Asked
 * once they enter the page - once its own parts show - and again only for
 * another title, another account, or a list that names another
 * contribution. [timers] are a test's clock; the page's own else.
 */
@Composable
fun rememberTitleSections(titleId: String?, timers: Timers? = null): List<SectionNow> {
    if (titleId == null) return emptyList()
    val view = contributionsView()
    val sections = remember(view.contributions) { titleSectionsOf(view.contributions) }
    val values = remember(titleId) { sectionValues(titleId) }
    return sections.map { c ->
        key("${c.addon}/${c.key} $titleId") {
            val reads = rememberContentPlace(c, Place.Section, values, timers)
            val shown by reads.shown.collectAsState()
            SectionNow(c, reads, shown)
        }
    }
}

/** The facts after a title page's last row of cards: where they stand, for
 *  the rows before them to bring them into view ([factsComeAlong]). */
class TrailingFacts {
    internal var at: LayoutCoordinates? = null
}

/**
 * The sections that show, as a TV's page stands them: each row of cards with
 * the facts before it, which come into view with it, the facts after the
 * last row in [trailing]. Their cards are "more like this"'s, running on
 * [runOn] to the screen's edge, [end] past the last one; [back] gives the
 * focus back to a card that opened something; [room] is how tall a part may
 * be and still come into view whole. The last row is the page's last: DOWN
 * stays on it.
 */
@Composable
fun TitleSections(
    sections: List<SectionNow>,
    trailing: TrailingFacts,
    room: Dp,
    modifier: Modifier = Modifier,
    back: ReturnFocus? = null,
    end: Dp = 0.dp,
    runOn: Dp = 0.dp,
) {
    val drawn = sections.filter { it.shown is Shown.Drawn }
    if (drawn.isEmpty()) return
    val stood = sectionGroups(drawn) { it.isRow }
    Column(modifier = modifier) {
        stood.rows.forEachIndexed { i, (facts, row) ->
            key(row.returnKey) {
                Column(modifier = Modifier.comesIntoViewWhole(room)) {
                    facts.forEach { Section(it) }
                    Section(
                        row,
                        line = CardLine(
                            lastRow = i == stood.rows.lastIndex,
                            back = back,
                            backKey = row.returnKey,
                            runOn = runOn,
                        ),
                        end = end,
                    )
                }
            }
        }
        // Where none are, the coordinates kept go with what they were on.
        if (stood.trailing.isNotEmpty()) {
            Column(modifier = Modifier.onGloballyPositioned { trailing.at = it }) {
                stood.trailing.forEach { Section(it) }
            }
        }
    }
}

/** One section drawn, 40 dp under what stands above it, as "more like
 *  this" stands under the page's parts. */
@Composable
private fun Section(s: SectionNow, line: CardLine = CardLine(), end: Dp = 0.dp) = key(s.returnKey) {
    AddonShown(
        contribution = s.contribution,
        shown = s.shown,
        onRetry = s.reads::retry,
        modifier = Modifier.padding(top = 40.dp),
        opens = rememberAddonOpens(s.contribution.addon),
        line = line,
        end = end,
    )
}

/**
 * What the modifier is on comes into view whole with an item in it that is
 * brought into view - the facts of a section with the row after them, as
 * the focus enters the row from above or below - where it is no taller
 * than [room]; a taller one leaves it to the item.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Modifier.comesIntoViewWhole(room: Dp): Modifier {
    val roomPx = with(LocalDensity.current) { room.toPx() }
    val whole = remember { WholeInView() }
    whole.roomPx = roomPx
    return this
        .onGloballyPositioned { whole.at = it }
        .bringIntoViewResponder(whole)
}

/**
 * Asks its parent to bring into view the whole of what it is on, in place
 * of the item in it brought into view, where the whole fits in [roomPx]:
 * the item's own request widened, so that nothing else asks the page to
 * scroll and the two never pull it two ways.
 */
@OptIn(ExperimentalFoundationApi::class)
private class WholeInView : BringIntoViewResponder {
    var at: LayoutCoordinates? = null
    var roomPx = 0f

    override fun calculateRectForParent(localRect: Rect): Rect {
        val height = at?.takeIf { it.isAttached }?.size?.height?.toFloat() ?: return localRect
        if (height > roomPx) return localRect
        return Rect(localRect.left, min(localRect.top, 0f), localRect.right, max(localRect.bottom, height))
    }

    // Nothing of its own scrolls.
    override suspend fun bringChildIntoView(localRect: () -> Rect?) = Unit
}

/**
 * The facts after a title page's last row of cards ([trailing]) come into
 * view with an item brought into view in what the modifier is on - the
 * rows before them - where both fit in [room]: so they show with the last
 * row, and with any part of the page near enough to them.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Modifier.factsComeAlong(trailing: TrailingFacts, room: Dp): Modifier {
    val roomPx = with(LocalDensity.current) { room.toPx() }
    val along = remember(trailing) { FactsAlong(trailing) }
    along.roomPx = roomPx
    return this
        .onGloballyPositioned { along.at = it }
        .bringIntoViewResponder(along)
}

/** Asks its parent to bring into view the item brought into view and the
 *  [trailing] facts together, where both fit in [roomPx]; the item alone
 *  where they don't, or where no facts follow the last row. */
@OptIn(ExperimentalFoundationApi::class)
private class FactsAlong(private val trailing: TrailingFacts) : BringIntoViewResponder {
    var at: LayoutCoordinates? = null
    var roomPx = 0f

    override fun calculateRectForParent(localRect: Rect): Rect {
        val own = at?.takeIf { it.isAttached } ?: return localRect
        val facts = trailing.at?.takeIf { it.isAttached } ?: return localRect
        val b = own.localBoundingBoxOf(facts, clipBounds = false)
        val both = Rect(min(localRect.left, b.left), min(localRect.top, b.top), max(localRect.right, b.right), max(localRect.bottom, b.bottom))
        return if (both.height <= roomPx) both else localRect
    }

    // Nothing of its own scrolls.
    override suspend fun bringChildIntoView(localRect: () -> Rect?) = Unit
}
