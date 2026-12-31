package cloud.nalet.chino.tv.ui.devices

import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import cloud.nalet.chino.tv.R
import cloud.nalet.chino.tv.data.devices.Ask
import cloud.nalet.chino.tv.data.devices.Control
import cloud.nalet.chino.tv.data.devices.OtherDevice
import cloud.nalet.chino.tv.data.devices.Failed
import cloud.nalet.chino.tv.data.devices.RemoteState
import cloud.nalet.chino.tv.data.devices.RowDoes
import cloud.nalet.chino.tv.data.devices.RowMeans
import cloud.nalet.chino.tv.data.devices.Trouble
import cloud.nalet.chino.tv.data.devices.failed
import cloud.nalet.chino.tv.data.devices.trouble
import cloud.nalet.chino.tv.ui.theme.ChinoAccent
import cloud.nalet.chino.tv.ui.theme.ChinoBg
import cloud.nalet.chino.tv.ui.theme.ChinoError
import cloud.nalet.chino.tv.ui.theme.ChinoErrorBg
import cloud.nalet.chino.tv.ui.theme.ChinoFg
import cloud.nalet.chino.tv.ui.theme.ChinoText
import cloud.nalet.chino.tv.ui.theme.ChoiceMenu
import cloud.nalet.chino.tv.ui.theme.ChoiceRow
import cloud.nalet.chino.tv.ui.theme.PosterImage
import cloud.nalet.chino.tv.ui.theme.SafeArea
import cloud.nalet.chino.tv.ui.theme.tvDp
import cloud.nalet.chino.tv.ui.theme.tvSp
import cloud.nalet.chino.tv.ui.player.SubtitleRows
import com.composables.icons.lucide.ArrowLeft
import com.composables.icons.lucide.Captions
import com.composables.icons.lucide.ChevronLeft
import com.composables.icons.lucide.ChevronRight
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.MonitorSmartphone
import com.composables.icons.lucide.Pause
import com.composables.icons.lucide.Play
import com.composables.icons.lucide.RotateCcw
import com.composables.icons.lucide.RotateCw
import com.composables.icons.lucide.Square
import com.composables.icons.lucide.Volume2
import com.composables.icons.lucide.VolumeX

/*
 * The full controls of another of the person's devices, a page over the frame
 * (specification 14.7.4 and 14.7.5, figure 14.19): everything in its place
 * and inside the safe area, about one device.
 */

