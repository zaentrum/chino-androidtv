package cloud.nalet.chino.tv.ui.theme

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.ProvideTextStyle
import kotlinx.coroutines.launch

/*
 * The one focus style of the TV app: the design system's tv focus (10-foot),
 * https://nalet.github.io/design-system/patterns/tv-focus/. Every focusable
 * item takes it from here, a row, a card, a button or a chip, and no screen
 * has a focus style of its own: no screen passes a focused colour, border or
 * scale. When an item gets focus, four things change together:
 *
 * - a ring in the focus colour, 3 dp wide - it does most of the work, at
 *   least 3:1 against everything around it;
 * - the focused surface behind rows, plain buttons and chips;
 * - a little growth: 5 % for cards, buttons and chips, 2 % for rows;
 * - brighter text: the title in the brightest text colour, the text under
 *   it one step brighter ([ChinoFocus.title], [ChinoFocus.text]).
 *
 * Rows draw the ring inside their edge; cards, buttons and chips outside,
 * with a 2 dp gap where the background shows, so the ring has the dark
 * background on both sides on any poster or fill. The ring means focus only:
 * where a screen was opened from is a bar along an item's left edge in the
 * accent ([ChinoFocus.CameFrom]). The ring and the growth settle in 150 ms,
 * easing out; with the system's animations off they appear at once (Compose
 * scales its animations by the system's animator duration scale).
 *
 * Its colours are the tokens in Color.kt; the values here change in one place
 * when the design system's do. FocusContrastTest computes every pair from
 * them; the screenshot tests show each kind at rest and focused.
 */

/**
 * A length in the TV's own dp, the design system's unit: 1/960 of the
 * screen's width, so 2 px on a 1920 × 1080 screen. This app lays out at
 * [UI_SCALE] of that (ChinoTvTheme): the design system's 3 dp ring is 4 of
 * this app's dp.
 */
fun tvDp(value: Float): Dp = (value / UI_SCALE).dp

/** A text size in the TV's own sp, as [tvDp]: 2 px on a 1920 × 1080 screen. */
fun tvSp(value: Float): TextUnit = (value / UI_SCALE).sp

/** How the focus style sits on an item, by how it sits on the screen. */
enum class FocusKind(
    /** How much a focused item grows. */
    val growth: Float,
    /** The ring outside the item, with a gap; else inside its edge. */
    val ringOutside: Boolean,
    /** A plain item gets the focused surface; a card shows its artwork unchanged. */
    val lightsUp: Boolean,
) {
    /** An episode, a setting, a menu entry, a field: the ring inside the
     *  edge, no gap, the focused surface, 2 % growth. */
    Row(growth = 1.02f, ringOutside = false, lightsUp = true),

    /** A poster, a still, a person: the ring outside with a gap, the artwork
     *  unchanged, 5 % growth. */
    Card(growth = 1.05f, ringOutside = true, lightsUp = false),

    /** A button or a chip, an icon button, a toggle and a nav item among them:
     *  the ring outside with a gap, 5 % growth; a plain one gets the focused
     *  surface, a filled one keeps its fill. */
    Control(growth = 1.05f, ringOutside = true, lightsUp = true),
}

/** The focus style's values, in one place. */
object ChinoFocus {
    /** The ring, around every focused item. */
    val Ring: Color = ChinoFocusRing
    val RingWidth: Dp = tvDp(3f)

    /** Between a card, button or chip and its ring, where the background shows. */
    val RingGap: Dp = tvDp(2f)

    /** Behind a focused row, plain button or chip. It helps; it never shows
     *  focus on its own. */
    val Surface: Color = ChinoSurfaceFocus

    /** "Where you came from" - the episode a detail page opened on: a bar
     *  along the item's left edge in the accent, never a ring. */
    val CameFrom: Color = ChinoAccent
    val CameFromWidth: Dp = tvDp(4f)

    /** At least this much room between two cards, and between a list and the
     *  screen's edges, so a focused card never touches its neighbours and a
     *  growing row is never cut off. */
    val Room: Dp = tvDp(12f)

