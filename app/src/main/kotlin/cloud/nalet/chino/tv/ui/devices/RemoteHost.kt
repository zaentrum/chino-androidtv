package cloud.nalet.chino.tv.ui.devices

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import cloud.nalet.chino.tv.R
import cloud.nalet.chino.tv.data.AppContainer
import cloud.nalet.chino.tv.data.capsQueryWithEac3
import cloud.nalet.chino.tv.data.devices.About
import cloud.nalet.chino.tv.data.devices.Button
import cloud.nalet.chino.tv.data.devices.Known
import cloud.nalet.chino.tv.data.devices.RemoteState
import cloud.nalet.chino.tv.data.devices.button
import cloud.nalet.chino.tv.data.devices.failed
import cloud.nalet.chino.tv.ui.theme.FocusMemory
import cloud.nalet.chino.tv.ui.theme.LocalFocusMemory
import cloud.nalet.chino.tv.ui.theme.Toast
import cloud.nalet.chino.tv.ui.theme.requestSoon
import cloud.nalet.chino.tv.ui.theme.takesFocus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Where the focus was as the controls opened: on the button, and the page's
 *  own item that had it last. */
internal data class OpenedFrom(val page: String?, val onButton: Boolean, val place: FocusRequester?)

internal enum class BackTo { Button, Place, First }

/** Where the focus goes back to, the first that is still there: where it was;
 *  where that is gone the devices button, or where the page had it; only then
 *  the page's own first place. */
internal fun OpenedFrom.wayBack(): List<BackTo> =
    if (onButton) listOf(BackTo.Button, BackTo.Place, BackTo.First) else listOf(BackTo.Place, BackTo.Button, BackTo.First)

/** Tells [tick] the time has gone on: at once, and twice a second while
 *  [moving] - not while the app is put away. */
internal suspend fun countPlace(lifecycle: Lifecycle, moving: Boolean, tick: () -> Unit) {
    lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
        tick()
        while (moving) {
            delay(500)
            tick()
        }
    }
}

/**
 * The remote over the frame: tells [frame] what the button in the top bar
 * says, and shows the full controls over the page while they are open. [page]
 * is the route that shows; [covered] where it has no frame or is a player of
 * this app's own, which closes the controls.
 */
