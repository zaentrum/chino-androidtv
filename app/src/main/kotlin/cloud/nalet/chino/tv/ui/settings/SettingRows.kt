package cloud.nalet.chino.tv.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import cloud.nalet.chino.tv.data.auth.Account
import cloud.nalet.chino.tv.ui.auth.Avatar
import cloud.nalet.chino.tv.ui.theme.ChinoAccent
import cloud.nalet.chino.tv.ui.theme.ChinoBg
import cloud.nalet.chino.tv.ui.theme.ChinoBorderControl
import cloud.nalet.chino.tv.ui.theme.ChinoDim
import cloud.nalet.chino.tv.ui.theme.ChinoFg
import cloud.nalet.chino.tv.ui.theme.ChinoFocus
import cloud.nalet.chino.tv.ui.theme.ChinoMonoFamily
import cloud.nalet.chino.tv.ui.theme.ChinoMuted
import cloud.nalet.chino.tv.ui.theme.ChinoText
import cloud.nalet.chino.tv.ui.theme.ChoiceMenu
import cloud.nalet.chino.tv.ui.theme.ChoiceRow
import cloud.nalet.chino.tv.ui.theme.FocusKind
import cloud.nalet.chino.tv.ui.theme.ItemFocus
import cloud.nalet.chino.tv.ui.theme.focusStyle
import cloud.nalet.chino.tv.ui.theme.rememberItemFocus
import cloud.nalet.chino.tv.ui.theme.scrim
import com.composables.icons.lucide.ChevronDown
import com.composables.icons.lucide.ChevronRight
import com.composables.icons.lucide.Lucide

/*
 * Settings' rows on a TV (section 16.3.4, figure 16.11): larger rows in the
 * focus style, a name and its value or state, no text under any of them. A
 * row's text and a control's edge start 16 dp in from the group's heading.
 */

/** How far a row sits in from its group's sides. A focused row grows (1 %
 *  each side) a little past them, its ring clear of its text. */
private val ROW_INSET = 4.dp

/** A row's own padding beside its text: with [ROW_INSET], 16 dp. */
private val ROW_PADDING = 12.dp

private val ROW_HEIGHT = 48.dp

/** A row that takes the focus and OK: [onOpen] once per press - a held OK
 *  repeats its key-down - and for a tap or a screen reader. One focus target,
 *  so the page's reading order holds wherever the focus came from. */
private fun Modifier.pressable(focusRequester: FocusRequester?, onOpen: () -> Unit): Modifier =
    then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
        .onPreviewKeyEvent { e ->
            val ok = e.nativeKeyEvent.keyCode == android.view.KeyEvent.KEYCODE_DPAD_CENTER ||
                e.nativeKeyEvent.keyCode == android.view.KeyEvent.KEYCODE_ENTER
            if (ok && e.type == KeyEventType.KeyDown && e.nativeKeyEvent.repeatCount == 0) {
                onOpen(); true
            } else ok
        }
        .clickable(onClick = onOpen)

/**
 * An on or off setting (change 16.C35): its name, the design system's switch
 * at the right end of the same line, the whole line taking the press. While
 * it is [busy] it shows its choice and takes no press; it keeps the focus.
 */
@Composable
internal fun SwitchRow(
    label: String,
    value: Boolean,
    onChange: (Boolean) -> Unit,
    /** Before its focus target: its place in the page's reading order. */
    modifier: Modifier = Modifier,
    busy: Boolean = false,
    focus: ItemFocus = rememberItemFocus(),
) {
    Row(
        modifier = modifier
            .padding(horizontal = ROW_INSET)
            .fillMaxWidth()
            .focusStyle(focus, FocusKind.Row, surface = Color.Transparent)
            .semantics(mergeDescendants = true) {
                role = Role.Switch
                toggleableState = ToggleableState(value)
            }
            .pressable(null) { if (!busy) onChange(!value) }
            .heightIn(min = ROW_HEIGHT)
            .padding(horizontal = ROW_PADDING),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            text = label,
            color = ChinoFocus.title(ChinoText, focus.focused),
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f),
        )
        SwitchMark(value)
    }
}

/** The design system's switch, as large as a TV needs it: square, filled in
 *  the accent blue with its knob at the right when on; outlined, its knob
 *  grey at the left when off. */
@Composable
private fun SwitchMark(on: Boolean) {
    Box(
        modifier = Modifier
            .size(width = 44.dp, height = 24.dp)
            .background(if (on) ChinoAccent else Color.Transparent, RectangleShape)
            .border(1.dp, if (on) ChinoAccent else ChinoBorderControl, RectangleShape)
            .padding(4.dp),
        contentAlignment = if (on) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        Box(Modifier.size(16.dp).background(if (on) ChinoBg else ChinoDim, RectangleShape))
    }
}

/**
 * A setting that takes one of several values: the design system's select, its
 * [label] over its box, the [value] in the box. The box takes the focus and
 * OK opens its list ([SelectList]); [width], where the box is not the group's
 * whole width.
 */