    /** The widest button or chip [ControlGap] makes room for. */
    private val WidestControl: Dp = tvDp(200f)

    /** Between two buttons or chips side by side: [Room] past a focused
     *  one's grown ring - its growth, at most a 200 dp wide control's, and
     *  the ring outside its gap - so a focused control comes no nearer its
     *  neighbour than two cards come to each other. */
    val ControlGap: Dp = Room +
        WidestControl * ((FocusKind.Control.growth - 1f) / 2f) +
        (RingGap + RingWidth) * FocusKind.Control.growth

    /** The ring and the growth settle in this long, easing out (CSS ease-out). */
    const val SettleMillis: Int = 150
    val SettleEasing: Easing = CubicBezierEasing(0f, 0f, 0.58f, 1f)

    /** The focused item's title: the brightest text colour; a colour that is
     *  brighter already stays. */
    fun title(rest: Color, focused: Boolean): Color =
        if (focused && rest.luminance() < ChinoFg.luminance()) ChinoFg else rest

    /** Text under a focused item's title, one step brighter: fg-muted becomes
     *  fg-2 and fg-dim becomes fg-muted (fg-dim never sits on the focused
     *  surface). The error's red, which does not read on the focused surface
     *  (3.88:1), becomes fg; an icon beside it keeps the red, which is enough
     *  for an icon. Other colours stay. */
    fun text(rest: Color, focused: Boolean): Color = when {
        !focused -> rest
        rest == ChinoMuted -> ChinoText
        rest == ChinoDim -> ChinoMuted
        rest == ChinoError -> ChinoFg
        else -> rest
    }

    /** A plain button's colours at rest, on every screen: surface-2, its
     *  label fg-2 - never the platform's defaults. */
    val PlainContainer: Color = ChinoSurfaceHi
    val PlainContent: Color = ChinoText
}

/** Whether an item has the focus: what its focus style and its text follow. */
@Stable
class ItemFocus(
    /** Drawn focused from the first frame, before the focus a screen asks for
     *  lands: the first item of a picker, so its ring does not flicker in.
     *  Until real focus has come, a report of none does not clear it. */
    preFocused: Boolean = false,
) {
    var focused: Boolean by mutableStateOf(preFocused)
        private set
    private var settled = !preFocused

    internal fun report(isFocused: Boolean) {
        if (isFocused) {
            focused = true
            settled = true
        } else if (settled) {
            focused = false
        }
    }
}

@Composable
fun rememberItemFocus(preFocused: Boolean = false): ItemFocus = remember { ItemFocus(preFocused) }

/** The item with the focus style that had the focus last: where the focus
 *  goes back to where what it went on to is gone (the button for what plays
 *  elsewhere). */
class FocusMemory {
    var last: FocusRequester? = null
}

/** Null where nothing is remembered. */
val LocalFocusMemory = staticCompositionLocalOf<FocusMemory?> { null }

/** Room a scrolling list keeps clear above and below its focused item, as it
 *  scrolls it into view: where the list fades out at its edges
 *  ([ChoiceMenu]), the focused row stays out of the fade. */
val LocalFocusScrollMargin = staticCompositionLocalOf { 0.dp }