@Composable
internal fun RemoteHost(
    container: AppContainer,
    frame: RemoteFrame,
    memory: FocusMemory,
    account: String?,
    page: String?,
    covered: Boolean,
) {
    val devices = container.remoteDevices
    val state by devices.state.collectAsState()
    val mine = account != null && state.account == account

    val line = state.button()?.takeIf { mine }?.let { buttonLine(state, it) }
    // Where the focus was as the controls or the list opened, kept as they
    // open: inside them the focus is elsewhere.
    var from by remember { mutableStateOf<OpenedFrom?>(null) }
    // The device the list over the page is about, while it is open.
    var listAbout by remember(account) { mutableStateOf<String?>(null) }
    SideEffect {
        frame.line = line
        frame.open = { ref ->
            from = OpenedFrom(page, frame.buttonFocused, memory.last)
            // A device that plays has its controls; one a title is on its way
            // to, or that is only chosen, the list.
            if (line?.list == true) listAbout = ref else devices.open(ref)
        }
    }

    LaunchedEffect(covered) {
        if (covered) {
            devices.close()
            listAbout = null
        }
    }
    val ref = state.controls?.takeIf { mine && !covered }
    val listed = listAbout?.takeIf { mine && !covered && ref == null && state.told }
    SideEffect { frame.over = ref != null || listed != null }

    // Closed: back where the focus was - unless another page took the
    // controls' place.
    val focusManager = LocalFocusManager.current
    val closed = ref == null && listed == null
    LaunchedEffect(closed) {
        val was = from?.takeIf { closed && it.page == page } ?: return@LaunchedEffect
        from = null
        for (place in was.wayBack()) {
            val there = when (place) {
                BackTo.Button -> frame.line != null && requestSoon(frame.button)
                BackTo.Place -> was.place?.takesFocus() == true
                BackTo.First -> requestSoon(frame.first) && focusManager.moveFocus(FocusDirection.Down)
            }
            if (there) return@LaunchedEffect
        }
        requestSoon(frame.rest)
    }

    if (listed != null) {
        BackHandler { listAbout = null }
        CompositionLocalProvider(LocalFocusMemory provides null) {
            DeviceList(
                state = state,
                about = listed,
                inPlayer = false,
                onPick = { meant ->
                    listAbout = null
                    devices.pick(meant, listed)
                },
            )
        }
    }
    // Why a press came to nothing, where no controls are open to say it.
    val failed = state.failed()?.takeIf { mine && ref == null }
    if (failed != null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
            Toast(text = failedSentence(failed), onGone = devices::dismissSaid)
        }
    }

    // What has been read of the title is kept as long as the frame is there:
    // without a connection nothing of it goes away.
    var held by remember(account) { mutableStateOf<HeldTitle?>(null) }
    if (ref == null) return

    // The list is not the server's just after the app was put away: the
    // controls stand, with nothing of the title, until it is.
    var last by remember(account) { mutableStateOf<Known?>(null) }
    val known = state.devices[ref]
    SideEffect { if (known != null) last = known }
    val device = (known ?: last?.takeIf { !state.told && it.device.ref == ref })?.device ?: return
    val playing = device.playing
    val blank = !state.told

    val context = LocalContext.current.applicationContext
    val can = device.can.toSet()
    val id = playing?.readId
    val connected = state.downAtMs == null
    LaunchedEffect(ref, id, can, connected, blank) {
        // Without a connection nothing is read, and what was stands.
        if (blank || !connected || id == null) return@LaunchedEffect
        val parts = readTitle(
            api = container.chinoApi,
            id = id,
            can = can,
            caps = { capsQueryWithEac3(container.playCaps().query) },
            languages = { menuLanguages(container, account, context) },
        )
        held = readInto(held, ref, id, can, parts)
    }
    val title = heldTitle(held, ref, playing, can)
    val poster by produceState<String?>(null, account, playing?.itemId, blank) {
        value = null
        val id = playing?.itemId ?: return@produceState
        val token = withContext(Dispatchers.IO) { runCatching { container.streamTokenManager.valid() }.getOrDefault("") }
        if (token.isNotEmpty()) value = "${container.baseUrl}/v1/items/$id/poster?stream=$token"
    }

    // The place is counted on between two reports.
    var now by remember { mutableStateOf(android.os.SystemClock.elapsedRealtime()) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(playing?.state, lifecycle) {
        countPlace(lifecycle, moving = playing?.state == "playing") { now = android.os.SystemClock.elapsedRealtime() }
    }

    // What has the focus inside the controls is no place of the page's.
    CompositionLocalProvider(LocalFocusMemory provides null) {
        RemoteControls(
            state = state,
            device = device,
            blank = blank,
            title = title,
            posterUrl = poster,
            nowMs = maxOf(now, known?.heardAtMs ?: 0L, state.answered[ref]?.atMs ?: 0L),
            onAsk = { devices.press(ref, it) },
            onClose = devices::close,
            onPick = { devices.pick(it, ref) },
        )
    }
}

/** What the button in the frame says of [button]. */
@Composable
private fun buttonLine(state: RemoteState, button: Button): ElsewhereLine? {
    val device = state.devices[button.ref]?.device
    return when (button.about) {
        About.Plays -> device?.playing?.let { playing ->
            ElsewhereLine(
                ref = button.ref,
                title = titled(playing.title, playing.code),
                status = statusLine(device.name, device.connected, playing.state),
            )
        }
        About.Loading -> state.starting?.let { starting ->
            ElsewhereLine(
                ref = button.ref,
                title = titled(starting.leaving.title, starting.leaving.code),
                status = statusLine(starting.name, connected = true, state = "loading"),
                list = true,
            )
        }
        About.Ready -> ElsewhereLine(
            ref = button.ref,
            title = null,
            status = statusLine(device?.name, connected = true, state = "ready"),
            list = true,
        )
    }
}

/** A title with its episode's code; null where none is told. */
@Composable
private fun titled(title: String?, code: String?): String? =
    title?.let { if (code == null) it else stringResource(R.string.remote_title_code, it, code) }
