package cloud.nalet.chino.tv.ui.devices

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
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import cloud.nalet.chino.tv.data.AppContainer
import cloud.nalet.chino.tv.data.capsQueryWithEac3
import cloud.nalet.chino.tv.data.devices.Known
import cloud.nalet.chino.tv.data.devices.elsewhere
import cloud.nalet.chino.tv.ui.player.deviceLanguage
import cloud.nalet.chino.tv.ui.theme.FocusMemory
import cloud.nalet.chino.tv.ui.theme.LocalFocusMemory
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

    val button = state.elsewhere()?.takeIf { mine }
    val line = button?.device?.playing?.let { playing ->
        ElsewhereLine(
            ref = button.device.ref,
            title = playing.title?.let { title ->
                playing.code?.let { code -> androidx.compose.ui.res.stringResource(cloud.nalet.chino.tv.R.string.remote_title_code, title, code) }
                    ?: title
            },
            status = statusLine(button.device.name, button.device.connected, playing.state),
        )
    }
    // Where the focus was as the controls opened, kept as they open: inside
    // them the focus is elsewhere.
    var from by remember { mutableStateOf<OpenedFrom?>(null) }
    SideEffect {
        frame.line = line
        frame.open = { ref ->
            from = OpenedFrom(page, frame.buttonFocused, memory.last)
            devices.open(ref)
        }
    }

    LaunchedEffect(covered) { if (covered) devices.close() }
    val ref = state.controls?.takeIf { mine && !covered }

    // Closed: back where the focus was - unless another page took the
    // controls' place.
    val focusManager = LocalFocusManager.current
    LaunchedEffect(ref == null) {
        val was = from?.takeIf { ref == null && it.page == page } ?: return@LaunchedEffect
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
            languages = {
                val server = container.subtitleLanguages.get()
                val settings = container.playbackSettings.now(account, server)
                MenuLanguages(
                    subtitle = settings.preferredSubLang,
                    audio = settings.preferredAudioLang,
                    server = server,
                    tv = deviceLanguage(context.resources.configuration.locales[0]),
                )
            },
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
            onChoose = devices::choose,
        )
    }
}