/**
 * The focus style on an item. Put it before the item's focus target
 * (clickable, focusable, a tv-material component's own), so it follows that
 * target's focus, and after the item's size.
 *
 * [surface] is the item's own fill at rest, painted here; leave it null where
 * the item paints its own (a tv-material button or card does). A [filled]
 * control keeps its fill on focus; a plain one, and every row, gets the
 * focused surface. [cameFrom] draws the "where you came from" bar.
 * [ringGap] paints a gap of that colour beside the ring on the item's side:
 * for a ring outside, between the item and the ring; for a ring inside the
 * edge, just inside the ring - so a ring drawn inside a filled part (the
 * parts of add to list, blue in the Watchlist) has the dark colour on both
 * sides and stands out on the fill.
 *
 * Inside a [LocalFocusAlong], a focused item also asks for what it shows
 * along with itself - a page's top, a setting's text - the scroll taking
 * the larger where both fit, the item alone where they do not.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Modifier.focusStyle(
    focus: ItemFocus,
    kind: FocusKind,
    surface: Color? = null,
    filled: Boolean = false,
    cameFrom: Boolean = false,
    ringGap: Color? = null,
): Modifier {
    val progress by animateFloatAsState(
        targetValue = if (focus.focused) 1f else 0f,
        animationSpec = tween(durationMillis = ChinoFocus.SettleMillis, easing = ChinoFocus.SettleEasing),
        label = "focus",
    )
    val density = LocalDensity.current
    val ringPx = with(density) { ChinoFocus.RingWidth.toPx() }
    val gapPx = with(density) { ChinoFocus.RingGap.toPx() }
    val barPx = with(density) { ChinoFocus.CameFromWidth.toPx() }
    val marginPx = with(density) { LocalFocusScrollMargin.current.toPx() }
    val bringIntoView = remember { BringIntoViewRequester() }
    val scope = rememberCoroutineScope()
    var measured by remember { mutableStateOf(IntSize.Zero) }
    val along = LocalFocusAlong.current
    val memory = LocalFocusMemory.current
    val self = remember { FocusRequester() }
    val placed = remember { Placed() }
    val fill = surface?.let { if (focus.focused && kind.lightsUp && !filled) ChinoFocus.Surface else it }
    // The grown item and its ring, not only the item: a scrolling list
    // would stop with the ring past its edge.
    fun clearOf(size: IntSize): Rect {
        val room = focusRoom(size, kind, ringPx, gapPx)
        return Rect(room.left, room.top - marginPx, room.right, room.bottom + marginPx)
    }
    // With it, as wide as it, what it shows along - a page's top, a
    // setting's text: a second request, which holds the first, so the
    // scroll shows it where both fit and the item alone where they do not.
    fun showAlong(clear: Rect) {
        val item = placed.at?.takeIf { it.isAttached } ?: return
        val span = along?.span(item) ?: return
        val wide = Rect(clear.left, minOf(clear.top, span.top), clear.right, maxOf(clear.bottom, span.bottom))
        if (wide != clear) scope.launch { bringIntoView.bringIntoView(wide) }
    }
    // Scroll the grown item and its ring into view, and what it shows along.
    fun showRoom(size: IntSize) {
        val clear = clearOf(size)
        scope.launch { bringIntoView.bringIntoView(clear) }
        showAlong(clear)
    }
    return this
        .onPlaced { placed.at = it }
        .bringIntoViewRequester(bringIntoView)
        .onSizeChanged {
            measured = it
            // A focused item that grows - a card's hint line under its title
            // - keeps all of itself in view.
            if (focus.focused) showRoom(it)
        }
        .focusRequester(self)
        .onFocusChanged { state ->
            focus.report(state.isFocused)
            if (state.isFocused) {
                memory?.last = self
                showRoom(measured)
            }
        }
        // UP from a page's first control shows the page's top, wherever the
        // focus goes: past the page's head there is nothing to scroll to.
        .then(
            if (along?.onUp == true) {
                Modifier.onPreviewKeyEvent { e ->
                    if (e.type == KeyEventType.KeyDown && e.key == Key.DirectionUp && focus.focused) showAlong(clearOf(measured))
                    false
                }
            } else {
                Modifier
            },
        )
        // A focused item draws over its neighbours, its ring included.
        .zIndex(if (focus.focused || progress > 0f) 1f else 0f)
        .graphicsLayer {
            val grown = 1f + (kind.growth - 1f) * progress
            scaleX = grown
            scaleY = grown
        }
        .drawWithContent {
            if (fill != null && fill.alpha > 0f) drawRect(fill)
            drawContent()
            // Lengths on the screen, whatever the growth.
            val grown = 1f + (kind.growth - 1f) * progress
            if (cameFrom) {
                // Inside the ring while the item has focus.
                val inset = if (kind.ringOutside) 0f else ringPx * progress / grown
                drawRect(
                    color = ChinoFocus.CameFrom,
                    topLeft = Offset(inset, 0f),
                    size = Size(barPx / grown, size.height),
                )
            }
            if (progress > 0f && ringGap != null) {
                val gap = gapPx / grown
                // Where the gap's middle runs: outside the edge, or inside
                // the ring that lies inside it.
                val at = if (kind.ringOutside) -gap / 2f else ringPx / grown + gap / 2f
                drawRect(
                    color = ringGap,
                    alpha = progress,
                    topLeft = Offset(at, at),
                    size = Size(size.width - 2f * at, size.height - 2f * at),
                    style = Stroke(width = gap),
                )
            }
            if (progress > 0f) drawFocusRing(kind.ringOutside, ringPx / grown, gapPx / grown, progress)
        }
}

/** Where an item is, for what it shows along with itself. */
private class Placed {
    var at: LayoutCoordinates? = null
}

