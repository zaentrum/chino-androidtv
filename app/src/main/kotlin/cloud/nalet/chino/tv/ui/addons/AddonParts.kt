package cloud.nalet.chino.tv.ui.addons

import cloud.nalet.chino.tv.ui.theme.CardPlace
import cloud.nalet.chino.tv.ui.theme.cardWords
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import cloud.nalet.chino.tv.R
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.runtime.getValue
import cloud.nalet.chino.tv.data.addons.Ago
import cloud.nalet.chino.tv.data.addons.Progress
import cloud.nalet.chino.tv.data.addons.ProgressFact
import cloud.nalet.chino.tv.data.addons.ProgressState
import cloud.nalet.chino.tv.data.addons.drawsSomething
import cloud.nalet.chino.tv.data.addons.progressFacts
import cloud.nalet.chino.tv.data.addons.showsLoader
import cloud.nalet.chino.tv.data.addons.valueLine
import cloud.nalet.chino.tv.ui.theme.ChinoDim
import cloud.nalet.chino.tv.ui.theme.ChinoBg
import cloud.nalet.chino.tv.data.addons.Badge
import cloud.nalet.chino.tv.data.addons.COULDNT_LOAD_PAGE
import cloud.nalet.chino.tv.data.addons.Card
import cloud.nalet.chino.tv.data.addons.cardPlaces
import cloud.nalet.chino.tv.data.addons.cardFace
import cloud.nalet.chino.tv.data.addons.OWN_PLACES
import cloud.nalet.chino.tv.data.addons.CardPlaces
import cloud.nalet.chino.tv.data.addons.BadgePlace
import cloud.nalet.chino.tv.data.addons.ContentOpen
import cloud.nalet.chino.tv.data.addons.HEADING_DOT
import cloud.nalet.chino.tv.data.addons.NOTHING_HERE_YET
import cloud.nalet.chino.tv.data.addons.Status
import cloud.nalet.chino.tv.data.addons.StatusState
import cloud.nalet.chino.tv.data.addons.TRY_AGAIN
import cloud.nalet.chino.tv.data.addons.Tone
import cloud.nalet.chino.tv.data.addons.failedReason
import cloud.nalet.chino.tv.data.auth.RenewalPauses
import cloud.nalet.chino.tv.ui.library.EmptyMetaLine
import cloud.nalet.chino.tv.ui.theme.ArtworkPlaceholder
import cloud.nalet.chino.tv.ui.theme.ChinoAccent
import cloud.nalet.chino.tv.ui.theme.ChinoBorderControl
import cloud.nalet.chino.tv.ui.theme.ChinoBorderHi
import cloud.nalet.chino.tv.ui.theme.ChinoButton
import cloud.nalet.chino.tv.ui.theme.ChinoCard
import cloud.nalet.chino.tv.ui.theme.ChinoError
import cloud.nalet.chino.tv.ui.theme.ChinoFg
import cloud.nalet.chino.tv.ui.theme.ChinoFocus
import cloud.nalet.chino.tv.ui.theme.ChinoMonoFamily
import cloud.nalet.chino.tv.ui.theme.ChinoMuted
import cloud.nalet.chino.tv.ui.theme.ChinoSignalAmber
import cloud.nalet.chino.tv.ui.theme.ChinoSignalGreen
import cloud.nalet.chino.tv.ui.theme.ChinoSurface
import cloud.nalet.chino.tv.ui.theme.ChinoSurfaceHi
import cloud.nalet.chino.tv.ui.theme.ChinoText
import cloud.nalet.chino.tv.ui.theme.FocusKind
import cloud.nalet.chino.tv.ui.theme.HeldFocus
import cloud.nalet.chino.tv.ui.theme.ItemFocus
import cloud.nalet.chino.tv.ui.theme.ReturnFocus
import cloud.nalet.chino.tv.ui.theme.focusStyle
import cloud.nalet.chino.tv.ui.theme.rememberItemFocus
import cloud.nalet.chino.tv.ui.theme.runToScreenEnd
import cloud.nalet.chino.tv.ui.theme.shelfPadding
import cloud.nalet.chino.tv.ui.theme.shelfRoom
import cloud.nalet.chino.tv.ui.theme.tvDp
import cloud.nalet.chino.tv.ui.theme.tvSp
import coil.compose.SubcomposeAsyncImage

