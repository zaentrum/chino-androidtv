package cloud.nalet.chino.tv.ui.addons

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.vector.ImageVector
import cloud.nalet.chino.tv.data.addons.pagesInMore
import com.composables.icons.lucide.Boxes
import com.composables.icons.lucide.Clapperboard
import com.composables.icons.lucide.Database
import com.composables.icons.lucide.Download
import com.composables.icons.lucide.FileText
import com.composables.icons.lucide.Gauge
import com.composables.icons.lucide.Globe
import com.composables.icons.lucide.Image
import com.composables.icons.lucide.LayoutGrid
import com.composables.icons.lucide.Library
import com.composables.icons.lucide.ListVideo
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.Music
import com.composables.icons.lucide.Puzzle
import com.composables.icons.lucide.Radar
import com.composables.icons.lucide.Server
import com.composables.icons.lucide.Settings
import com.composables.icons.lucide.Tv
import com.composables.icons.lucide.Users
import com.composables.icons.lucide.Wrench

/*
 * **more**, at the rail's foot (docs/chino, addons in the apps, 19.5.5,
 * figure 19.18): a TV's avatar opens who's watching, so an addon's pages are
 * behind one item of the rail. It is there while the server offers a page,
 * four at the most, and current while **more** or one of the pages shows.
 */

/** The word of the rail's item and of the page it opens (19.13). */
const val MORE = "more"

/** What opens **more**: the NavHost's. None draws no **more**. */
val LocalAddonMore = staticCompositionLocalOf<(() -> Unit)?> { null }

/** Whether the server offers a page now, for the account active: **more**
 *  is on the rail while it does. */
@Composable
fun morePagesOffered(): Boolean = pagesInMore(contributionsView().contributions).isNotEmpty()

/** A palette name as its glyph - the portal's icons, as chino-web draws
 *  them; any other name, or none, is the puzzle. */
fun pageIcon(name: String): ImageVector = when (name) {
    "library" -> Lucide.Library
    "radar" -> Lucide.Radar
    "download" -> Lucide.Download
    "tv" -> Lucide.Tv
    "music" -> Lucide.Music
    "clapperboard" -> Lucide.Clapperboard
    "settings" -> Lucide.Settings
    "layout-grid" -> Lucide.LayoutGrid
    "server" -> Lucide.Server
    "boxes" -> Lucide.Boxes
    "globe" -> Lucide.Globe
    "wrench" -> Lucide.Wrench
    "file-text" -> Lucide.FileText
    "image" -> Lucide.Image
    "list-video" -> Lucide.ListVideo
    "users" -> Lucide.Users
    "gauge" -> Lucide.Gauge
    "database" -> Lucide.Database
    else -> Lucide.Puzzle
}
