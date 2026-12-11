package cloud.nalet.chino.tv.ui.addons

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import cloud.nalet.chino.tv.data.addons.ContentOpen
import cloud.nalet.chino.tv.data.addons.Leads
import cloud.nalet.chino.tv.data.addons.leadsTo

/*
 * What a card or a row of an addon opens on a TV (docs/chino, addons in the
 * apps, 19.5.3 and 19.5.4): a card of a library title opens the app's own
 * title page; one that names a page for one thing of the same addon opens
 * that page, where the person's list names it and the TV has the page; any
 * other opens nothing, and is drawn as a card without an open - OK on it
 * does nothing. In search's groups, in a title's sections and on the pages
 * alike.
 */

/** Goes where an open leads: the app's navigation, or a test's record. */
interface AddonGo {
    /** Whether the TV goes where [leads] leads: false, and the card is drawn
     *  as one without an open. */
    fun goes(leads: Leads): Boolean

    /** Goes where [leads] leads. */
    fun go(leads: Leads)
}

/** The app's way to where an open leads, provided beside the navigation;
 *  null where nothing navigates, so nothing opens. */
val LocalAddonGo = staticCompositionLocalOf<AddonGo?> { null }

/** What an addon's content opens: [onOpen] goes where an open leads, and
 *  [leads] says whether it leads anywhere. */
class AddonOpens(val onOpen: OnOpen, val leads: (ContentOpen) -> Boolean)

/**
 * The opens of [addon]'s content, by the list of the person's contributions
 * as it stands when a card is pressed; null where nothing navigates.
 */
@Composable
fun rememberAddonOpens(addon: String): AddonOpens? {
    val go = LocalAddonGo.current ?: return null
    val list by rememberUpdatedState(contributionsView().contributions)
    return remember(addon, go) {
        AddonOpens(
            onOpen = { open -> leadsTo(open, addon, list)?.takeIf(go::goes)?.let(go::go) },
            leads = { open -> leadsTo(open, addon, list)?.let(go::goes) == true },
        )
    }
}