/*
 * The parts an addon's templates are drawn with on a TV (docs/chino, addons
 * in the apps, 19.5 and 19.6): the heading that names the addon, chino's own
 * card at the library's poster size, the design system's badge, status and
 * empty states, as chino-web draws them, in the TV's focus style. Every text
 * an addon wrote is shown as it wrote it, as text; every size of a text in
 * sp, so it follows the TV's text size.
 */

/** Where a card or a row leads, for the slot to say. */
typealias OnOpen = (ContentOpen) -> Unit

/** A card's width: the library's posters'. */
val AddonCardWidth: Dp = 180.dp

/** A list's row picture: 80 × 120 on a 1920 × 1080 screen (figure 19.13). */
val AddonRowPictureWidth: Dp = tvDp(40f)
val AddonRowPictureHeight: Dp = tvDp(60f)

/** The poster of a page for one thing: 240 × 360 on a 1920 × 1080 screen
 *  (figure 19.16). */
val AddonPosterWidth: Dp = tvDp(120f)

/** The test tag of the picture of "nothing here yet" and "couldn't load this
 *  page". */
internal const val STATE_PICTURE_TAG = "addon-state-picture"

/** The text "Loading", as a screen reader hears a page that loads. */
const val LOADING_NAME = "Loading"

/** The heading's words: "requests · not in the library". */
fun headingText(addonTitle: String, title: String): String = "$addonTitle$HEADING_DOT$title"

/**
 * The heading an addon's content stands under: the addon's name, quieter,
 * a dot, then the contribution's title - in the heading face, in [style]: a
 * row's on a title's page, a page's own at its top.
 */
@Composable
fun AddonHeading(
    addonTitle: String,
    title: String,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.titleLarge,
) {
    Text(
        text = buildAnnotatedString {
            withStyle(SpanStyle(color = ChinoMuted, fontWeight = FontWeight.Medium)) {
                append(addonTitle)
                append(HEADING_DOT)
            }
            append(title)
        },
        color = ChinoFg,
        style = style,
        fontWeight = FontWeight.SemiBold,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier.semantics { heading() },
    )
}

/** A badge's colours, of the design system's tones: border, fill, text. */
internal fun toneColors(tone: Tone): Triple<Color, Color, Color> = when (tone) {
    Tone.Neutral -> Triple(ChinoBorderHi, ChinoSurfaceHi, ChinoMuted)
    Tone.Blue -> Triple(Color(0xFF3F6697), Color(0xFF162333), ChinoAccent)
    Tone.Green -> Triple(Color(0xFF2C6342), Color(0xFF11221C), ChinoSignalGreen)
    Tone.Amber -> Triple(Color(0xFF846B3B), Color(0xFF28241A), ChinoSignalAmber)
}