/** What can have the focus, and where it goes back to. */
private enum class Spot { Close, Devices, Skip, Seek, Previous, Back, Toggle, Forward, Next, Tracks, Mute, Level, Stop }

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun RemoteControls(
    state: RemoteState,
    device: OtherDevice,
    /** The list is not the server's: nothing of the title is drawn. */
    blank: Boolean,
    title: RemoteTitle,
    posterUrl: String?,
    nowMs: Long,
    onAsk: (Ask) -> Unit,
    onClose: () -> Unit,
    onPick: (RowMeans) -> Unit,
) {
    val view = controlsView(state, device, title, nowMs, blank)
    var menu by remember(view.ref) { mutableStateOf(false) }
    var list by remember { mutableStateOf(false) }
    val menuShown = menu && view.tracksRead && !view.off
    var spot by remember { mutableStateOf(Spot.Toggle) }
    val spots = remember { Spot.entries.associateWith { FocusRequester() } }
    // `hasFocus`: the seek bar's focus is on a child of what this is put on.
    fun at(it: Spot): Modifier = Modifier.focusRequester(spots.getValue(it)).onFocusChanged { f -> if (f.hasFocus) spot = it }

    val present = buildSet {
        add(Spot.Close)
        add(Spot.Devices)
        add(Spot.Toggle)
        if (view.skip != null) add(Spot.Skip)
        if (view.barSec != null && view.steps) add(Spot.Seek)
        if (view.previous) add(Spot.Previous)
        if (view.back) add(Spot.Back)
        if (view.forward) add(Spot.Forward)
        if (view.next) add(Spot.Next)
        if (view.tracks) add(Spot.Tracks)
        if (view.volume) {
            add(Spot.Mute)
            add(Spot.Level)
        }
        if (view.stop) add(Spot.Stop)
    }
    // Where UP and DOWN go, where the remote would else not get there: left
    // and right on the two bars change them, so none may be a dead end.
    fun first(vararg of: Spot): FocusRequester =
        of.firstOrNull { it in present }?.let(spots::getValue) ?: FocusRequester.Default
    val steers = view.forward || view.next
    fun go(it: Spot): Modifier = at(it).focusProperties {
        when (it) {
            Spot.Seek -> up = first(Spot.Skip)
            Spot.Previous -> down = first(Spot.Tracks, Spot.Mute, Spot.Stop)
            Spot.Back -> down = first(Spot.Mute, Spot.Tracks, Spot.Stop)
            Spot.Toggle -> {
                down = first(Spot.Mute, Spot.Tracks, Spot.Stop)
                if (Spot.Seek !in present) up = first(Spot.Skip)
            }
            Spot.Forward, Spot.Next -> down = first(Spot.Stop)
            Spot.Level -> if (!steers) down = first(Spot.Stop)
            else -> Unit
        }
    }
    // It opens on play or pause, and goes back there where what had the focus
    // is gone.
    LaunchedEffect(view.ref) { runCatching { spots.getValue(Spot.Toggle).requestFocus() } }
    // Read as the frame is composed: once the button is gone the focus has
    // moved on by itself, to close, and says nothing of where it was.
    val gone = spot !in present
    LaunchedEffect(present, menuShown, list) {
        if (!menuShown && !list && gone) runCatching { spots.getValue(Spot.Toggle).requestFocus() }
    }
    // A menu or the list closed: back to what opened it.
    var backTo by remember { mutableStateOf<Spot?>(null) }
    LaunchedEffect(backTo, menuShown, list) {
        val to = backTo
        if (to != null && !menuShown && !list) {
            runCatching { spots.getValue(to.takeIf { it in present } ?: Spot.Toggle).requestFocus() }
            backTo = null
        }
    }
    LaunchedEffect(menuShown) {
        if (menu && !menuShown) {
            menu = false
            backTo = Spot.Tracks
        }
    }

    BackHandler(onBack = onClose)
    BackHandler(enabled = menuShown) {
        menu = false
        backTo = Spot.Tracks
    }
    BackHandler(enabled = list) {
        list = false
        backTo = Spot.Devices
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(ChinoBg)
            .focusProperties { exit = { FocusRequester.Cancel } }
            .focusGroup()
            .onPreviewKeyEvent { e -> mediaKey(e, view, onAsk) },
    ) {
        Box(modifier = Modifier.fillMaxSize().padding(SafeArea.Insets)) {
            RemoteButton(
                name = stringResource(R.string.remote_close),
                onPress = onClose,
                icon = Lucide.ArrowLeft,
                modifier = Modifier.align(Alignment.TopStart).padding(EDGE).then(at(Spot.Close)),
            )
            RemoteButton(
                name = stringResource(R.string.remote_devices),
                onPress = { list = true },
                icon = Lucide.MonitorSmartphone,
                tint = ChinoAccent,
                enabled = !view.devicesOff,
                modifier = Modifier.align(Alignment.TopEnd).padding(EDGE).then(at(Spot.Devices)),
            )
            // The figure's places: the artwork 105 dp from the top, the column
            // beside it.
            Row(modifier = Modifier.fillMaxSize().padding(top = tvDp(78f))) {
                Box(modifier = Modifier.width(tvDp(220f)).height(tvDp(330f))) {
                    if (!blank) {
                        PosterImage(
                            model = posterUrl,
                            title = device.playing?.title,
                            contentDescription = null,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
                Spacer(Modifier.width(tvDp(48f)))
                Column(
                    modifier = Modifier.weight(1f).padding(top = tvDp(6f), end = tvDp(10f)),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Heading(device, title, view, blank)
                    Spacer(Modifier.height(tvDp(15f)))
                    Box(modifier = Modifier.fillMaxWidth().height(tvDp(32f))) {
                        val length = view.barSec
                        if (length != null) {
                            // Left to right in every language, as a player's.
                            LeftToRight {
                                RemoteSeekBar(
                                    positionSec = view.positionSec,
                                    durationSec = length,
                                    segments = title.segments,
                                    modifier = go(Spot.Seek),
                                    step = if (!view.steps) {
                                        null
                                    } else {
                                        { direction, repeat ->
                                            view.step(direction)
                                                ?.takeUnless { view.off || repeat && it.control in view.busy }
                                                ?.let(onAsk)
                                        }
                                    },
                                )
                            }
                        }
                        view.skip?.let { part ->
                            SkipButton(
                                label = stringResource(if (part == "recap") R.string.remote_skip_recap else R.string.remote_skip_intro),
                                enabled = !view.off,
                                busy = Control.Skip in view.busy,
                                onPress = { view.skipAsk()?.let(onAsk) },
                                modifier = Modifier.align(Alignment.TopEnd).offset(y = -tvDp(42f)).then(at(Spot.Skip)),
                            )
                        }
                    }
                    Spacer(Modifier.height(tvDp(6f)))
                    LeftToRight { SteerRow(view, onAsk, ::go) }
                    Spacer(Modifier.height(tvDp(17f)))
                    LeftToRight {
                        Box(modifier = Modifier.fillMaxWidth().height(tvDp(48f))) {
                            if (view.tracks) {
                                RemoteButton(
                                    name = stringResource(R.string.remote_audio_subtitles),
                                    onPress = { menu = true },
                                    icon = Lucide.Captions,
                                    enabled = !view.off && view.tracksRead,
                                    busy = Control.Audio in view.busy || Control.Subtitles in view.busy,
                                    modifier = Modifier.align(Alignment.CenterStart).then(at(Spot.Tracks)),
                                )
                            }
                            if (view.volume) VolumeRow(view, onAsk, ::go, Modifier.align(Alignment.Center))
                            if (view.stop) {
                                RemoteButton(
                                    name = stringResource(R.string.remote_stop),
                                    onPress = { onAsk(view.stopAsk()) },
                                    icon = Lucide.Square,
                                    enabled = !view.off,
                                    busy = Control.Stop in view.busy,
                                    modifier = Modifier.align(Alignment.CenterEnd).then(at(Spot.Stop)),
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(tvDp(14f)))
                    Banner(state, device)
                }
            }
        }
        if (menuShown) {
            TrackMenus(
                title = title,
                device = device,
                view = view,
                onAsk = {
                    onAsk(it)
                    menu = false
                    backTo = Spot.Tracks
                },
            )
        }
        if (list) {
            DeviceList(
                state = state,
                about = view.ref,
                inPlayer = false,
                onPick = { meant ->
                    list = false
                    // Turned to another device, its controls; else back to
                    // the button that opened the list.
                    if (meant.does == RowDoes.Turn) {
                        spot = Spot.Toggle
                        backTo = Spot.Toggle
                    } else {
                        backTo = Spot.Devices
                    }
                    onPick(meant)
                },
            )
        }
    }
}

/** A focused button's ring stays inside the safe area. */
private val EDGE = tvDp(3f)

@Composable
private fun LeftToRight(content: @Composable () -> Unit) {
    androidx.compose.runtime.CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr, content = content)
}

/** The title, its episode, and what the device does. */
@Composable
private fun Heading(device: OtherDevice, title: RemoteTitle, view: ControlsView, blank: Boolean) {
    val playing = device.playing
    Text(
        text = playing?.title?.takeUnless { blank }.orEmpty(),
        color = ChinoFg,
        fontSize = tvSp(24f),
        fontWeight = FontWeight.Bold,
        textAlign = TextAlign.Center,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.heightIn(min = tvDp(32f)),
    )
    Spacer(Modifier.height(tvDp(2f)))
    val code = playing?.code?.takeUnless { blank }
    val name = title.episodeName?.takeUnless { blank }
    val episode = if (code != null && name != null) stringResource(R.string.remote_code_name, code, name) else code ?: name
    Text(
        text = episode.orEmpty(),
        color = ChinoText,
        fontSize = tvSp(14f),
        textAlign = TextAlign.Center,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.heightIn(min = tvDp(20f)),
    )
    Spacer(Modifier.height(tvDp(4f)))
    Text(
        text = if (blank) "" else statusLine(device.name, device.connected, if (view.paused) "paused" else playing?.state),
        color = ChinoAccent,
        fontSize = tvSp(14f),
        textAlign = TextAlign.Center,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        // Room for skip beside it.
        modifier = Modifier.heightIn(min = tvDp(20f)).padding(horizontal = if (view.skip != null) tvDp(130f) else 0.dp),
    )
}

@Composable
private fun SkipButton(label: String, enabled: Boolean, busy: Boolean, onPress: () -> Unit, modifier: Modifier) {
    RemoteTextButton(label = label, enabled = enabled, busy = busy, onPress = onPress, modifier = modifier)
}

/** Previous episode, back 10, play or pause, forward 10, next episode: each
 *  in its place, whether the others are there or not. */
@Composable
private fun SteerRow(view: ControlsView, onAsk: (Ask) -> Unit, at: (Spot) -> Modifier) {
    Row(
        modifier = Modifier.height(tvDp(80f)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(tvDp(14f)),
    ) {
        Box(Modifier.size(tvDp(48f))) {
            if (view.previous) {
                RemoteButton(
                    name = stringResource(R.string.remote_previous_episode),
                    onPress = { onAsk(view.previousEpisode()) },
                    icon = Lucide.ChevronLeft,
                    enabled = !view.off,
                    busy = Control.Previous in view.busy,
                    size = tvDp(48f),
                    boxed = false,
                    modifier = at(Spot.Previous),
                )
            }
        }
        Box(Modifier.size(tvDp(48f))) {
            if (view.back) {
                StepButton(
                    name = stringResource(R.string.remote_back),
                    direction = -1,
                    view = view,
                    onAsk = onAsk,
                    modifier = at(Spot.Back),
                )
            }
        }
        RemoteButton(
            name = stringResource(if (view.paused) R.string.remote_play else R.string.remote_pause),
            onPress = { onAsk(view.toggle()) },
            icon = if (view.paused) Lucide.Play else Lucide.Pause,
            enabled = !view.off && view.canToggle,
            busy = Control.Toggle in view.busy,
            size = tvDp(72f),
            filled = true,
            modifier = at(Spot.Toggle),
        )
        Box(Modifier.size(tvDp(48f))) {
            if (view.forward) {
                StepButton(
                    name = stringResource(R.string.remote_forward),
                    direction = 1,
                    view = view,
                    onAsk = onAsk,
                    modifier = at(Spot.Forward),
                )
            }
        }
        Box(Modifier.size(tvDp(48f))) {
            if (view.next) {
                RemoteButton(
                    name = stringResource(R.string.remote_next_episode),
                    onPress = { onAsk(view.nextEpisode()) },
                    icon = Lucide.ChevronRight,
                    enabled = !view.off,
                    busy = Control.Next in view.busy,
                    size = tvDp(48f),
                    boxed = false,
                    modifier = at(Spot.Next),
                )
            }
        }
    }
}

/** Back or forward 10: OK held down goes on, the next step only once the one
 *  before is answered. */
@Composable
private fun StepButton(name: String, direction: Int, view: ControlsView, onAsk: (Ask) -> Unit, modifier: Modifier) {
    val control = if (direction < 0) Control.Back else Control.Forward
    fun press() {
        view.step(direction)?.let(onAsk)
    }
    RemoteButton(
        name = name,
        onPress = ::press,
        enabled = !view.off,
        busy = control in view.busy,
        size = tvDp(48f),
        boxed = false,
        modifier = modifier.onPreviewKeyEvent { e ->
            val held = e.nativeKeyEvent.keyCode in HELD_OK && e.type == KeyEventType.KeyDown && e.nativeKeyEvent.repeatCount > 0
            if (held && !view.off && control !in view.busy) press()
            false
        },
    ) { color ->
        Icon(if (direction < 0) Lucide.RotateCcw else Lucide.RotateCw, contentDescription = null, tint = color, modifier = Modifier.size(tvDp(28f)))
        Text("10", color = color, fontSize = tvSp(8f), fontWeight = FontWeight.Bold)
    }
}

private val HELD_OK = setOf(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER)

@Composable
private fun VolumeRow(view: ControlsView, onAsk: (Ask) -> Unit, at: (Spot) -> Modifier, modifier: Modifier) {
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(tvDp(2f))) {
        RemoteButton(
            name = stringResource(if (view.muted) R.string.remote_unmute else R.string.remote_mute),
            onPress = { onAsk(view.mute()) },
            icon = if (view.muted) Lucide.VolumeX else Lucide.Volume2,
            enabled = !view.off,
            busy = Control.Mute in view.busy,
            modifier = at(Spot.Mute),
        )
        RemoteLevelBar(
            name = stringResource(R.string.remote_volume),
            state = stringResource(R.string.remote_percent, view.level),
            level = view.level,
            muted = view.muted,
            enabled = !view.off,
            step = { direction, repeat ->
                view.levelStep(direction)?.takeUnless { repeat && Control.Volume in view.busy }?.let(onAsk)
            },
            modifier = at(Spot.Level),
        )
    }
}

/** Why the device [name] did not do what was asked, as a sentence says it;
 *  [thisTv]: it is this TV's own reason. */
@Composable
internal fun troubleSentence(trouble: Trouble, name: String?, thisTv: Boolean = false): String {
    val who = when {
        thisTv -> stringResource(R.string.remote_this_tv_start)
        else -> name?.takeIf { it.isNotBlank() } ?: stringResource(R.string.remote_the_device_start)
    }
    return when (trouble) {
        Trouble.NoAnswer -> stringResource(R.string.remote_no_answer, who)
        Trouble.CannotPlay -> stringResource(R.string.remote_cannot_play, who)
        Trouble.NeedsClick -> stringResource(R.string.remote_needs_click, who)
        Trouble.TooManyStreams -> stringResource(R.string.remote_too_many)
    }
}

@Composable
internal fun failedSentence(failed: Failed): String = troubleSentence(failed.trouble, failed.name, failed.thisTv)

/** At the foot of the controls, over none of their buttons: why the last
 *  press did nothing, or that the server is not there. */
@Composable
private fun Banner(state: RemoteState, device: OtherDevice) {
    val said = when {
        state.unreachable -> stringResource(R.string.load_error_body)
        // A press on these controls, else one that was made elsewhere.
        else -> state.trouble()?.let { troubleSentence(it, device.name) } ?: state.failed()?.let { failedSentence(it) }
    } ?: return
    Text(
        text = said,
        color = ChinoFg,
        fontSize = tvSp(14f),
        textAlign = TextAlign.Center,
        modifier = Modifier
            .background(ChinoErrorBg, RectangleShape)
            .border(1.dp, ChinoError, RectangleShape)
            .padding(horizontal = tvDp(16f), vertical = tvDp(8f))
            .semantics { liveRegion = LiveRegionMode.Polite },
    )
}

/** The player's audio and subtitle menus, side by side over the button that
 *  opened them: a row picked is asked for, the marks say what the device
 *  plays. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun TrackMenus(title: RemoteTitle, device: OtherDevice, view: ControlsView, onAsk: (Ask) -> Unit) {
    val can = device.can.toSet()
    val audio = title.audio.takeIf { "audio" in can }.orEmpty()
    val subtitles = title.subtitles.takeIf { "subtitles" in can }
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(SafeArea.Insets)
            .padding(start = tvDp(268f), bottom = tvDp(178f)),
        contentAlignment = Alignment.BottomStart,
    ) {
        Row(
            modifier = Modifier.focusProperties { exit = { FocusRequester.Cancel } }.focusGroup(),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (audio.isNotEmpty()) {
                ChoiceMenu(header = stringResource(R.string.remote_menu_audio), minWidth = 220.dp, maxWidth = 260.dp, maxHeight = 300.dp, keepsFocus = false) {
                    val picked = audio.indexOfFirst { it.name == device.playing?.audio }.coerceAtLeast(0)
                    audio.forEachIndexed { i, row ->
                        ChoiceRow(
                            label = row.label,
                            secondary = row.detail,
                            selected = row.name == device.playing?.audio,
                            focusRequester = first.takeIf { i == picked },
                            onClick = {
                                onAsk(Ask(Control.Audio, "audio", view.titleKey, track = row.name, twin = row.twin))
                            },
                        )
                    }
                }
            }
            if (subtitles != null) {
                ChoiceMenu(header = stringResource(R.string.remote_menu_subtitles), minWidth = 300.dp, maxWidth = 320.dp, maxHeight = 300.dp, keepsFocus = false) {
                    val marked = markedSubtitle(subtitles, device.playing?.subtitle)
                    SubtitleRows(
                        menu = subtitles,
                        on = marked?.takeUnless { it == NOTHING_MARKED },
                        offMarked = marked == null,
                        focusRequester = first.takeIf { audio.isEmpty() },
                        onSelect = { entry ->
                            onAsk(Ask(Control.Subtitles, "subtitles", view.titleKey, track = entry?.let { subtitleName(it.id) }))
                        },
                    )
                }
            }
        }
    }
}

/** The remote's own keys, while the controls are open: they act on the other
 *  device and reach nothing of this TV. Volume, mute and home stay the TV's. */
internal fun mediaKey(e: androidx.compose.ui.input.key.KeyEvent, view: ControlsView, onAsk: (Ask) -> Unit): Boolean {
    val code = e.nativeKeyEvent.keyCode
    if (code !in MEDIA_KEYS) return false
    if (e.type != KeyEventType.KeyDown || view.off) return true
    val repeat = e.nativeKeyEvent.repeatCount > 0
    val ask = when (code) {
        KeyEvent.KEYCODE_MEDIA_PLAY -> view.toggle().takeIf { !repeat && view.paused && view.canToggle }
        KeyEvent.KEYCODE_MEDIA_PAUSE -> view.toggle().takeIf { !repeat && !view.paused && view.canToggle }
        KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> view.toggle().takeIf { !repeat && view.canToggle }
        KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> view.step(1)?.takeUnless { repeat && it.control in view.busy }
        KeyEvent.KEYCODE_MEDIA_REWIND -> view.step(-1)?.takeUnless { repeat && it.control in view.busy }
        KeyEvent.KEYCODE_MEDIA_NEXT -> view.nextEpisode().takeIf { !repeat && view.next }
        KeyEvent.KEYCODE_MEDIA_PREVIOUS -> view.previousEpisode().takeIf { !repeat && view.previous }
        else -> null
    }
    ask?.let(onAsk)
    return true
}

private val MEDIA_KEYS = setOf(
    KeyEvent.KEYCODE_MEDIA_PLAY,
    KeyEvent.KEYCODE_MEDIA_PAUSE,
    KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
    KeyEvent.KEYCODE_MEDIA_FAST_FORWARD,
    KeyEvent.KEYCODE_MEDIA_REWIND,
    KeyEvent.KEYCODE_MEDIA_NEXT,
    KeyEvent.KEYCODE_MEDIA_PREVIOUS,
)
