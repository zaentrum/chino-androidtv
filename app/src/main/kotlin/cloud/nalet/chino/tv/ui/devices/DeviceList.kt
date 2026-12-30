package cloud.nalet.chino.tv.ui.devices

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import cloud.nalet.chino.tv.R
import cloud.nalet.chino.tv.data.devices.OtherDevice
import cloud.nalet.chino.tv.data.devices.RemoteState
import cloud.nalet.chino.tv.data.devices.listed
import cloud.nalet.chino.tv.ui.theme.ChinoAccent
import cloud.nalet.chino.tv.ui.theme.ChinoFocus
import cloud.nalet.chino.tv.ui.theme.ChinoFg
import cloud.nalet.chino.tv.ui.theme.ChinoMuted
import cloud.nalet.chino.tv.ui.theme.ChinoText
import cloud.nalet.chino.tv.ui.theme.ChoiceMenu
import cloud.nalet.chino.tv.ui.theme.FocusKind
import cloud.nalet.chino.tv.ui.theme.SafeArea
import cloud.nalet.chino.tv.ui.theme.focusStyle
import cloud.nalet.chino.tv.ui.theme.rememberItemFocus
import cloud.nalet.chino.tv.ui.theme.tvDp
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.Monitor
import com.composables.icons.lucide.MonitorSmartphone
import com.composables.icons.lucide.Smartphone
import com.composables.icons.lucide.Tablet
import com.composables.icons.lucide.Tv
import kotlinx.coroutines.launch

/** What a device does and where: "playing on Bedroom TV", or "no connection
 *  to Bedroom TV". */
@Composable
internal fun statusLine(name: String?, connected: Boolean, state: String?): String {
    val who = name?.takeIf { it.isNotBlank() } ?: stringResource(R.string.remote_the_device)
    return stringResource(
        when {
            !connected -> R.string.remote_no_connection_to
            state == "paused" -> R.string.remote_paused_on
            state == "loading" -> R.string.remote_loading_on
            else -> R.string.remote_playing_on
        },
        who,
    )
}

/** The state of a row, in one word; null where it plays nothing. */
@Composable
private fun stateWord(device: OtherDevice): String? {
    val playing = device.playing ?: return null
    return stringResource(
        when {
            !device.connected -> R.string.remote_no_connection
            playing.state == "paused" -> R.string.remote_paused
            playing.state == "loading" -> R.string.remote_loading
            else -> R.string.remote_playing
        },
    )
}

private fun iconOf(kind: String?): ImageVector = when (kind) {
    "tv" -> Lucide.Tv
    "phone" -> Lucide.Smartphone
    "tablet" -> Lucide.Tablet
    "computer" -> Lucide.Monitor
    else -> Lucide.MonitorSmartphone
}

/**
 * The devices, a panel at the right of the screen as this app's menus are:
 * this TV, the device the controls are about, the others by name. OK on a
 * device that plays something turns the controls to it; this TV and devices
 * that play nothing are rows to read. A list longer than the panel is
 * scrolled past its last and first row that takes the focus, to its end.
 */
@Composable
internal fun DeviceList(state: RemoteState, onChoose: (ref: String) -> Unit) {
    val devices = state.listed()
    val focusable = devices.filter { it.playing != null }.map { it.ref }
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    val step = with(LocalDensity.current) { 64.dp.toPx() }
    var on by remember { mutableStateOf(state.controls) }
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }

    fun past(down: Boolean): Boolean {
        val end = if (down) focusable.lastOrNull() else focusable.firstOrNull()
        val more = if (down) scroll.value < scroll.maxValue else scroll.value > 0
        if (on != end || !more) return false
        scope.launch { scroll.animateScrollBy(if (down) step else -step) }
        return true
    }

    // Under its button, down to the safe area's foot at most.
    Box(modifier = Modifier.fillMaxSize().padding(SafeArea.Insets).padding(top = tvDp(46f)), contentAlignment = Alignment.TopEnd) {
        ChoiceMenu(
            header = stringResource(R.string.remote_devices),
            minWidth = 320.dp,
            maxWidth = 360.dp,
            maxHeight = tvDp(430f),
            scroll = scroll,
            modifier = Modifier.onPreviewKeyEvent { e ->
                when {
                    e.type != KeyEventType.KeyDown -> false
                    e.key == Key.DirectionDown -> past(down = true)
                    e.key == Key.DirectionUp -> past(down = false)
                    else -> false
                }
            },
        ) {
            DeviceRow(icon = Lucide.Tv, name = stringResource(R.string.remote_this_tv))
            devices.forEach { device ->
                key(device.ref) {
                    val playing = device.playing
                    DeviceRow(
                        icon = iconOf(device.kind),
                        name = device.name?.takeIf { it.isNotBlank() } ?: stringResource(R.string.remote_the_device_start),
                        title = playing?.title?.let { title ->
                            playing.code?.let { stringResource(R.string.remote_title_code, title, it) } ?: title
                        },
                        state = stateWord(device),
                        selected = device.ref == state.controls,
                        focusRequester = first.takeIf { device.ref == state.controls },
                        onFocus = { on = device.ref },
                        onPress = if (playing != null) ({ onChoose(device.ref) }) else null,
                    )
                }
            }
        }
    }
}

/** A row of the list; with no [onPress] it is one to read and takes no
 *  focus. */
@Composable
private fun DeviceRow(
    icon: ImageVector,
    name: String,
    title: String? = null,
    state: String? = null,
    selected: Boolean = false,
    focusRequester: FocusRequester? = null,
    onFocus: () -> Unit = {},
    onPress: (() -> Unit)? = null,
) {
    val focus = rememberItemFocus()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (onPress != null) {
                    Modifier
                        .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
                        .onFocusChanged { if (it.isFocused) onFocus() }
                        .focusStyle(focus, FocusKind.Row, surface = Color.Transparent)
                        .onOk(onPress)
                        .focusable()
                        .semantics(mergeDescendants = true) {
                            this.selected = selected
                            onClick { onPress(); true }
                        }
                } else {
                    Modifier.semantics(mergeDescendants = true) {}
                },
            )
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(icon, contentDescription = null, tint = if (selected) ChinoAccent else ChinoText, modifier = Modifier.size(20.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = name,
                color = if (selected) ChinoAccent else ChinoFocus.title(ChinoFg, focus.focused),
                fontSize = 15.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            title?.let {
                Text(text = it, color = ChinoFocus.text(ChinoText, focus.focused), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            state?.let {
                Text(text = it, color = ChinoFocus.text(ChinoMuted, focus.focused), fontSize = 12.sp, maxLines = 1)
            }
        }
    }
}

