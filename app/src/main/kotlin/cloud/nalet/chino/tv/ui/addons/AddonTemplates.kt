package cloud.nalet.chino.tv.ui.addons

import cloud.nalet.chino.tv.ui.theme.CardPlace
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.key
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import cloud.nalet.chino.tv.data.addons.Ago
import cloud.nalet.chino.tv.data.addons.actionId
import cloud.nalet.chino.tv.data.addons.drawsSomething
import cloud.nalet.chino.tv.data.addons.factSaid
import cloud.nalet.chino.tv.data.addons.moreFact
import cloud.nalet.chino.tv.data.addons.followRows
import cloud.nalet.chino.tv.data.addons.spokenValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import cloud.nalet.chino.tv.data.addons.Card
import cloud.nalet.chino.tv.data.addons.CardPlaces
import cloud.nalet.chino.tv.data.addons.CardRow
import cloud.nalet.chino.tv.data.addons.cardPlaces
import cloud.nalet.chino.tv.data.addons.ContentAction
import cloud.nalet.chino.tv.data.addons.Detail
import cloud.nalet.chino.tv.data.addons.Fact
import cloud.nalet.chino.tv.data.addons.ListItem
import cloud.nalet.chino.tv.data.addons.agoText
import cloud.nalet.chino.tv.data.addons.dayText
import cloud.nalet.chino.tv.ui.theme.ChinoAccent
import cloud.nalet.chino.tv.ui.theme.ChinoBg
import cloud.nalet.chino.tv.ui.theme.ChinoButton
import cloud.nalet.chino.tv.ui.theme.ChinoDangerButton
import cloud.nalet.chino.tv.ui.theme.ChinoDim
import cloud.nalet.chino.tv.ui.theme.ChinoFg
import cloud.nalet.chino.tv.ui.theme.ChinoFocus
import cloud.nalet.chino.tv.ui.theme.ChinoMonoFamily
import cloud.nalet.chino.tv.ui.theme.ChinoMuted
import cloud.nalet.chino.tv.ui.theme.ChinoSurface
import cloud.nalet.chino.tv.ui.theme.ChinoText
import cloud.nalet.chino.tv.ui.theme.FocusKind
import cloud.nalet.chino.tv.ui.theme.ReturnFocus
import cloud.nalet.chino.tv.ui.theme.focusStyle
import cloud.nalet.chino.tv.ui.theme.rememberItemFocus
import com.composables.icons.lucide.LoaderCircle
import com.composables.icons.lucide.Lucide
import java.util.TimeZone

/*
 * The five templates the TV draws an addon's content with (docs/chino,
 * addons in the apps, 19.6), at the TV's size, in its focus style: cards,
 * facts, rows, list and detail, as chino-web draws them. Each draws what its
 * content holds and nothing it wasn't given a field for. Where a card or a
 * row leads, and what an action does, are the slot's: the templates hand
 * them on.
 */

/** An action pressed, for the slot to run (19.7). */
typealias OnAction = (ContentAction) -> Unit

/** Whether an action is sent now: its button rests (19.7). */
typealias Busy = (ContentAction) -> Boolean

/** A list's row held: its actions, for the slot to open - [row] the row's
 *  requester, for the focus to come back to; null where it has none. */
typealias OnHold = (item: ListItem, row: FocusRequester?) -> Unit

/** A fact's value: its text, or its time as a day ("28 Oct"). */
fun factValue(fact: Fact, now: Long, zone: TimeZone = TimeZone.getDefault()): String =
    fact.text.ifEmpty { dayText(fact.time, now, zone) }

/** The time the templates' ages and days count from, where a caller gives
 *  none: the TV's clock, or a test's. */
internal val LocalAddonNow = staticCompositionLocalOf<() -> Long> { System::currentTimeMillis }

/** `cards`: one line of up to 20 cards, scrolling sideways, under the
 *  heading that names the addon - a group in search, a section on a title's
 *  page - drawn as [line] says ([AddonCardLine]). */
@Composable
fun CardsTemplate(
    addonTitle: String,
    title: String,
    items: List<Card>,
    origin: String?,
    onOpen: OnOpen?,
    modifier: Modifier = Modifier,
    headingStyle: TextStyle = MaterialTheme.typography.titleLarge,
    first: FocusRequester? = null,
    end: Dp = 0.dp,
    line: CardLine = CardLine(),
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        AddonHeading(addonTitle, title, style = headingStyle)
        AddonCardLine(
            items,
            origin,
            onOpen,
            first = first,
            end = end,
            cardWidth = line.cardWidth,
            gap = line.gap,
            lastRow = line.lastRow,
            back = line.back,
            backKey = line.backKey,
            runOn = line.runOn,
            places = line.places,
            place = line.place,
        )
    }
}

