package cloud.nalet.chino.tv.ui.navigation

import androidx.navigation.NavController
import cloud.nalet.chino.tv.data.addons.Leads
import cloud.nalet.chino.tv.ui.addons.AddonGo

/**
 * Where an addon's card or row goes on a TV (docs/chino, addons in the apps,
 * 19.5.3 and 19.5.4), by the app's [navigation]: a library title opens its
 * own title page, and a page for one thing of the same addon opens that
 * page, each over the screen that shows the card, as a card of "more like
 * this" does.
 */
class NavigationGo(private val navigation: NavController) : AddonGo {
    override fun goes(leads: Leads): Boolean = true

    override fun go(leads: Leads) {
        when (leads) {
            is Leads.Title -> navigation.navigate(Routes.detail(leads.id))
            is Leads.Page -> navigation.navigate(Routes.addonPage(leads.route))
        }
    }
}
