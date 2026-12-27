package cloud.nalet.chino.tv.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import cloud.nalet.chino.tv.data.addons.ADDONS
import cloud.nalet.chino.tv.data.addons.AddonAdds
import cloud.nalet.chino.tv.data.addons.addonsGroup
import cloud.nalet.chino.tv.data.addons.addsText
import cloud.nalet.chino.tv.ui.addons.contributionsView

/**
 * What the server's addons add to the app (19.10): the group **addons**,
 * before **about**, there while the person's list names a contribution. The
 * list is the one the TV shows for the account active, as search, a title's
 * page and **more** read it (data/addons/ServerAdds.kt). [modifier] is the
 * group's.
 */
@Composable
internal fun AddonsGroup(modifier: Modifier = Modifier) {
    val rows = addonsGroup(contributionsView().contributions) ?: return
    AddonsRows(rows, modifier)
}

/**
 * The group's heading and [rows]: each addon by its name and, as its value,
 * what it adds ("search, a title's page"), in the order the list first names
 * them. It holds nothing to press, and the focus passes it by. A row is one
 * stop for a screen reader, its name then what it adds.
 */
@Composable
internal fun AddonsRows(rows: List<AddonAdds>, modifier: Modifier = Modifier) {
    Section(title = ADDONS, modifier = modifier) {
        rows.forEach { row ->
            // The addon's name is the list's plain text, shown as text.
            ValueRow(name = row.name, value = addsText(row.adds))
        }
    }
}