/** The ring: its stroke inside the edge, or outside it past [gap]. */
private fun DrawScope.drawFocusRing(outside: Boolean, ring: Float, gap: Float, alpha: Float) {
    val half = ring / 2f
    // Where the stroke's middle runs, past the edge (inside when negative).
    val out = if (outside) gap + half else -half
    drawRect(
        color = ChinoFocus.Ring,
        alpha = alpha,
        topLeft = Offset(-out, -out),
        size = Size(size.width + 2f * out, size.height + 2f * out),
        style = Stroke(width = ring),
    )
}

/** The item grown, with its ring: what a focused item needs to see of itself. */
private fun focusRoom(size: IntSize, kind: FocusKind, ring: Float, gap: Float): Rect {
    val growX = size.width * (kind.growth - 1f) / 2f
    val growY = size.height * (kind.growth - 1f) / 2f
    val ringOut = if (kind.ringOutside) (gap + ring) * kind.growth else 0f
    return Rect(
        left = -growX - ringOut,
        top = -growY - ringOut,
        right = size.width + growX + ringOut,
        bottom = size.height + growY + ringOut,
    )
}

/**
 * Room for the focus style at a horizontal shelf's ends: the shelf reaches
 * [ChinoFocus.Room] past its parent on both sides, so a focused first or last
 * card's growth and ring are not cut off by the shelf's edge, while its cards
 * stay where they were. Give the shelf [shelfPadding] as its content padding.
 */
fun Modifier.shelfRoom(): Modifier = layout { measurable, constraints ->
    if (!constraints.hasBoundedWidth) {
        val placeable = measurable.measure(constraints)
        return@layout layout(placeable.width, placeable.height) { placeable.place(0, 0) }
    }
    val room = ChinoFocus.Room.roundToPx()
    val placeable = measurable.measure(
        constraints.copy(
            minWidth = constraints.minWidth + 2 * room,
            maxWidth = constraints.maxWidth + 2 * room,
        ),
    )
    val width = (placeable.width - 2 * room).coerceIn(constraints.minWidth, constraints.maxWidth)
    layout(width, placeable.height) { placeable.place(-room, 0) }
}

/** A shelf's content padding with [Modifier.shelfRoom]: its cards where they
 *  were without it, [end] past the last one. */
fun shelfPadding(end: Dp = 0.dp, top: Dp = 0.dp, bottom: Dp = 0.dp): PaddingValues =
    PaddingValues(start = ChinoFocus.Room, end = ChinoFocus.Room + end, top = top, bottom = bottom)

/**
 * A tv-material button in the focus style. A plain one (the default) gets the
 * focused surface and its label the brightest text colour on focus; a
 * [filled] one keeps its fill and its label. [container] and [content] are
 * its colours at rest; on focus the style takes over, so a screen passes no
 * focused colour.
 */
