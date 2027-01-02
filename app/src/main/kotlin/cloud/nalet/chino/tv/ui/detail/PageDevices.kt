package cloud.nalet.chino.tv.ui.detail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import cloud.nalet.chino.tv.data.AppContainer
import cloud.nalet.chino.tv.data.devices.PagePress
import cloud.nalet.chino.tv.data.devices.pageLine
import cloud.nalet.chino.tv.ui.devices.ownTracks
import cloud.nalet.chino.tv.ui.devices.statusLine
import cloud.nalet.chino.tv.ui.theme.ChinoMuted
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.MonitorSmartphone

/** **play**, **resume** and **start over** of a title's page. */
internal const val PAGE_PLAY = "play"
internal const val PAGE_START_OVER = "start over"
internal const val PAGE_EPISODE = "episode"

/** What a title's page shows and does of the chosen device (casting.md
 *  14.7.3). */
data class PageDevices(
    /** "ready on …" or "loading on …" under the buttons. */
    val line: String? = null,
    /** The press that waits: for the device, or first for the server's list. */
    val waiting: PagePress? = null,
    /** [waiting] is for the server's list: back, or another press, ends it
     *  ([stopWaiting]). */
    val awaitingList: Boolean = false,
    val stopWaiting: () -> Unit = {},
    /** True: not to be started here now - the chosen device has the title, or
     *  the server's list is waited for, after which [here] may run. False: it
     *  starts here. */
    val start: (press: PagePress, here: () -> Unit) -> Boolean = { _, _ -> false },
)

/** A title page's part of the chosen device, for the account that is signed
 *  in; [account] null, or another's list: every press starts here. */
@Composable
internal fun pageDevices(container: AppContainer, account: String?): PageDevices {
    val state by container.remoteDevices.state.collectAsState()
    val context = LocalContext.current.applicationContext
    if (account == null || state.account != account) return PageDevices()
    val line = state.pageLine()?.let {
        statusLine(it.name, connected = true, state = if (it.loading) "loading" else "ready")
    }
    return PageDevices(
        line = line,
        waiting = state.waiting,
        awaitingList = state.awaitingList,
        stopWaiting = container.remoteDevices::stopWaiting,
    ) { press, here ->
        container.remoteDevices.startsOnChosen(press, { ownTracks(container, account, context, it) }, here)
    }
}

/** The line under the page's buttons: to read, never focused, and said as it
 *  appears. */
@Composable
internal fun DeviceLine(line: String, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(Lucide.MonitorSmartphone, contentDescription = null, tint = ChinoMuted, modifier = Modifier.size(16.dp))
        Text(
            text = line,
            color = ChinoMuted,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
