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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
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
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import cloud.nalet.chino.tv.R
import cloud.nalet.chino.tv.data.devices.ListCase
import cloud.nalet.chino.tv.data.devices.OtherDevice
import cloud.nalet.chino.tv.data.devices.RemoteState
import cloud.nalet.chino.tv.data.devices.RowMeans
import cloud.nalet.chino.tv.data.devices.listed
import cloud.nalet.chino.tv.data.devices.rowMeans
import cloud.nalet.chino.tv.ui.player.LocalMenuBottom
import cloud.nalet.chino.tv.ui.player.LocalMenuCorner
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
            state == "ready" -> R.string.remote_ready_on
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

/** This TV's row among the rows' keys: no device's ref is empty. */
private const val THIS_TV = ""

/** Where the focus goes in a list whose rows have the keys [keys], of which
 *  [focusable] take it: the row it is [on], else - gone, or a row to read by
 *  now - the next that takes it from where it was, [at], else the last
 *  before. Null where none does. */
internal fun focusAfter(keys: List<String>, focusable: List<String>, on: String?, at: Int): String? {
    if (on == null) return focusable.firstOrNull()
    if (on in focusable) return on
    val from = keys.indexOf(on).takeIf { it >= 0 } ?: at
    return focusable.firstOrNull { keys.indexOf(it) >= from } ?: focusable.lastOrNull()
}

/**
 * The devices, a panel at the right of the screen as this app's menus are:
 * this TV, the device the list is [about], the others by name. A row that does
 * something takes the focus ([rowMeans]), the others are to read; OK does what
 * the row meant when pressed. It opens on the first row that does something,
 * and a list that changes keeps the focus on the same device, or on the next
 * row. A list longer than the panel is scrolled past its last and first row
 * that takes the focus, to its end. [inPlayer]: the title that would move is
 * the one that plays on this TV.
 */
@Composable
internal fun DeviceList(state: RemoteState, about: String?, inPlayer: Boolean, onPick: (RowMeans) -> Unit) {
    val devices = state.listed(about)
    val case = ListCase(about?.let { state.devices[it]?.device }, state.chosen, inPlayer)
    val thisRow = rowMeans(null, case, state.moves)
    val means = devices.associate { it.ref to rowMeans(it, case, state.moves) }
    val keys = listOf(THIS_TV) + devices.map { it.ref }
    val focusable = keys.filter { if (it == THIS_TV) thisRow != null else means[it] != null }
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    val step = with(LocalDensity.current) { 64.dp.toPx() }
    var on by remember { mutableStateOf<String?>(null) }
    var at by remember { mutableStateOf(0) }
    val requesters = remember { HashMap<String, FocusRequester>() }
    fun requester(key: String) = requesters.getOrPut(key) { FocusRequester() }
    // Holds the focus where no row takes it, so that BACK closes the list.
    val holder = remember { FocusRequester() }
    SideEffect { on?.let { keys.indexOf(it) }?.takeIf { it >= 0 }?.let { at = it } }
    LaunchedEffect(keys, focusable) {
        val to = focusAfter(keys, focusable, on, at)
        runCatching { if (to == null) holder.requestFocus() else requester(to).requestFocus() }
    }

    fun past(down: Boolean): Boolean {
        val end = if (down) focusable.lastOrNull() else focusable.firstOrNull()
        val more = if (down) scroll.value < scroll.maxValue else scroll.value > 0
        if ((focusable.isNotEmpty() && on != end) || !more) return false
        scope.launch { scroll.animateScrollBy(if (down) step else -step) }
        return true
    }

    // Under its button, down to the safe area's foot at most; in a player it
    // stands where the player's menus do, over the control bar.
    val corner = LocalMenuCorner.current
    DisposableEffect(corner) { onDispose { corner(null) } }
    val place = if (inPlayer) {
        Modifier.fillMaxSize().padding(bottom = LocalMenuBottom.current)
    } else {
        Modifier.fillMaxSize().padding(SafeArea.Insets).padding(top = tvDp(46f))
    }
    Box(modifier = place, contentAlignment = if (inPlayer) Alignment.BottomEnd else Alignment.TopEnd) {
        ChoiceMenu(
            header = stringResource(R.string.remote_devices),
            minWidth = 320.dp,
            maxWidth = 360.dp,
            maxHeight = tvDp(430f),
            scroll = scroll,
            modifier = Modifier.onGloballyPositioned { corner(it.boundsInWindow().topLeft) }.onPreviewKeyEvent { e ->
                when {
                    e.type != KeyEventType.KeyDown -> false
                    e.key == Key.DirectionDown -> past(down = true)
                    e.key == Key.DirectionUp -> past(down = false)
                    else -> false
                }
            },
        ) {
            if (focusable.isEmpty()) Box(Modifier.size(1.dp).focusRequester(holder).focusable())
            DeviceRow(
                icon = Lucide.Tv,
                name = stringResource(R.string.remote_this_tv),
                focusRequester = requester(THIS_TV),
                onFocus = { on = THIS_TV },
                onPress = thisRow?.let { row -> { onPick(row) } },
            )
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
                        selected = device.ref == about,
                        focusRequester = requester(device.ref),
                        onFocus = { on = device.ref },
                        onPress = means[device.ref]?.let { row -> { onPick(row) } },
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
    // What the row did as OK went down, until it is let go.
    val held = remember { arrayOfNulls<() -> Unit>(1) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (onPress != null) {
                    Modifier
                        .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
                        .onFocusChanged {
                            if (it.isFocused) onFocus() else held[0] = null
                        }
                        .focusStyle(focus, FocusKind.Row, surface = Color.Transparent)
                        // As OK is let go: a press closes the list, and what
                        // has the focus next - a tv Button presses as the key
                        // comes up - gets none of this one.
                        .onKeyEvent { e ->
                            if (e.nativeKeyEvent.keyCode !in OK_KEYS) return@onKeyEvent false
                            if (e.type == KeyEventType.KeyDown) {
                                if (e.nativeKeyEvent.repeatCount == 0) held[0] = onPress
                            } else {
                                held[0].also { held[0] = null }?.takeUnless { e.nativeKeyEvent.isCanceled }?.invoke()
                            }
                            true
                        }
                        .focusable()
                        .semantics(mergeDescendants = true) {
                            this.selected = selected
                            role = Role.Button
                            onClick { onPress(); true }
                        }
                } else {
                    Modifier.semantics(mergeDescendants = true) { this.selected = selected }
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