/** A badge, in the design system's tones: square, in the mono face. */
@Composable
fun AddonBadge(badge: Badge, modifier: Modifier = Modifier) {
    val (border, fill, text) = toneColors(badge.tone)
    Box(
        modifier = modifier
            .heightIn(min = 20.dp)
            .border(1.dp, border, RectangleShape)
            .background(fill)
            .padding(horizontal = 8.dp, vertical = 2.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(badge.text, color = text, fontSize = 12.sp, fontFamily = ChinoMonoFamily, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** A status's colours, of the design system's states: border, fill, text. */
internal fun stateColors(state: StatusState): Triple<Color, Color, Color> = when (state) {
    StatusState.Neutral -> Triple(ChinoBorderHi, ChinoSurfaceHi, ChinoMuted)
    StatusState.Information -> Triple(Color(0xFF3F6697), Color(0xFF15202E), ChinoAccent)
    StatusState.Success -> Triple(Color(0xFF2C6342), Color(0xFF101F1B), ChinoSignalGreen)
    StatusState.Warning -> Triple(Color(0xFF846B3B), Color(0xFF24211A), ChinoSignalAmber)
    StatusState.Error -> Triple(Color(0xFF873F45), Color(0xFF25171C), ChinoError)
}

/** What a screen reader hears of a status: its text, and the state first
 *  for a warning or an error - "warning: waiting". */
fun statusSaid(status: Status): String = when (status.state) {
    StatusState.Warning -> "warning: ${status.text}"
    StatusState.Error -> "error: ${status.text}"
    else -> status.text
}

/** A status's glyph, as the design system draws it in 12 units. */
internal fun DrawScope.stateGlyph(state: StatusState, color: Color) {
    val u = size.width / 12f
    val stroke = Stroke(width = 1.5f * u, cap = StrokeCap.Square)
    fun line(x1: Float, y1: Float, x2: Float, y2: Float, width: Float = 1.5f) =
        drawLine(color, Offset(x1 * u, y1 * u), Offset(x2 * u, y2 * u), strokeWidth = width * u, cap = StrokeCap.Square)
    when (state) {
        StatusState.Success -> drawPath(
            Path().apply {
                moveTo(2f * u, 6.5f * u)
                lineTo(4.75f * u, 9.25f * u)
                lineTo(10f * u, 3f * u)
            },
            color,
            style = stroke,
        )
        StatusState.Information -> {
            line(6f, 5.5f, 6f, 10f)
            line(6f, 2.25f, 6f, 2.75f, 1.75f)
        }
        StatusState.Warning -> {
            drawPath(
                Path().apply {
                    moveTo(6f * u, 1.5f * u)
                    lineTo(11f * u, 10.5f * u)
                    lineTo(1f * u, 10.5f * u)
                    close()
                },
                color,
                style = Stroke(width = 1.25f * u),
            )
            line(6f, 5f, 6f, 7f, 1.25f)
            line(6f, 8.75f, 6f, 9f, 1.25f)
        }
        StatusState.Error -> {
            line(2.75f, 2.75f, 9.25f, 9.25f)
            line(9.25f, 2.75f, 2.75f, 9.25f)
        }
        StatusState.Neutral -> line(3f, 6f, 9f, 6f)
    }
}

/** A status, the design system's chip: its state's colours and glyph, and
 *  for a warning or an error the state said to a screen reader. */
@Composable
fun AddonStatus(status: Status, modifier: Modifier = Modifier) {
    val (border, fill, text) = stateColors(status.state)
    Row(
        modifier = modifier
            .heightIn(min = 20.dp)
            .border(1.dp, border, RectangleShape)
            .background(fill)
            .padding(horizontal = 8.dp, vertical = 2.dp)
            .clearAndSetSemantics { contentDescription = statusSaid(status) },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Canvas(modifier = Modifier.size(12.dp)) { stateGlyph(status.state, text) }
        Text(status.text, color = text, fontSize = 12.sp, fontFamily = ChinoMonoFamily, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * A picture, two wide and three high: the sealed address on the server's
 * [origin], else the stand-in for a title without artwork, as for one that
 * doesn't load. It says nothing to a screen reader: the title beside it
 * names the thing.
 */
@Composable
fun AddonPicture(picture: String, title: String, origin: String?, modifier: Modifier = Modifier) {
    if (picture.isEmpty() || origin == null) {
        ArtworkPlaceholder(title = title, modifier = modifier)
        return
    }
    // Through a loader of its own that keeps nothing on disk (AddonPictures).
    val context = LocalContext.current
    val given = LocalAddonPictures.current
    val loader = remember(context, given) { given ?: AddonPictures.loader(context) }
    val request = remember(context, origin, picture) { AddonPictures.request(context, origin + picture) }
    SubcomposeAsyncImage(
        model = request,
        imageLoader = loader,
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = modifier,
        error = { ArtworkPlaceholder(title = title, modifier = Modifier.fillMaxSize()) },
    )
}

/** What a screen reader hears of a card: its title, then its line and its
 *  badge - named by its title and described by the rest. */
fun cardSaid(card: Card): String = listOf(card.title, card.line, card.badge?.text.orEmpty()).filter { it.isNotEmpty() }.joinToString(", ")

/**
 * A card: chino's own, at the size of the library's posters - the picture,
 * the title on one line and the line under it, in the faces a library card
 * has - with the badge on a line of its own. No status marks and no menu. It
 * takes the focus as every card of a row does, so the row is moved through
 * card by card; OK opens what it leads to, where it leads anywhere. A card
 * that leads nowhere takes the focus and offers nothing to press: OK does
 * nothing, and a screen reader is offered nothing to activate.
 *
 * The cards of one content are one size (19.C20): a card keeps its line's
 * place where it has none, and a badge's where [places] says another card of
 * its content has one.
 */
@Composable
fun AddonCard(
    card: Card,
    origin: String?,
    onOpen: OnOpen?,
    modifier: Modifier = Modifier,
    focus: ItemFocus = rememberItemFocus(),
    width: Dp = AddonCardWidth,
    places: CardPlaces = OWN_PLACES,
    place: CardPlace = CardPlace.Row,
) {
    val open = card.open
    // Said as one: the card's own semantics - its focus, OK - keep, and what
    // it holds is said by the description alone.
    val said = modifier.width(width).semantics { contentDescription = cardSaid(card) }
    if (open != null && onOpen != null) {
        ChinoCard(onClick = { onOpen(open) }, modifier = said, focus = focus) { AddonCardFace(card, origin, focus, places, place) }
    } else {
        Column(modifier = said.focusStyle(focus, FocusKind.Card).focusable()) { AddonCardFace(card, origin, focus, places, place) }
    }
}

/** What a card shows: its picture, its title, its line and its badge, or
 *  their places. */
@Composable
private fun AddonCardFace(card: Card, origin: String?, focus: ItemFocus, places: CardPlaces, place: CardPlace) {
    val face = cardFace(card, places)
    // The words of the library's card of its place (19.C20).
    val words = cardWords(place)
    Column(modifier = Modifier.background(ChinoSurface).clearAndSetSemantics { }) {
        AddonPicture(card.picture, card.title, origin, Modifier.fillMaxWidth().aspectRatio(2f / 3f))
        Column(
            modifier = Modifier.fillMaxWidth().padding(words.padding),
            verticalArrangement = Arrangement.spacedBy(words.gap),
        ) {
            Text(
                text = card.title,
                style = words.title,
                color = ChinoFocus.title(ChinoText, focus.focused),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (face.line.isNotEmpty()) {
                Text(
                    text = face.line,
                    style = words.line,
                    color = ChinoFocus.text(ChinoMuted, focus.focused),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            } else {
                // The line's room kept, as a library card keeps it: the
                // cards of a row stand the same height.
                EmptyMetaLine(words.line)
            }
            when (face.badge) {
                BadgePlace.Shown -> AddonBadge(card.badge!!, Modifier.padding(top = 6.dp))
                // A badge's place, as high as one, and nothing in it.
                BadgePlace.Kept -> AddonBadge(Badge("", Tone.Neutral), Modifier.padding(top = 6.dp).alpha(0f))
                BadgePlace.None -> Unit
            }
        }
    }
}

/**
 * One line of cards, scrolling sideways, as the library's shelves hold
 * them: up to 20, a card's room apart, with the room the focus style needs
 * round them ([shelfRoom]). [first] goes on the first card, where the focus
 * starts. The cards are [cardWidth] wide, [gap] apart: in search, the
 * library's posters' width and room. The line runs [runOn] past its place
 * to the screen's edge, as the library's rows do ([runToScreenEnd]).
 *
 * On the page's [lastRow] DOWN stays where it is, never sideways onto a
 * taller card beside it. With [back], a card that opens something is the
 * one the focus comes back to, by its place in the line under [backKey]:
 * once the line shows again - it is drawn only once its content is answered
 * - it is scrolled to that card, which takes the focus.
 *
 * Every card keeps the [places] of its content: the line's own cards' where
 * they are left out. Its words are the library card's of its [place].
 */
@Composable
fun AddonCardLine(
    items: List<Card>,
    origin: String?,
    onOpen: OnOpen?,
    modifier: Modifier = Modifier,
    first: FocusRequester? = null,
    end: Dp = 0.dp,
    cardWidth: Dp = AddonCardWidth,
    gap: Dp = ChinoFocus.Room,
    lastRow: Boolean = false,
    back: ReturnFocus? = null,
    backKey: String = "",
    runOn: Dp = 0.dp,
    places: CardPlaces? = null,
    place: CardPlace = CardPlace.Row,
) {
    val kept = places ?: cardPlaces(listOf(items))
    val line = rememberLazyListState()
    // The card the focus comes back to, where it is one of this line's.
    val returningTo = back?.openedBy
        ?.takeIf { it.startsWith("$backKey/") }
        ?.removePrefix("$backKey/")
        ?.toIntOrNull()
        ?.takeIf { it in items.indices }
    if (back != null && returningTo != null) {
        LaunchedEffect(returningTo) {
            line.scrollToItem(returningTo)
            back.restore()
        }
    }
    LazyRow(
        state = line,
        modifier = modifier
            .then(if (runOn > 0.dp) Modifier.runToScreenEnd(runOn) else Modifier)
            .shelfRoom()
            .fillMaxWidth(),
        contentPadding = shelfPadding(end = end + runOn, top = 12.dp, bottom = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(gap),
    ) {
        itemsIndexed(items) { i, card ->
            val key = "$backKey/$i"
            val opens: OnOpen? = if (back == null) onOpen else onOpen?.let { go -> { open -> back.opens(key); go(open) } }
            AddonCard(
                card,
                origin,
                opens,
                modifier = Modifier
                    .then(if (i == 0 && first != null) Modifier.focusRequester(first) else Modifier)
                    .then(
                        if (back != null) {
                            Modifier.focusRequester(back.requester(key)).onFocusChanged { if (it.isFocused) back.sawFocus(key) }
                        } else {
                            Modifier
                        },
                    )
                    .then(if (lastRow) Modifier.focusProperties { down = FocusRequester.Cancel } else Modifier),
                width = cardWidth,
                places = kept,
                place = place,
            )
        }
    }
}

// ─── a progress (19.C21) ─────────────────────────────────────────────────────

/** The test tag of the small loader of a progress whose share isn't known. */
internal const val PROGRESS_LOADER_TAG = "addon-progress-loader"

/** The bar's colour by its state: on its way blue, waiting grey, failed red. */
internal fun progressColor(state: ProgressState): Color = when (state) {
    ProgressState.Active -> ChinoAccent
    ProgressState.Waiting -> ChinoMuted
    ProgressState.Failed -> ChinoError
}

/** The design system's small loader: a ring of which a part goes round. */
@Composable
private fun SmallLoader(track: Color, modifier: Modifier = Modifier) {
    val infinite = rememberInfiniteTransition(label = "progress-loader")
    val rotation by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(durationMillis = 900, easing = LinearEasing)),
        label = "progress-loader-rotation",
    )
    Canvas(modifier = modifier.size(12.dp).testTag(PROGRESS_LOADER_TAG)) {
        val stroke = Stroke(width = 1.5.dp.toPx())
        drawArc(track, startAngle = 0f, sweepAngle = 360f, useCenter = false, style = stroke)
        drawArc(ChinoAccent, startAngle = rotation, sweepAngle = 100f, useCenter = false, style = stroke)
    }
}

/**
 * A progress (19.C21): the design system's progress bar - a square track, the
 * part done at the share in its state's colour - and under it the value line
 * the app writes, in the mono face. Where the share isn't known there is no
 * bar: the small loader before the value line while it is on its way, the
 * value line alone while it waits or failed. Then its facts, each a label and
 * a value of its own. A progress that draws nothing leaves out its facts too.
 * It takes no focus and says nothing of its own: its row or its page says it
 * ([spokenValue]).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AddonProgress(progress: Progress, ago: Ago, modifier: Modifier = Modifier, focused: Boolean = false) {
    if (!drawsSomething(progress)) return
    val line = valueLine(progress)
    val facts = progressFacts(progress, ago)
    // A focused row's surface is the track's own colour: darker there.
    val track = if (focused) ChinoBg else ChinoBorderHi
    Column(modifier = modifier.fillMaxWidth().clearAndSetSemantics { }, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        progress.share?.let { share ->
            Box(modifier = Modifier.fillMaxWidth().height(4.dp).background(track)) {
                Box(Modifier.fillMaxWidth((share / 100.0).toFloat()).height(4.dp).background(progressColor(progress.state)))
            }
        }
        val loader = showsLoader(progress)
        if (line.isNotEmpty() || loader) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Top) {
                if (loader) SmallLoader(track, Modifier.padding(top = 2.dp))
                if (line.isNotEmpty()) {
                    Text(line, color = ChinoFocus.text(ChinoText, focused), fontSize = 13.sp, fontFamily = ChinoMonoFamily)
                }
            }
        }
        if (facts.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                facts.forEach { AddonFact(it, focused = focused) }
            }
        }
    }
}

/** A fact of a row or a progress: its label, quieter, then its value. It
 *  takes no focus; its row or its page says it as a name and a value. */
@Composable
fun AddonFact(fact: ProgressFact, modifier: Modifier = Modifier, focused: Boolean = false) {
    Row(modifier = modifier, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(fact.label, color = ChinoFocus.text(ChinoDim, focused), fontSize = 13.sp, fontFamily = ChinoMonoFamily, maxLines = 1)
        Text(fact.value, color = ChinoFocus.text(ChinoText, focused), fontSize = 13.sp, fontFamily = ChinoMonoFamily, maxLines = 1)
    }
}

// ─── the states of a page (19.12) ────────────────────────────────────────────

/** The design system's empty-state illustration, of the nothing-yet kind or
 *  of the error kind, drawn in its 160 by 120 units. */
@Composable
private fun Illustration(error: Boolean) {
    // 320 × 240 on a 1920 × 1080 screen (figure 19.23).
    Canvas(modifier = Modifier.width(tvDp(160f)).height(tvDp(120f)).testTag(STATE_PICTURE_TAG)) {
        val u = size.width / 160f
        val frame = ChinoBorderControl
        val soft = ChinoBorderHi
        val accent = if (error) ChinoError else ChinoAccent
        val w = 1.5f * u
        fun rect(x: Float, y: Float, rw: Float, rh: Float, c: Color) =
            drawRect(c, Offset(x * u, y * u), Size(rw * u, rh * u), style = Stroke(width = w))
        fun line(x1: Float, y1: Float, x2: Float, y2: Float, c: Color) =
            drawLine(c, Offset(x1 * u, y1 * u), Offset(x2 * u, y2 * u), strokeWidth = w, cap = StrokeCap.Square)
        rect(24.75f, 18.75f, 110.5f, 82.5f, frame)
        line(24.75f, 30.75f, 135.25f, 30.75f, frame)
        line(31f, 24.75f, 35f, 24.75f, soft)
        line(39f, 24.75f, 43f, 24.75f, soft)
        line(47f, 24.75f, 51f, 24.75f, soft)
        if (error) {
            line(36f, 66f, 64f, 66f, frame)
            line(96f, 66f, 124f, 66f, frame)
            rect(64.75f, 60.75f, 10.5f, 10.5f, accent)
            rect(84.75f, 60.75f, 10.5f, 10.5f, accent)
            line(77f, 50f, 80f, 56f, soft)
            line(83f, 50f, 80f, 56f, soft)
        } else {
            line(42f, 52f, 52f, 60f, accent)
            line(52f, 60f, 42f, 68f, accent)
            line(58f, 68.25f, 72f, 68.25f, soft)
        }
    }
}

@Composable
private fun StateBlock(error: Boolean, title: String, modifier: Modifier, content: @Composable () -> Unit = {}) {
    Column(
        modifier = modifier.fillMaxWidth().padding(vertical = 48.dp, horizontal = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Illustration(error)
        Spacer(Modifier.height(16.dp))
        // 32 px on a 1920 × 1080 screen, as figure 19.23 has it.
        Text(
            text = title,
            color = ChinoFg,
            style = MaterialTheme.typography.titleMedium,
            fontSize = tvSp(16f),
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() },
        )
        content()
    }
}

/** The design system's empty state of the nothing-yet kind, [title] alone
 *  under its picture, with nothing under it unless [content] is given. */
@Composable
fun EmptyState(title: String, modifier: Modifier = Modifier, content: @Composable () -> Unit = {}) {
    StateBlock(error = false, title = title, modifier = modifier, content = content)
}

/** A list with nothing in it, or a page all of whose rows are left out:
 *  "nothing here yet", and the addon's sentence where it declares one. */
@Composable
fun AddonEmpty(sentence: String, modifier: Modifier = Modifier) {
    StateBlock(error = false, title = NOTHING_HERE_YET, modifier = modifier) {
        if (sentence.isNotEmpty()) {
            Text(
                sentence,
                color = ChinoMuted,
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
                modifier = Modifier.widthIn(max = 480.dp).padding(top = 8.dp),
            )
        }
    }
}

/**
 * A page that couldn't load: "couldn't load this page", why - the app's own
 * sentence where nothing answered ([status] null), else that the addon
 * didn't - and "try again", which asks the server again and has the focus
 * where [focusFirst]: on a screen whose focus [held] keeps, only where the
 * person hasn't moved it.
 */
@Composable
fun AddonFailed(
    status: Int?,
    addonTitle: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    focusFirst: Boolean = true,
    held: HeldFocus? = null,
) {
    AddonFailedSaying(failedReason(status, addonTitle, noAnswer = stringResource(R.string.load_error_body)), onRetry, modifier, focusFirst, held)
}

/** A page that couldn't load, saying [reason]: "couldn't load this page",
 *  why, and "try again" ([onRetry]), which has the focus where [focusFirst] -
 *  on a screen whose focus [held] keeps, where the person hasn't moved it
 *  since the screen opened; else it stays where they moved it, and "try
 *  again" is reached as any other button. */
@Composable
fun AddonFailedSaying(
    reason: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    focusFirst: Boolean = true,
    held: HeldFocus? = null,
) {
    val retry = remember { FocusRequester() }
    if (focusFirst) {
        LaunchedEffect(Unit) { if (held != null) held.give(retry) else runCatching { retry.requestFocus() } }
    }
    StateBlock(error = true, title = COULDNT_LOAD_PAGE, modifier = modifier) {
        Text(
            reason,
            color = ChinoMuted,
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = 480.dp).padding(top = 8.dp),
        )
        Spacer(Modifier.height(20.dp))
        // The press said here too: a screen reader presses without a key.
        val again = {
            RenewalPauses.personPressed()
            onRetry()
        }
        ChinoButton(onClick = again, modifier = Modifier.focusRequester(retry)) {
            Text(TRY_AGAIN)
        }
    }
}

/** A grey block of what loads. */
@Composable
private fun Block(modifier: Modifier) {
    Box(modifier = modifier.background(ChinoSurfaceHi))
}

@Composable
private fun BlockCards() {
    // As many as the line has room for, the last cut at its edge, as a
    // shelf's cards are: none squeezed.
    Row(
        horizontalArrangement = Arrangement.spacedBy(ChinoFocus.Room),
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState(), enabled = false).padding(vertical = 12.dp),
    ) {
        repeat(6) {
            Column(modifier = Modifier.width(AddonCardWidth)) {
                Block(Modifier.fillMaxWidth().aspectRatio(2f / 3f))
                Block(Modifier.padding(top = 12.dp).height(16.dp).fillMaxWidth(0.75f))
                Block(Modifier.padding(top = 8.dp).height(12.dp).fillMaxWidth(0.33f))
            }
        }
    }
}

/** What loads, for the blocks' shape. */
enum class BlocksOf { Rows, List, Detail }

/**
 * A page loading, after its first 0.4 seconds: grey blocks in the shape of
 * what loads - rows of cards, a list's rows, or a page for one thing - as the
 * design system's loading and progress has it. A screen reader hears
 * "Loading". It takes no focus.
 */
@Composable
fun AddonBlocks(of: BlocksOf, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clearAndSetSemantics {
                contentDescription = LOADING_NAME
                liveRegion = LiveRegionMode.Polite
            },
    ) {
        when (of) {
            BlocksOf.Rows -> repeat(2) {
                Column(modifier = Modifier.padding(bottom = 32.dp)) {
                    Block(Modifier.height(24.dp).width(224.dp))
                    Spacer(Modifier.height(16.dp))
                    BlockCards()
                }
            }
            BlocksOf.List -> repeat(4) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp).background(ChinoSurface).padding(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Block(Modifier.width(AddonRowPictureWidth).height(AddonRowPictureHeight))
                    Column(modifier = Modifier.padding(top = 4.dp)) {
                        Block(Modifier.height(18.dp).width(224.dp))
                        Block(Modifier.padding(top = 8.dp).height(14.dp).width(72.dp))
                        Block(Modifier.padding(top = 8.dp).height(14.dp).width(280.dp))
                    }
                }
            }
            BlocksOf.Detail -> {
                Row(horizontalArrangement = Arrangement.spacedBy(24.dp), verticalAlignment = Alignment.Top) {
                    Block(Modifier.width(AddonPosterWidth).aspectRatio(2f / 3f))
                    Column(modifier = Modifier.weight(1f)) {
                        Block(Modifier.height(40.dp).fillMaxWidth(0.5f))
                        Block(Modifier.padding(top = 16.dp).height(16.dp).fillMaxWidth(0.4f))
                        Block(Modifier.padding(top = 16.dp).height(16.dp).fillMaxWidth(0.9f))
                        Block(Modifier.padding(top = 8.dp).height(16.dp).fillMaxWidth(0.7f))
                        Block(Modifier.padding(top = 20.dp).height(40.dp).width(160.dp))
                    }
                }
                Spacer(Modifier.height(40.dp))
                Block(Modifier.height(24.dp).width(224.dp))
                Spacer(Modifier.height(16.dp))
                BlockCards()
            }
        }
    }
}
