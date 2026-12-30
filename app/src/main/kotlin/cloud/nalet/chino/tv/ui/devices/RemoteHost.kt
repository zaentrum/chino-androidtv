package cloud.nalet.chino.tv.ui.devices

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import cloud.nalet.chino.tv.data.AppContainer
import cloud.nalet.chino.tv.data.capsQueryWithEac3
import cloud.nalet.chino.tv.data.devices.Known
import cloud.nalet.chino.tv.data.devices.elsewhere
import cloud.nalet.chino.tv.ui.player.deviceLanguage
import cloud.nalet.chino.tv.ui.theme.FocusMemory
import cloud.nalet.chino.tv.ui.theme.requestSoon
import cloud.nalet.chino.tv.ui.theme.takesFocus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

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
    SideEffect {
        frame.line = line
        frame.open = { ref -> devices.open(ref) }
    }

    LaunchedEffect(covered) { if (covered) devices.close() }
    val ref = state.controls?.takeIf { mine && !covered }

    // Closed: on the button, or where the page had the focus where the button
    // is gone - unless another page took the controls' place.
    var opened by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(ref == null) {
        if (ref != null) {
            opened = page
            return@LaunchedEffect
        }
        if (opened == null || opened != page) return@LaunchedEffect
        opened = null
        if (frame.line != null && requestSoon(frame.button)) return@LaunchedEffect
        if (memory.last?.takesFocus() != true) requestSoon(frame.rest)
    }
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
    var loaded by remember { mutableStateOf<Pair<List<Any?>, RemoteTitle>?>(null) }
    val titleKey = listOf(account, playing?.itemId, playing?.extraId, device.can)
    val connected = state.downAtMs == null
    LaunchedEffect(titleKey, connected, blank) {
        if (blank || playing == null) return@LaunchedEffect
        val title = loadRemoteTitle(
            api = container.chinoApi,
            playing = playing,
            can = device.can.toSet(),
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
        loaded = titleKey to title
    }
    val title = loaded?.takeIf { it.first == titleKey }?.second ?: RemoteTitle()
    val poster by produceState<String?>(null, account, playing?.itemId, blank) {
        value = null
        val id = playing?.itemId ?: return@produceState
        val token = withContext(Dispatchers.IO) { runCatching { container.streamTokenManager.valid() }.getOrDefault("") }
        if (token.isNotEmpty()) value = "${container.baseUrl}/v1/items/$id/poster?stream=$token"
    }

    // The place is counted on between two reports.
    var now by remember { mutableStateOf(android.os.SystemClock.elapsedRealtime()) }
    LaunchedEffect(playing?.state) {
        now = android.os.SystemClock.elapsedRealtime()
        while (playing?.state == "playing") {
            delay(500)
            now = android.os.SystemClock.elapsedRealtime()
        }
    }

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
