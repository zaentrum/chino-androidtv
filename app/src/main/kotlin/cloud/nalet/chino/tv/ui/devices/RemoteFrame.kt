package cloud.nalet.chino.tv.ui.devices

import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import cloud.nalet.chino.tv.R
import cloud.nalet.chino.tv.ui.theme.ChinoAccent
import cloud.nalet.chino.tv.ui.theme.ChinoBorder
import cloud.nalet.chino.tv.ui.theme.ChinoFocus
import cloud.nalet.chino.tv.ui.theme.ChinoFg
import cloud.nalet.chino.tv.ui.theme.ChinoSurface
import cloud.nalet.chino.tv.ui.theme.ChinoText
import cloud.nalet.chino.tv.ui.theme.FocusKind
import cloud.nalet.chino.tv.ui.theme.LocalFocusMemory
import cloud.nalet.chino.tv.ui.theme.focusStyle
import cloud.nalet.chino.tv.ui.theme.rememberItemFocus
import cloud.nalet.chino.tv.ui.theme.tvDp
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.MonitorSmartphone

/*
 * The one thing the frame shows of the person's other devices (specification
 * 14.7.5, figure 14.18): a button while something plays on one of them.
 */

/** What the button says: the title as told, with its code, and what it does
 *  and where. Without a title told, that line alone. [list]: it opens the list,
 *  not a device's controls. */
internal data class ElsewhereLine(val ref: String, val title: String?, val status: String, val list: Boolean = false)

/** What the top bar of every page takes the button from. */
@Stable
internal class RemoteFrame {
    /** Null while nothing plays elsewhere: then there is no button. */
    var line: ElsewhereLine? by mutableStateOf(null)
    var open: (ref: String) -> Unit = {}

    /** The button of the page that shows. */
    val button = FocusRequester()

    /** The bell of the page that shows, the avatar where there is none: where
     *  the focus is when the button goes while it has it. */
    val rest = FocusRequester()

    /** The search field of the page that shows: the page's own first place is
     *  the one below it. */
    val first = FocusRequester()

    /** Whether the button has the focus. */
    var buttonFocused = false

    /** Whether the controls or the list, opened from the button, are over the
     *  page. */
    var over = false
}

internal val LocalRemoteFrame = staticCompositionLocalOf<RemoteFrame?> { null }

private val BUTTON_WIDTH = tvDp(248f)
private val BUTTON_HEIGHT = 50.dp

@Composable
internal fun ElsewhereButton(line: ElsewhereLine, onClick: () -> Unit, modifier: Modifier = Modifier) {
    // It is not where the page had the focus.
    CompositionLocalProvider(LocalFocusMemory provides null) {
        val focus = rememberItemFocus()
        val devices = stringResource(R.string.remote_devices)
        Row(
            modifier = modifier
                .widthIn(max = BUTTON_WIDTH)
                .heightIn(min = BUTTON_HEIGHT)
                .focusStyle(focus, FocusKind.Control, surface = ChinoSurface)
                .border(1.dp, ChinoBorder, RectangleShape)
                .onOk(onClick)
                .focusable()
                .semantics(mergeDescendants = true) {
                    role = Role.Button
                    onClick { onClick(); true }
                }
                .padding(horizontal = 14.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                imageVector = Lucide.MonitorSmartphone,
                contentDescription = devices,
                tint = ChinoAccent,
                modifier = Modifier.size(24.dp),
            )
            Column {
                line.title?.let {
                    Text(
                        text = it,
                        color = ChinoFg,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    text = line.status,
                    color = ChinoFocus.text(ChinoText, focus.focused),
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
