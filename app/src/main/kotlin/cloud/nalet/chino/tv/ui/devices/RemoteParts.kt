package cloud.nalet.chino.tv.ui.devices

import android.view.KeyEvent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import cloud.nalet.chino.tv.R
import cloud.nalet.chino.tv.data.api.Segment
import cloud.nalet.chino.tv.ui.player.PreparingSpinner
import cloud.nalet.chino.tv.ui.player.SeekBarLook
import cloud.nalet.chino.tv.ui.theme.ChinoAccent
import cloud.nalet.chino.tv.ui.theme.ChinoBg
import cloud.nalet.chino.tv.ui.theme.ChinoBorder
import cloud.nalet.chino.tv.ui.theme.ChinoDim
import cloud.nalet.chino.tv.ui.theme.ChinoFg
import cloud.nalet.chino.tv.ui.theme.ChinoFocus
import cloud.nalet.chino.tv.ui.theme.ChinoMonoFamily
import cloud.nalet.chino.tv.ui.theme.ChinoSurface
import cloud.nalet.chino.tv.ui.theme.ChinoText
import cloud.nalet.chino.tv.ui.theme.FocusKind
import cloud.nalet.chino.tv.ui.theme.focusStyle
import cloud.nalet.chino.tv.ui.theme.rememberItemFocus
import cloud.nalet.chino.tv.ui.theme.tvDp
import cloud.nalet.chino.tv.ui.theme.tvSp

internal val OK_KEYS = setOf(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER)

/** OK presses [press] once: a key held down repeats its key-down, and those
 *  press nothing. */
internal fun Modifier.onOk(press: () -> Unit): Modifier = onKeyEvent { e ->
    if (e.nativeKeyEvent.keyCode !in OK_KEYS) return@onKeyEvent false
    if (e.type == KeyEventType.KeyDown && e.nativeKeyEvent.repeatCount == 0) press()
    true
}

/** Left and right on a bar: [step] with -1 or 1, and whether it is a repeat of
 *  a key held down. */
private fun Modifier.onSideways(step: (direction: Int, repeat: Boolean) -> Unit): Modifier = onPreviewKeyEvent { e ->
    val direction = when (e.nativeKeyEvent.keyCode) {
        KeyEvent.KEYCODE_DPAD_LEFT -> -1
        KeyEvent.KEYCODE_DPAD_RIGHT -> 1
        else -> return@onPreviewKeyEvent false
    }
    if (e.type == KeyEventType.KeyDown) step(direction, e.nativeKeyEvent.repeatCount > 0)
    true
}

/**
 * A button of the controls: [name] is what a screen reader calls it. Off, it
 * keeps the focus and does nothing, so that the focus stays where it was;
 * while its ask is not answered, the loader stands where its icon was.
 */
@Composable
internal fun RemoteButton(
    name: String,
    onPress: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    busy: Boolean = false,
    size: Dp = tvDp(40f),
    /** The surface and the border of a button that stands alone. */
    boxed: Boolean = true,
    /** Filled in the accent: play and pause. */
    filled: Boolean = false,
    tint: Color? = null,
    /** What is drawn in place of [icon]. */
    content: (@Composable (color: Color) -> Unit)? = null,
) {
    val focus = rememberItemFocus()
    val on = filled && enabled
    val surface = when {
        on -> ChinoAccent
        boxed || filled -> ChinoSurface
        else -> Color.Transparent
    }
    val color = when {
        !enabled -> ChinoDim
        on -> ChinoBg
        tint != null -> tint
        else -> ChinoFocus.title(ChinoFg, focus.focused)
    }
    Box(
        modifier = modifier
            .size(size)
            .focusStyle(focus, FocusKind.Control, surface = surface, filled = on)
            .then(if (boxed && !filled) Modifier.border(1.dp, ChinoBorder, RectangleShape) else Modifier)
            .onOk { if (enabled) onPress() }
            .focusable()
            .semantics(mergeDescendants = true) {
                contentDescription = name
                role = Role.Button
                if (!enabled) disabled()
                onClick { if (enabled) onPress(); true }
            },
        contentAlignment = Alignment.Center,
    ) {
        when {
            busy -> PreparingSpinner(diameter = tvDp(20f), thickness = tvDp(2f))
            content != null -> content(color)
            icon != null -> Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(tvDp(if (size > tvDp(48f)) 32f else if (boxed) 20f else 24f)))
        }
    }
}