@Composable
fun ChinoButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    container: Color = ChinoFocus.PlainContainer,
    content: Color = ChinoFocus.PlainContent,
    filled: Boolean = false,
    enabled: Boolean = true,
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
    focus: ItemFocus = rememberItemFocus(),
    /** The colour beside its ring ([focusStyle]'s ringGap). */
    ringGap: Color? = null,
    /** How the focus style sits on it: a button's, or a row's for a part of
     *  a control in two parts, its ring inside its edge. */
    kind: FocusKind = FocusKind.Control,
    body: @Composable RowScope.() -> Unit,
) {
    Button(
        onClick = onClick,
        modifier = modifier
            .focusStyle(focus, kind, ringGap = ringGap)
            // One layer whatever the state: a layer added and taken away
            // as the button turns pressable left a device drawing it
            // without its ring.
            .graphicsLayer { alpha = if (filled && !enabled) DISABLED_ALPHA else 1f },
        enabled = enabled,
        // The growth and the ring are the focus style's.
        scale = ButtonDefaults.scale(scale = 1f, focusedScale = 1f, pressedScale = 1f),
        border = ButtonDefaults.border(),
        glow = ButtonDefaults.glow(),
        shape = ButtonDefaults.shape(shape = RectangleShape),
        colors = ButtonDefaults.colors(
            containerColor = container,
            contentColor = content,
            focusedContainerColor = if (filled) container else ChinoFocus.Surface,
            focusedContentColor = if (filled) content else ChinoFocus.title(content.copy(alpha = 1f), focused = true),
        ).let { colors ->
            // A filled button that can't be pressed yet stays itself; the
            // whole button is dimmed below, as the design system dims one.
            if (filled) {
                ButtonDefaults.colors(
                    containerColor = container,
                    contentColor = content,
                    focusedContainerColor = container,
                    focusedContentColor = content,
                    disabledContainerColor = container,
                    disabledContentColor = content,
                )
            } else {
                colors
            }
        },
        contentPadding = contentPadding,
        // Its label in the mono face, as all chrome is (the design system's
        // voice): lowercase, names and codes inside keeping their case.
        content = { ProvideTextStyle(MaterialTheme.typography.labelLarge.copy(fontFamily = ChinoMonoFamily)) { body() } },
    )
}

/** How much of a button that can't be pressed shows: the design system's
 *  disabled button, at 45 % opacity. */
const val DISABLED_ALPHA = 0.45f

/**
 * The design system's quiet button, for an action beside the content rather
 * than the page's own: no fill and no border at rest, its label in fg-2; on
 * focus the focused surface, the brightest label, and the focus style's ring
 * and growth as every button.
 */
@Composable
fun ChinoQuietButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    focus: ItemFocus = rememberItemFocus(),
    body: @Composable RowScope.() -> Unit,
) {
    ChinoButton(
        onClick = onClick,
        modifier = modifier,
        container = Color.Transparent,
        content = ChinoText,
        enabled = enabled,
        focus = focus,
        body = body,
    )
}

/**
 * The design system's danger button, for what deletes something or can't be
 * undone: an amber outline and an amber label at rest; on focus filled amber
 * with a dark label, and the focus style's ring and growth as every button.
 */
@Composable
fun ChinoDangerButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    focus: ItemFocus = rememberItemFocus(),
    body: @Composable RowScope.() -> Unit,
) {
    val outline = Border(BorderStroke(1.dp, ChinoSignalAmber), shape = RectangleShape)
    Button(
        onClick = onClick,
        modifier = modifier.focusStyle(focus, FocusKind.Control),
        scale = ButtonDefaults.scale(scale = 1f, focusedScale = 1f, pressedScale = 1f),
        border = ButtonDefaults.border(border = outline, focusedBorder = outline, pressedBorder = outline),
        glow = ButtonDefaults.glow(),
        shape = ButtonDefaults.shape(shape = RectangleShape),
        colors = ButtonDefaults.colors(
            containerColor = Color.Transparent,
            contentColor = ChinoSignalAmber,
            focusedContainerColor = ChinoSignalAmber,
            focusedContentColor = ChinoBg,
            pressedContainerColor = ChinoSignalAmber,
            pressedContentColor = ChinoBg,
        ),
        content = { ProvideTextStyle(MaterialTheme.typography.labelLarge.copy(fontFamily = ChinoMonoFamily)) { body() } },
    )
}

