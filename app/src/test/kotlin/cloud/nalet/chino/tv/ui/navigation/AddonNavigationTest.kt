package cloud.nalet.chino.tv.ui.navigation

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import cloud.nalet.chino.tv.data.addons.AddonRoute
import cloud.nalet.chino.tv.data.addons.Leads
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * 19.C16: where an addon's card goes on a TV - a library title opens its
 * own title page over the screen that shows the card; a page for one thing
 * of an addon is not one the TV has yet, and such a card goes nowhere.
 */
@RunWith(RobolectricTestRunner::class)
class AddonNavigationTest {
    @get:Rule val compose = createComposeRule()

    private lateinit var nav: NavHostController

    private fun show() {
        compose.setContent {
            nav = rememberNavController()
            NavHost(nav, startDestination = Routes.SEARCH) {
                composable(Routes.SEARCH) {}
                composable(Routes.DETAIL, arguments = listOf(navArgument("itemId") { type = NavType.StringType })) {}
            }
        }
        compose.waitForIdle()
    }

    @Test
    fun aLibraryTitleOpensItsPageOverTheScreenAndAPageOfAnAddonGoesNowhere() {
        show()
        val go = NavigationGo(nav)
        val page = Leads.Page(AddonRoute("requests", "title", mapOf("title" to "glass-half")))
        assertTrue(go.goes(Leads.Title("sintel")))
        assertFalse(go.goes(page))
        compose.runOnIdle { go.go(page) }
        assertEquals(Routes.SEARCH, compose.runOnIdle { nav.currentDestination?.route })
        compose.runOnIdle { go.go(Leads.Title("sintel")) }
        compose.runOnIdle {
            assertEquals(Routes.DETAIL, nav.currentDestination?.route)
            assertEquals("sintel", nav.currentBackStackEntry?.arguments?.getString("itemId"))
            assertEquals("over the screen that shows the card", Routes.SEARCH, nav.previousBackStackEntry?.destination?.route)
        }
    }
}