/** A button with its name on it (skip intro, skip recap), as [RemoteButton]. */
@Composable
internal fun RemoteTextButton(
    label: String,
    onPress: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    busy: Boolean = false,
) {
    val focus = rememberItemFocus()
    Box(
        modifier = modifier
            .height(tvDp(36f))
            .focusStyle(focus, FocusKind.Control, surface = ChinoSurface)
            .border(1.dp, ChinoBorder, RectangleShape)
            .onOk { if (enabled) onPress() }
            .focusable()
            .semantics(mergeDescendants = true) {
                contentDescription = label
                role = Role.Button
                if (!enabled) disabled()
                onClick { if (enabled) onPress(); true }
            }
            .padding(horizontal = tvDp(14f)),
        contentAlignment = Alignment.Center,
    ) {
        if (busy) {
            PreparingSpinner(diameter = tvDp(18f), thickness = tvDp(2f))
        } else {
            Text(
                text = label,
                color = if (enabled) ChinoFocus.title(ChinoFg, focus.focused) else ChinoDim,
                fontSize = tvSp(13f),
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
        }
    }
}

/** A place or a length, as the player writes it. */
internal fun clockText(seconds: Double): String {
    val total = seconds.toLong().coerceAtLeast(0L)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

/**
 * The seek bar between the place and the length, intro, recap and credits
 * marked as the player marks them. Left and right [step] ten seconds; where
 * it can't be asked for that, the bar takes no focus. A screen reader calls it
 * “seek”, with its place. Without a [positionSec] it stands there empty.
 */
@Composable
internal fun RemoteSeekBar(
    positionSec: Double?,
    durationSec: Double,
    segments: List<Segment>,
    modifier: Modifier = Modifier,
    step: ((direction: Int, repeat: Boolean) -> Unit)? = null,
) {
    val name = stringResource(R.string.remote_seek)
    val place = positionSec?.let { stringResource(R.string.remote_seek_place, clockText(it), clockText(durationSec)) }
    Row(
        modifier = modifier.fillMaxWidth().height(tvDp(32f)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(tvDp(4f)),
    ) {
        // Without a place the times keep their room, and say nothing.
        TimeText(clockText(positionSec ?: durationSec), shown = positionSec != null)
        val focus = rememberItemFocus()
        Box(
            modifier = Modifier
                .weight(1f)
                .height(tvDp(32f))
                .then(
                    if (step != null) {
                        Modifier
                            .focusStyle(focus, FocusKind.Row, surface = Color.Transparent)
                            .onSideways(step)
                            .focusable()
                    } else {
                        Modifier
                    },
                )
                .semantics {
                    contentDescription = name
                    place?.let { stateDescription = it }
                }
                .padding(horizontal = tvDp(8f)),
        ) {
            Canvas(modifier = Modifier.fillMaxWidth().height(tvDp(32f))) {
                val bar = tvDp(6f).toPx()
                val top = (size.height - bar) / 2f
                val length = durationSec.coerceAtLeast(1.0)
                drawRect(SeekBarLook.Track, Offset(0f, top), Size(size.width, bar))
                if (positionSec == null) return@Canvas
                val at = (positionSec / length).toFloat().coerceIn(0f, 1f) * size.width
                drawRect(SeekBarLook.Played, Offset(0f, top), Size(at, bar))
                segments.forEach { segment ->
                    val from = (segment.startMs / 1000.0 / length).toFloat().coerceIn(0f, 1f) * size.width
                    val to = (segment.endMs / 1000.0 / length).toFloat().coerceIn(0f, 1f) * size.width
                    if (to > from) drawRect(SeekBarLook.segment(segment.kind), Offset(from, top), Size(to - from, bar))
                }
                val thumb = tvDp(14f).toPx()
                drawRect(SeekBarLook.Thumb, Offset(at - thumb / 2f, (size.height - thumb) / 2f), Size(thumb, thumb))
            }
        }
        TimeText(clockText(durationSec), shown = positionSec != null)
    }
}

@Composable
private fun TimeText(text: String, shown: Boolean) {
    Text(
        text = text,
        color = ChinoText,
        fontSize = tvSp(13f),
        fontFamily = ChinoMonoFamily,
        fontWeight = FontWeight.Bold,
        modifier = if (shown) Modifier else Modifier.alpha(0f).clearAndSetSemantics {},
    )
}

/** The level on the other device, left and right ten: [state] is what a
 *  screen reader says of it. */
@Composable
internal fun RemoteLevelBar(
    name: String,
    state: String,
    level: Int,
    muted: Boolean,
    enabled: Boolean,
    step: (direction: Int, repeat: Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val focus = rememberItemFocus()
    Box(
        modifier = modifier
            .width(tvDp(106f))
            .height(tvDp(40f))
            .focusStyle(focus, FocusKind.Row, surface = Color.Transparent)
            .onSideways { direction, repeat -> if (enabled) step(direction, repeat) }
            .focusable()
            .semantics {
                contentDescription = name
                stateDescription = state
                if (!enabled) disabled()
            }
            .padding(horizontal = tvDp(8f)),
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(Modifier.width(tvDp(90f)).height(tvDp(4f)).background(SeekBarLook.Track))
        Box(
            Modifier
                .width(tvDp(90f) * (level.coerceIn(0, 100) / 100f))
                .height(tvDp(4f))
                .background(if (muted || !enabled) ChinoDim else ChinoAccent),
        )
    }
}