/**
 * A tv-material card in the focus style: the ring outside with a gap, 5 %
 * growth, the artwork unchanged. [focus] tells its content when to brighten
 * its text.
 */
@Composable
fun ChinoCard(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    focus: ItemFocus = rememberItemFocus(),
    content: @Composable ColumnScope.() -> Unit,
) {
    Card(
        onClick = onClick,
        modifier = modifier.focusStyle(focus, FocusKind.Card),
        onLongClick = onLongClick,
        shape = CardDefaults.shape(shape = RectangleShape),
        // The growth and the ring are the focus style's; the artwork stays.
        scale = CardDefaults.scale(scale = 1f, focusedScale = 1f, pressedScale = 1f),
        border = CardDefaults.border(border = Border.None, focusedBorder = Border.None, pressedBorder = Border.None),
        glow = CardDefaults.glow(),
        content = content,
    )
}

/**
 * Where the focus goes back to when a screen comes back from what one of its
 * items opened - BACK from a title's page: that item, never the first item
 * on the screen (the rail's Home). Which item it was outlives the screen
 * leaving composition, saved with it; the items carry their requesters
 * ([requester]).
 */
@Stable
class ReturnFocus internal constructor(private val opened: MutableState<String?>) {
    private val items = HashMap<String, FocusRequester>()

    /** The requester of the item [key], to put on the item. */
    fun requester(key: String): FocusRequester = items.getOrPut(key) { FocusRequester() }

    // The item that opened something while the screen still shows: the
    // navigation keeps the screen drawn a while after an open, and the item
    // takes the focus back only when the screen shows again (a new showing,
    // a new ReturnFocus), not before it has left.
    private var leaving: String? = null

    /** The item [key] opens something: the focus comes back to it. */
    fun opens(key: String) {
        leaving = key
        opened.value = key
    }

    /** The focus is to go to the item [key] once it is drawn anew, in this
     *  showing: a card the screen draws again elsewhere ([openedBy]). */
    fun returnsTo(key: String) {
        leaving = null
        opened.value = key
    }

    /** The key of the item that took the focus last ([sawFocus]); null for
     *  none yet. */
    var lastFocused: String? = null
        private set

    /** The item [key] took the focus. */
    fun sawFocus(key: String) {
        lastFocused = key
    }

    /** The item that has the focus now; null where it is on none of these. */
    private var focusedNow: String? = null

    /** What goes on the item [key]: the focus comes back to it where it opened
     *  something, or where something came over the screen while it had it
     *  ([covered]). */
    fun target(key: String): Modifier = Modifier
        .focusRequester(requester(key))
        .onFocusChanged { state ->
            if (state.isFocused) {
                focusedNow = key
                sawFocus(key)
            } else if (focusedNow == key) {
                focusedNow = null
            }
        }

    /** The frame's devices button, which is none of the screen's items. */
    internal var button: FocusRequester? = null

    /** Something comes over the screen that none of its items opened - a
     *  title another device starts here: the focus is to come back to where
     *  it is; [fromButton]: to the frame's button, where it was there or what
     *  opened from there was over the screen. */
    fun covered(fromButton: Boolean = false) {
        focusedNow?.let(::opens) ?: run { if (fromButton) opens(FROM_BUTTON + lastFocused.orEmpty()) }
    }

    /** The screen comes back from what one of its items opened, the focus
     *  not given back to it yet ([restore]). */
    val pending: Boolean get() = opened.value != null

    /** The person moved the focus before it was given back: it stays where
     *  they moved it, and nothing is given back. */
    fun forget() {
        leaving = null
        opened.value = null
    }

    // The screen's held focus: where the person moves it, nothing is given
    // back.
    private var held: HeldFocus? = null