/** How a slot draws a line of cards ([AddonCardLine]): the cards' width and
 *  the room between them, whether it is the page's last row, the card the
 *  focus comes back to, and how far it runs on to the screen's edge. */
data class CardLine(
    val cardWidth: Dp = AddonCardWidth,
    val gap: Dp = ChinoFocus.Room,
    val lastRow: Boolean = false,
    val back: ReturnFocus? = null,
    val backKey: String = "",
    val runOn: Dp = 0.dp,
    /** What every card keeps a place for: the whole page's, for a page's
     *  row or a section of a page for one thing (19.C20); the line's own
     *  where null. */
    val places: CardPlaces? = null,
    /** Where the cards stand: their words are the library card's there. */
    val place: CardPlace = CardPlace.Row,
)

/** `facts`: a label and a value under it, fact beside fact as figure 19.6
 *  draws them on a TV, on to the next line where they don't fit. Facts take
 *  no focus; a screen reader hears each as "label: value". */
@Composable
fun FactsTemplate(
    addonTitle: String,
    title: String,
    facts: List<Fact>,
    modifier: Modifier = Modifier,
    headingStyle: TextStyle = MaterialTheme.typography.titleLarge,
    now: Long = LocalAddonNow.current(),
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(16.dp)) {
        AddonHeading(addonTitle, title, style = headingStyle)
        FactsLine(facts, now)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FactsLine(facts: List<Fact>, now: Long) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(48.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        facts.forEach { fact ->
            val value = factValue(fact, now)
            Column(
                modifier = Modifier.clearAndSetSemantics { contentDescription = "${fact.label}: $value" },
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(fact.label, color = ChinoMuted, style = MaterialTheme.typography.bodyLarge)
                Text(value, color = ChinoFg, style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
}

/** A titled row of cards: a page's row, a section of a page for one thing,
 *  drawn as [line] says ([AddonCardLine]). */
@Composable
fun TitledRow(row: CardRow, origin: String?, onOpen: OnOpen?, first: FocusRequester? = null, end: Dp = 0.dp, line: CardLine = CardLine()) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (row.title.isNotEmpty()) {
            Text(
                row.title,
                color = ChinoFg,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() },
            )
        }
        AddonCardLine(
            row.items,
            origin,
            onOpen,
            first = first,
            end = end,
            cardWidth = line.cardWidth,
            gap = line.gap,
            lastRow = line.lastRow,
            back = line.back,
            backKey = line.backKey,
            runOn = line.runOn,
            places = line.places,
            place = line.place,
        )
    }
}

/** The key a page's row is known by to [ReturnFocus]: "row/1". */
fun rowBackKey(index: Int): String = "row/$index"

/** The key a section of a page for one thing is known by: "section/1". */
fun sectionBackKey(index: Int): String = "section/$index"

/** The key a list's row is known by, from its own key ([followRows]): it
 *  stays with the row while the list is read again. */
fun listBackKey(rowKey: String): String = "list/$rowKey"

/** `rows`: several rows of cards, each with its title, up to six of up to
 *  20 cards each, each row moved through card by card and running [runOn]
 *  on to the screen's edge. [first] goes on the first card of the first row,
 *  where the focus starts (figure 19.10); DOWN stays on the last row. With
 *  [back], the card that opened something has the focus again once the
 *  page comes back. */
@Composable
fun RowsTemplate(
    rows: List<CardRow>,
    origin: String?,
    onOpen: OnOpen?,
    modifier: Modifier = Modifier,
    first: FocusRequester? = null,
    end: Dp = 0.dp,
    back: ReturnFocus? = null,
    runOn: Dp = 0.dp,
) {
    // The page is one content: a badge in one row keeps its place in every
    // row's cards.
    val places = cardPlaces(rows.map { it.items })
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(24.dp)) {
        rows.forEachIndexed { i, row ->
            TitledRow(
                row,
                origin,
                onOpen,
                first = if (i == 0) first else null,
                end = end,
                line = CardLine(lastRow = i == rows.lastIndex, back = back, backKey = rowBackKey(i), runOn = runOn, places = places),
            )
        }
    }
}