@Composable
internal fun SelectSetting(
    label: String,
    value: String,
    onOpen: () -> Unit,
    /** Before its focus target: its place in the page's reading order. */
    modifier: Modifier = Modifier,
    width: Dp? = null,
    focus: ItemFocus = rememberItemFocus(),
    /** Takes the focus back when its list closes. */
    focusRequester: FocusRequester? = null,
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = ROW_INSET + ROW_PADDING, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        // Said once: the box carries the name for a screen reader.
        Text(
            text = label,
            color = ChinoText,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.clearAndSetSemantics {},
        )
        Row(
            modifier = modifier
                .then(if (width != null) Modifier.width(width) else Modifier.fillMaxWidth())
                .focusStyle(focus, FocusKind.Row, surface = Color.Transparent)
                .semantics(mergeDescendants = true) {
                    contentDescription = label
                    role = Role.DropdownList
                }
                .pressable(focusRequester, onOpen)
                .border(1.dp, ChinoBorderControl, RectangleShape)
                .heightIn(min = ROW_HEIGHT)
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                text = value,
                color = ChinoFocus.title(ChinoText, focus.focused),
                fontFamily = ChinoMonoFamily,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Icon(
                imageVector = Lucide.ChevronDown,
                contentDescription = null,
                tint = ChinoAccent,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

/**
 * A select's list on a TV (change 16.C2): over the page, in the look of the
 * player's menus (ChoiceMenu), [header] the setting's name in lowercase, the
 * value set picked and focused first; OK picks and closes, BACK closes.
 */
@Composable
internal fun SelectList(
    header: String,
    choices: List<LanguageChoice>,
    value: String,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    BackHandler { onDismiss() }
    val picked = chosenLanguage(choices, value)?.code ?: choices.first().code
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focusRequester.requestFocus() } }
    Box(
        modifier = Modifier.fillMaxSize().scrim(),
        contentAlignment = Alignment.Center,
    ) {
        ChoiceMenu(header = header, minWidth = 360.dp, maxHeight = 440.dp) {
            choices.forEach { choice ->
                ChoiceRow(
                    label = choice.name,
                    selected = choice.code == picked,
                    focusRequester = focusRequester.takeIf { choice.code == picked },
                    onClick = { onPick(choice.code) },
                )
            }
        }
    }
}

/** A fact of the page: its [name] and its [value], nothing to press. One
 *  stop for a screen reader. */
@Composable
internal fun ValueRow(name: String, value: String) {
    Row(
        modifier = Modifier
            .padding(horizontal = ROW_INSET)
            .fillMaxWidth()
            .semantics(mergeDescendants = true) {}
            .heightIn(min = 40.dp)
            .padding(horizontal = ROW_PADDING),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(text = name, color = ChinoText, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
        Text(text = value, color = ChinoMuted, fontFamily = ChinoMonoFamily, fontSize = 14.sp)
    }
}

/** A row that opens a page: its name and a chevron. */
@Composable
internal fun LinkRow(
    label: String,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
    focus: ItemFocus = rememberItemFocus(),
) {
    Row(
        modifier = modifier
            .padding(horizontal = ROW_INSET)
            .fillMaxWidth()
            .focusStyle(focus, FocusKind.Row, surface = Color.Transparent)
            .semantics(mergeDescendants = true) { role = Role.Button }
            .pressable(null, onOpen)
            .heightIn(min = ROW_HEIGHT)
            .padding(horizontal = ROW_PADDING),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            text = label,
            color = ChinoFocus.title(ChinoText, focus.focused),
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f),
        )
        Chevron(focus.focused)
    }
}

/** The account group's first row (change 16.C13): who is signed in, which
 *  opens the account page. */
@Composable
internal fun AccountRow(
    account: Account?,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
    focus: ItemFocus = rememberItemFocus(),
) {
    val name = account?.displayName ?: "account"
    val email = account?.email.orEmpty()
    Row(
        modifier = modifier
            .padding(horizontal = ROW_INSET)
            .fillMaxWidth()
            .focusStyle(focus, FocusKind.Row, surface = Color.Transparent)
            .semantics(mergeDescendants = true) { role = Role.Button }
            .pressable(null, onOpen)
            .heightIn(min = 64.dp)
            .padding(horizontal = ROW_PADDING, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // The name beside it says who: the initials say nothing more.
        Box(Modifier.clearAndSetSemantics {}) { Avatar(displayName = name, email = email, size = 40.dp) }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = name,
                color = ChinoFocus.title(ChinoFg, focus.focused),
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (email.isNotBlank() && email != name) {
                Text(
                    text = email,
                    color = ChinoFocus.text(ChinoMuted, focus.focused),
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Chevron(focus.focused)
    }
}

@Composable
private fun Chevron(focused: Boolean) {
    Icon(
        imageVector = Lucide.ChevronRight,
        contentDescription = null,
        tint = ChinoFocus.text(ChinoMuted, focused),
        modifier = Modifier.size(18.dp),
    )
}