    /** The screen keeps its focus with [held] - on the first result, Play or
     *  the rail while the item isn't drawn again yet: the item takes it back
     *  only from where the screen holds it, and where the person moves it
     *  meanwhile, nothing is given back ([forget]). */
    fun keptBy(held: HeldFocus) {
        if (this.held === held) return
        this.held = held
        held.onMoved = ::forget
    }

    /** The key of the item whose open the screen comes back from, the focus
     *  not given back to it yet; null for none, and while the screen that
     *  opened it still shows. An item drawn only once its content is
     *  answered gives it back itself ([restore]) when it shows. */
    val openedBy: String? get() = opened.value?.takeIf { it != leaving }

    /** Gives the focus back to the item that opened what the screen comes
     *  back from, where it is still there - a few frames for a list to
     *  place it; true when it has it. Where the item is gone its requester
     *  is on nothing, and asking it takes nothing: false, so the screen
     *  gives the focus elsewhere. */
    suspend fun restore(): Boolean {
        var key = opened.value ?: return false
        val held = held
        if (held != null && !held.mayGive()) {
            forget()
            return false
        }
        opened.value = null
        if (key.startsWith(FROM_BUTTON)) {
            // The frame's button where it is still there, else the screen's
            // own item from before it.
            if (button?.let { give(it) } == true) return true
            key = key.removePrefix(FROM_BUTTON)
            if (key.isEmpty()) return false
        }
        return give(items.getOrPut(key) { FocusRequester() })
    }

    private suspend fun give(item: FocusRequester): Boolean {
        val held = held
        if (held != null) return held.put(item, RESTORE_FRAMES)
        repeat(RESTORE_FRAMES) {
            if (runCatching { item.requestFocus(FocusDirection.Enter) }.getOrDefault(false)) return true
            withFrameNanos { }
        }
        return false
    }
}

/** Frames [ReturnFocus.restore] gives an item to be placed. */
private const val RESTORE_FRAMES = 4

/** A saved place that is the frame's button, the screen's last item after it. */
private const val FROM_BUTTON = "frame button:"

/** A screen's [ReturnFocus], saved with the screen. */
@Composable
fun rememberReturnFocus(): ReturnFocus {
    val opened = rememberSaveable { mutableStateOf<String?>(null) }
    val shown = LocalShownReturns.current
    val back = remember(opened) { ReturnFocus(opened).also { it.button = shown?.button } }
    DisposableEffect(shown, back) {
        shown?.add(back)
        onDispose { shown?.remove(back) }
    }
    return back
}

/** The [ReturnFocus]es of the screens that show. */
class ShownReturns {
    private val shown = mutableListOf<ReturnFocus>()

    internal fun add(back: ReturnFocus) {
        shown += back
    }

    internal fun remove(back: ReturnFocus) {
        shown -= back
    }

    /** The frame's devices button, for the screens drawn from now on. */
    internal var button: FocusRequester? = null

    /** Something comes over what shows ([ReturnFocus.covered]). */
    fun covered(fromButton: Boolean = false) = shown.forEach { it.covered(fromButton) }
}

/** Null where nothing comes over a screen by itself. */
val LocalShownReturns = staticCompositionLocalOf<ShownReturns?> { null }

/** Asks [target] for the focus, over the next few frames until it is laid
 *  out - a row's card, a page's first control; true once it has the focus.
 *  A requester on nothing takes nothing, and doesn't throw in the Compose
 *  UI the app runs: false where nothing took it, so the caller gives the
 *  focus elsewhere. */
suspend fun requestSoon(target: FocusRequester, frames: Int = 4): Boolean {
    repeat(frames) {
        if (runCatching { target.requestFocus(FocusDirection.Enter) }.getOrDefault(false)) return true
        withFrameNanos { }
    }
    return false
}

/** Asks for the focus and tells whether the item has it now: false where it
 *  is gone - off its list, its requester left on nothing that can take it -
 *  or cannot take it. */