/** What a screen reader hears of a list's row: its title, then the rest -
 *  its line, its note, how many more asked, its status and how long ago, and
 *  its progress with its facts, each once as a name and a value ("more: 3").
 *  [since] says the time since the progress's last report. */
fun rowSaid(item: ListItem, ago: String, since: Ago? = null): String =
    listOf(
        item.title,
        item.line,
        item.note,
        moreFact(item.more)?.let { factSaid(it) }.orEmpty(),
        item.status?.let { statusSaid(it) }.orEmpty(),
        ago,
        item.progress?.let { spokenValue(it, since) }.orEmpty(),
    )
        .filter { it.isNotEmpty() }
        .joinToString(", ")

/** How wide a row's progress is at most, as figure 19.21 draws it. */
private val ROW_PROGRESS_WIDTH = 460.dp

/** The name of a row's actions: "actions for Wing It!". */
fun actionsFor(title: String): String = "actions for $title"

/**
 * A list's row, which takes the focus as a whole: its picture, its title,
 * its line and a note under them; its status and how long ago at its end.
 * OK opens what it leads to; held, OK opens its actions ([onHold], where it
 * has any). A row with actions that leads nowhere opens them on a short OK
 * too: a button that does nothing would be none, and the person who doesn't
 * know the held OK still reaches them. Named by its title and described by
 * the rest.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ListRow(
    item: ListItem,
    origin: String?,
    onOpen: OnOpen?,
    onHold: ((ListItem) -> Unit)?,
    now: Long,
    modifier: Modifier = Modifier,
    zone: TimeZone = TimeZone.getDefault(),
) {
    val ago = if (item.time.isNotEmpty()) agoText(item.time, now, zone) else ""
    val since: Ago = { agoText(it, now, zone) }
    val more = moreFact(item.more)
    val open = item.open
    val hold = onHold?.takeIf { item.actions.isNotEmpty() }
    val pressable = (open != null && onOpen != null) || hold != null
    val focus = rememberItemFocus()
    val focused = focus.focused
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .focusStyle(focus, FocusKind.Row, surface = ChinoSurface)
            .then(
                if (pressable) {
                    Modifier.combinedClickable(
                        // Leading nowhere, OK opens its actions.
                        onClick = { if (open != null && onOpen != null) onOpen(open) else hold?.invoke(item) },
                        onLongClickLabel = if (hold != null) actionsFor(item.title) else null,
                        onLongClick = hold?.let { { it(item) } },
                    )
                } else {
                    // Nothing to open and no actions: it takes the focus,
                    // so the list is moved through row by row, and offers
                    // nothing to press.
                    Modifier.focusable()
                },
            )
            .clearAndSetSemantics {
                contentDescription = rowSaid(item, ago, since)
                if (pressable) role = Role.Button
            }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AddonPicture(item.picture, item.title, origin, Modifier.width(AddonRowPictureWidth).height(AddonRowPictureHeight))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                item.title,
                color = ChinoFocus.title(ChinoText, focused),
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (item.line.isNotEmpty()) {
                Text(
                    item.line,
                    color = ChinoFocus.text(ChinoMuted, focused),
                    fontSize = 13.sp,
                    fontFamily = ChinoMonoFamily,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (item.note.isNotEmpty() || more != null) {
                // The names, and how many more asked as a fact of its own
                // beside them: a long note shortens, the fact never.
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.Bottom) {
                    if (item.note.isNotEmpty()) {
                        Text(
                            item.note,
                            color = ChinoFocus.text(ChinoMuted, focused),
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                    }
                    more?.let { AddonFact(it, focused = focused) }
                }
            }
            item.progress?.let { AddonProgress(it, since, Modifier.padding(top = 6.dp).widthIn(max = ROW_PROGRESS_WIDTH), focused) }
        }
        // The status and the time at the row's end, the status beside the
        // time. The time keeps its room: a long status shortens, it never
        // pushes the time out of the row.
        item.status?.let { AddonStatus(it, Modifier.widthIn(max = 280.dp)) }
        if (ago.isNotEmpty()) {
            Text(
                ago,
                color = ChinoFocus.text(ChinoDim, focused),
                fontSize = 13.sp,
                fontFamily = ChinoMonoFamily,
                maxLines = 1,
                modifier = Modifier.widthIn(min = 56.dp),
                textAlign = androidx.compose.ui.text.style.TextAlign.End,
            )
        }
    }
}

/** `list`: rows of one thing each, up to 50. [first] goes on the first row,
 *  where the focus starts (figure 19.13); DOWN stays on the last. With
 *  [back], the row that opened something has the focus again once the page
 *  comes back. */
