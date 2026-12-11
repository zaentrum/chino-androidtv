package cloud.nalet.chino.tv.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.background
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import cloud.nalet.chino.tv.data.addons.ADDONS
import cloud.nalet.chino.tv.data.addons.ADDONS_SENTENCE
import cloud.nalet.chino.tv.data.addons.AddonAdds
import cloud.nalet.chino.tv.data.addons.addonsGroup
import cloud.nalet.chino.tv.data.addons.addsText
import cloud.nalet.chino.tv.ui.addons.contributionsView
import cloud.nalet.chino.tv.ui.theme.ChinoFg
import cloud.nalet.chino.tv.ui.theme.ChinoMuted
import cloud.nalet.chino.tv.ui.theme.ChinoText

/**
 * What the server's addons add to the app (docs/chino, addons in the apps,
 * 19.10, figure 19.21): the group **addons**, with 19.13's sentence, last in
 * settings - where **about** follows once the TV has one (chapter 16) -
 * there while the person's list names a contribution. The list is the one
 * the TV shows for the account active, as search, a title's page and
 * **more** read it (data/addons/ServerAdds.kt). [modifier] is the group's.
 */
@Composable
internal fun AddonsGroup(modifier: Modifier = Modifier) {
    val rows = addonsGroup(contributionsView().contributions) ?: return
    AddonsRows(rows, modifier)
}

/**
 * The group's heading, its sentence under it, and [rows] in the box settings'
 * groups have: each addon by its name, what it adds under it ("search · a
 * title's page · pages"), in the order the list first names them. It holds
 * nothing to press, and the focus passes it by: the page's last controls
 * bring it into view along with themselves (SettingsScreen). A row is one
 * stop for a screen reader, its name then what it adds.
 */
@Composable
internal fun AddonsRows(rows: List<AddonAdds>, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.fillMaxWidth(0.7f),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = ADDONS,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
            color = ChinoFg,
        )
        Text(text = ADDONS_SENTENCE, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface)
                .padding(vertical = 8.dp),
        ) {
            rows.forEach { row ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .semantics(mergeDescendants = true) {}
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    // The addon's name is the list's plain text, shown as text.
                    Text(text = row.name, color = ChinoText, fontWeight = FontWeight.Medium)
                    Text(text = addsText(row.adds), color = ChinoMuted, fontSize = 14.sp)
                }
            }
        }
    }
}