fun FocusRequester.takesFocus(): Boolean = runCatching {
    requestFocus()
    // Only the item that has the focus can hold it.
    captureFocus().also { if (it) freeFocus() }
}.getOrDefault(false)

/** Gives the focus to the first of [targets] that takes it ([takesFocus]),
 *  each asked over the next [frames] frames until it is laid out; true once
 *  one has it. */
suspend fun focusFirstOf(targets: List<FocusRequester>, frames: Int = 2): Boolean {
    for (target in targets) {
        repeat(frames) {
            if (target.takesFocus()) return true
            withFrameNanos { }
        }
    }
    return false
}

/**
 * A page's controls in reading order, for the remote (Settings): RIGHT goes
 * to the next one - beside it, else the first of the next row - never up the
 * page to whatever lies nearest; LEFT to the one before, the same way back,
 * and from the first to [start] - the rail's item of the page - never to
 * whatever lies nearest to its left; nothing after the last, and DOWN from
 * the last stays on the page rather than leaving it for the rail. Focus
 * coming into the page from the rail lands on the first
 * ([readingOrderGroup]). [requester] gives each its requester: a
 * [ReturnFocus]'s, so BACK finds it. [tracked] goes on each control besides:
 * a [ReturnFocus.target], so the focus comes back after a screen came over it
 * by itself.
 */
class ReadingOrder(
    private val keys: List<String>,
    requester: (String) -> FocusRequester = { FocusRequester() },
    /** Where LEFT from the first control goes: the rail's item of the page. */
    val start: FocusRequester? = null,
    internal val tracked: (String) -> Modifier = { Modifier },
) {
    private val requesters = keys.associateWith(requester)

    operator fun get(key: String): FocusRequester = requesters.getValue(key)

    /** The first control, where the rail's RIGHT lands. */
    val first: FocusRequester? get() = keys.firstOrNull()?.let(requesters::getValue)

    internal fun after(key: String): FocusRequester? = keys.getOrNull(keys.indexOf(key) + 1)?.let(requesters::getValue)

    internal fun before(key: String): FocusRequester? =
        keys.indexOf(key).takeIf { it > 0 }?.let { keys[it - 1] }?.let(requesters::getValue)

    internal fun isLast(key: String): Boolean = keys.lastOrNull() == key
}

/** The control [key] of a row that wraps ([order] its controls in the row's
 *  order): RIGHT to the next and LEFT to the one before, across the wrap too
 *  - from the end of a line to the start of the next, never to whatever lies
 *  nearest; nothing past the last, never back up to the line above; UP and
 *  DOWN as anywhere. Before its focus target. */
@OptIn(ExperimentalComposeUiApi::class)
fun Modifier.inWrappingRow(order: ReadingOrder, key: String): Modifier =
    focusRequester(order[key]).then(order.tracked(key)).focusProperties {
        right = order.after(key) ?: FocusRequester.Cancel
        order.before(key)?.let { left = it }
    }

/** The control [key] of [order]: its requester, its RIGHT to the next, its
 *  LEFT to the one before - from the first to the order's start, the rail -
 *  its DOWN on the page where it is the last. Before its focus target. */
@OptIn(ExperimentalComposeUiApi::class)
fun Modifier.inReadingOrder(order: ReadingOrder, key: String): Modifier =
    focusRequester(order[key]).then(order.tracked(key)).focusProperties {
        right = order.after(key) ?: FocusRequester.Cancel
        left = order.before(key) ?: order.start ?: FocusRequester.Default
        if (order.isLast(key)) down = FocusRequester.Cancel
    }

/** The part of a page [order]'s controls are in: the rail's RIGHT into it
 *  lands on the first, never on the one nearest the rail's item. */
@OptIn(ExperimentalComposeUiApi::class)
fun Modifier.readingOrderGroup(order: ReadingOrder): Modifier =
    focusProperties {
        enter = { direction ->
            if (direction == FocusDirection.Right) order.first ?: FocusRequester.Default else FocusRequester.Default
        }
    }.focusGroup()