@Composable
fun ListTemplate(
    items: List<ListItem>,
    origin: String?,
    onOpen: OnOpen?,
    onHold: OnHold?,
    modifier: Modifier = Modifier,
    first: FocusRequester? = null,
    now: Long = LocalAddonNow.current(),
    back: ReturnFocus? = null,
    rowKeys: List<String> = followRows(null, items).keys,
) {
    // The row the focus comes back to, where it is one of this list's.
    val keys = rowKeys.map(::listBackKey)
    val returningTo = back?.openedBy?.takeIf { it in keys }
    if (back != null && returningTo != null) {
        LaunchedEffect(returningTo) { back.restore() }
    }
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items.forEachIndexed { i, item ->
            val key = keys[i]
            // A row is followed by its own key while rows before it come and go.
            key(key) {
                val opens: OnOpen? = if (back == null) onOpen else onOpen?.let { go -> { open -> back.opens(key); go(open) } }
                val holds: ((ListItem) -> Unit)? = onHold?.let { h -> { held -> h(held, back?.requester(key)) } }
                ListRow(
                    item,
                    origin,
                    opens,
                    holds,
                    now,
                    modifier = Modifier
                        .then(if (i == 0 && first != null) Modifier.focusRequester(first) else Modifier)
                        .then(
                            if (back != null) {
                                back.target(key)
                            } else {
                                Modifier
                            },
                        )
                        .then(if (i == items.lastIndex) Modifier.focusProperties { down = FocusRequester.Cancel } else Modifier),
                )
            }
        }
    }
}

/** An action's look: the design system's danger button for one the addon
 *  marks so, its emphasized one for the first, its default one else. */
enum class ButtonLook { Danger, Primary, Default }

fun buttonLook(action: ContentAction, first: Boolean): ButtonLook = when {
    action.danger -> ButtonLook.Danger
    first -> ButtonLook.Primary
    else -> ButtonLook.Default
}

/**
 * An action as a button on a page for one thing, in the mono face: the
 * danger button, the emphasized one, or the default one ([look]). While it
 * is sent it rests, as the design system's busy button: the spinner before
 * the label, and a press sends nothing (19.7). It keeps the focus while it
 * rests - a disabled button would give it up.
 */
