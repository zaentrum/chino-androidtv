package cloud.nalet.chino.tv.ui.detail

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import cloud.nalet.chino.tv.data.WrongShown
import cloud.nalet.chino.tv.data.model.WrongState
import cloud.nalet.chino.tv.ui.library.CardAction
import cloud.nalet.chino.tv.ui.library.CardMenuOverlay
import cloud.nalet.chino.tv.ui.library.CardMenuRequest
import cloud.nalet.chino.tv.ui.theme.ChinoButton
import cloud.nalet.chino.tv.ui.theme.ChinoText
import cloud.nalet.chino.tv.ui.theme.StateIcons
import com.composables.icons.lucide.Check
import com.composables.icons.lucide.Flag
import com.composables.icons.lucide.Lucide

/*
 * Wrong movie, wrong show, wrong episode (docs/chino, title actions 6.5.5;
 * 6.C31): the menu button that ends a title's row and an episode's actions,
 * and its menu's one item. A press asks nothing and keeps the menu open; what
 * became of it stands in the item, and nowhere else on the page.
 */

/** What the item calls the title it is about. */
internal enum class WrongKind(val word: String) {
    Movie("wrong movie"),
    Show("wrong show"),
    Episode("wrong episode"),
}

/** The kind of a title of catalogue type [type]; null for one that has no
 *  such item. */
internal fun wrongKind(type: String?): WrongKind? = when (type) {
    "movie" -> WrongKind.Movie
    "series" -> WrongKind.Show
    "episode" -> WrongKind.Episode
    else -> null
}

/** The word after the kind for each state; none where nothing was said. */
private fun stateWord(state: WrongState): String = when (state) {
    WrongState.Reported -> "reported"
    WrongState.Corrected -> "corrected"
    WrongState.Checked -> "checked"
}

/** What a press that didn't arrive says. */
private const val NOT_SENT = "not sent"

/** The item's whole text: "wrong movie", "wrong movie · reported",
 *  "wrong movie · reported · not sent". */
internal fun wrongItemText(kind: WrongKind, shown: WrongShown): String =
    listOfNotNull(kind.word, shown.state?.let(::stateWord), NOT_SENT.takeIf { shown.failed }).joinToString(" · ")

/** What screen readers call the menu's button, and the menu: a title's name,
 *  or an episode's code. */
internal fun moreForName(name: String): String = "more for $name"

/** A menu button pressed: what its menu is about, and the button - where the
 *  menu hangs, and where the focus goes back to. */
internal class WrongMenuTarget(
    val itemId: String,
    val kind: WrongKind,
    val name: String,
    val button: FocusRequester,
    val bounds: () -> Rect,
)

/** The menu button: three small squares, quiet until the focus is on it. */
@Composable
internal fun WrongMenuButton(
    itemId: String,
    kind: WrongKind,
    /** The title's name, or an episode's code. */
    name: String,
    onOpen: (WrongMenuTarget) -> Unit,
    modifier: Modifier = Modifier,
) {
    val requester = remember { FocusRequester() }
    var bounds by remember { mutableStateOf(Rect.Zero) }
    ChinoButton(
        onClick = { onOpen(WrongMenuTarget(itemId, kind, name, requester) { bounds }) },
        modifier = modifier
            .focusRequester(requester)
            .onGloballyPositioned { bounds = it.boundsInWindow() }
            .size(TitleActionLook.Size),
        container = Color.Transparent,
        content = ChinoText,
        contentPadding = PaddingValues(0.dp),
    ) {
        Icon(StateIcons.More, contentDescription = moreForName(name), modifier = Modifier.size(TitleActionLook.IconSize))
    }
}

/** The menu's one item: what [shown] says of a title of [kind], a check where
 *  the word stands as reported and a flag everywhere else. */
internal fun wrongAction(kind: WrongKind, shown: WrongShown, onClick: () -> Unit): CardAction = CardAction(
    icon = if (shown.state == WrongState.Reported) Lucide.Check else Lucide.Flag,
    label = wrongItemText(kind, shown),
    keepsOpen = true,
    onClick = onClick,
)

/** The menu of [target], while there is one: the app's action menu, hanging
 *  under the button, its one item ([wrongAction]). */
@Composable
internal fun WrongMenu(
    target: WrongMenuTarget?,
    shown: WrongShown,
    onPress: (itemId: String) -> Unit,
    onClose: () -> Unit,
) {
    CardMenuOverlay(
        request = target?.let { at ->
            CardMenuRequest(
                title = null,
                actions = listOf(wrongAction(at.kind, shown) { onPress(at.itemId) }),
                opener = at.button,
                name = moreForName(at.name),
                under = at.bounds,
            )
        },
        onClose = onClose,
    )
}