@Composable
fun AddonActionButton(action: ContentAction, look: ButtonLook, onAction: OnAction?, modifier: Modifier = Modifier, busy: Boolean = false) {
    val press = { if (!busy) onAction?.invoke(action); Unit }
    val label: @Composable RowScope.() -> Unit = {
        if (busy) {
            Icon(Lucide.LoaderCircle, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(action.label, modifier = Modifier.alpha(if (busy) 0.45f else 1f))
    }
    when (look) {
        ButtonLook.Danger -> ChinoDangerButton(onClick = press, modifier = modifier, body = label)
        ButtonLook.Primary -> ChinoButton(onClick = press, modifier = modifier, container = ChinoAccent, content = ChinoBg, filled = true, body = label)
        ButtonLook.Default -> ChinoButton(onClick = press, modifier = modifier, body = label)
    }
}

/** A page for one thing's facts as they are drawn: the values in one line,
 *  with dots between them - "2023 · 4 min · animation, comedy". */
fun factsLine(facts: List<Fact>, now: Long, zone: TimeZone = TimeZone.getDefault()): String =
    facts.joinToString(" · ") { factValue(it, now, zone) }

/** What a screen reader hears of a page for one thing's facts: each as
 *  "label: value", one after the other. */
fun factsSaid(facts: List<Fact>, now: Long, zone: TimeZone = TimeZone.getDefault()): String =
    facts.joinToString(", ") { "${it.label}: ${factValue(it, now, zone)}" }

/**
 * `detail`: a page for one thing - the addon's name small over it, a
 * picture at a poster's size, the title, the facts in one line with dots
 * between them, the text, the status and up to three actions; then up to
 * four sections of cards. What the addon doesn't give is left out. [first]
 * goes on the first action, else on the first card, where the focus starts
 * (figure 19.16). [notice] stands under the addon's name: the banner of an
 * action that failed. An action's button rests while [busy] says it is
 * sent; [actionFocus] gives each its requester.
 */
@Composable
fun DetailTemplate(
    addonTitle: String,
    detail: Detail,
    origin: String?,
    onOpen: OnOpen?,
    onAction: OnAction?,
    modifier: Modifier = Modifier,
    first: FocusRequester? = null,
    notice: (@Composable () -> Unit)? = null,
    busy: Busy? = null,
    actionFocus: ((ContentAction) -> FocusRequester)? = null,
    end: Dp = 0.dp,
    now: Long = LocalAddonNow.current(),
    back: ReturnFocus? = null,
    runOn: Dp = 0.dp,
) {
    Column(modifier = modifier) {
        Text(
            addonTitle,
            color = ChinoMuted,
            fontSize = 14.sp,
            fontFamily = ChinoMonoFamily,
            modifier = Modifier.padding(bottom = 8.dp),
        )
        notice?.invoke()
        Row(horizontalArrangement = Arrangement.spacedBy(24.dp), verticalAlignment = Alignment.Top) {
            AddonPicture(detail.picture, detail.title, origin, Modifier.width(AddonPosterWidth).aspectRatio(2f / 3f))
            Column(modifier = Modifier.weight(1f)) {
                if (detail.title.isNotEmpty()) {
                    Text(
                        detail.title,
                        color = ChinoFg,
                        style = MaterialTheme.typography.headlineLarge,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.semantics { heading() },
                    )
                }
                if (detail.facts.isNotEmpty()) {
                    Text(
                        factsLine(detail.facts, now),
                        color = ChinoText,
                        fontSize = 14.sp,
                        fontFamily = ChinoMonoFamily,
                        modifier = Modifier
                            .padding(top = 8.dp)
                            .clearAndSetSemantics { contentDescription = factsSaid(detail.facts, now) },
                    )
                }
                if (detail.text.isNotEmpty()) {
                    Text(
                        detail.text,
                        color = ChinoText,
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.padding(top = 16.dp).widthIn(max = 640.dp),
                    )
                }
                detail.status?.let { AddonStatus(it, Modifier.padding(top = 16.dp)) }
                detail.progress?.takeIf { drawsSomething(it) }?.let { p ->
                    val since: Ago = { agoText(it, now) }
                    // The platform's progress control, named by the page's
                    // title, its value in words; it takes no focus.
                    Box(
                        modifier = Modifier
                            .padding(top = 16.dp)
                            .widthIn(max = 640.dp)
                            .clearAndSetSemantics {
                                // Without a title, by the addon's name over the page.
                                contentDescription = listOf(detail.title.ifEmpty { addonTitle }, spokenValue(p, since))
                                    .filter { it.isNotEmpty() }.joinToString(", ")
                                progressBarRangeInfo = p.share?.let { ProgressBarRangeInfo((it / 100.0).toFloat(), 0f..1f) }
                                    ?: ProgressBarRangeInfo.Indeterminate
                            },
                    ) {
                        AddonProgress(p, since)
                    }
                }
                if (detail.actions.isNotEmpty()) {
                    Row(
                        modifier = Modifier.padding(top = 20.dp),
                        horizontalArrangement = Arrangement.spacedBy(ChinoFocus.ControlGap),
                    ) {
                        detail.actions.forEachIndexed { i, a ->
                            // A button stays its action's while the page is read again.
                            key(actionId(a)) {
                                AddonActionButton(
                                    a,
                                    buttonLook(a, i == 0),
                                    onAction,
                                    modifier = Modifier
                                        .then(if (i == 0 && first != null) Modifier.focusRequester(first) else Modifier)
                                        .then(actionFocus?.let { Modifier.focusRequester(it(a)) } ?: Modifier),
                                    busy = busy?.invoke(a) == true,
                                )
                            }
                        }
                    }
                }
            }
        }
        if (detail.sections.isNotEmpty()) {
            // The sections are one content, as a page's rows are.
            val places = cardPlaces(detail.sections.map { it.items })
            Column(modifier = Modifier.padding(top = 32.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
                detail.sections.forEachIndexed { i, row ->
                    TitledRow(
                        row,
                        origin,
                        onOpen,
                        // The focus starts on the first card where there is no action.
                        first = if (i == 0 && detail.actions.isEmpty()) first else null,
                        end = end,
                        line = CardLine(lastRow = i == detail.sections.lastIndex, back = back, backKey = sectionBackKey(i), runOn = runOn, places = places),
                    )
                }
            }
        }
    }
}
