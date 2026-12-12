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
import cloud.nalet.chino.tv.data.addons.valuesOfRoute
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * 19.C16: where an addon's card goes on a TV - a library title opens its
 * own title page, and a page for one thing of the same addon opens that
 * page with the values that opened it, each over the screen that shows the
 * card.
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
                composable(
                    Routes.ADDON_PAGE,
                    arguments = listOf(
                        navArgument("addon") { type = NavType.StringType },
                        navArgument("key") { type = NavType.StringType },
                        navArgument("with") {
                            type = NavType.StringType
                            defaultValue = ""
                        },
                    ),
                ) {}
            }
        }
        compose.waitForIdle()
    }

    @Test
    fun aLibraryTitleOpensItsPageOverTheScreen() {
        show()
        val go = NavigationGo(nav)
        assertTrue(go.goes(Leads.Title("sintel")))
        compose.runOnIdle { go.go(Leads.Title("sintel")) }
        compose.runOnIdle {
            assertEquals(Routes.DETAIL, nav.currentDestination?.route)
            assertEquals("sintel", nav.currentBackStackEntry?.arguments?.getString("itemId"))
            assertEquals("over the screen that shows the card", Routes.SEARCH, nav.previousBackStackEntry?.destination?.route)
        }
    }

    @Test
    fun aPageOfTheAddonOpensWithTheValuesThatOpenedItOverTheScreen() {
        show()
        val go = NavigationGo(nav)
        // Values as a page for one thing may be handed them: a space, an
        // ampersand, an equals sign, a slash, a question mark, a letter
        // beyond ASCII.
        val values = mapOf("title" to "glass half & more = 1/2?", "kind" to "série")
        val page = Leads.Page(AddonRoute("requests", "title", values))
        assertTrue(go.goes(page))
        compose.runOnIdle { go.go(page) }
        compose.runOnIdle {
            val entry = nav.currentBackStackEntry
            assertEquals(Routes.ADDON_PAGE, entry?.destination?.route)
            assertEquals("requests", entry?.arguments?.getString("addon"))
            assertEquals("title", entry?.arguments?.getString("key"))
            assertEquals(values, valuesOfRoute(entry?.arguments?.getString("with").orEmpty()))
            assertEquals("over the screen that shows the card", Routes.SEARCH, nav.previousBackStackEntry?.destination?.route)
        }
        // A page of the addon's own is opened with no values.
        compose.runOnIdle { go.go(Leads.Page(AddonRoute("requests", "discover"))) }
        compose.runOnIdle {
            val entry = nav.currentBackStackEntry
            assertEquals("discover", entry?.arguments?.getString("key"))
            assertEquals(emptyMap<String, String>(), valuesOfRoute(entry?.arguments?.getString("with").orEmpty()))
        }
    }

    @Test
    fun aPageOpensWithItsAddonAsTheServerNamesItWhateverItHolds() {
        show()
        val go = NavigationGo(nav)
        // A space and a slash in the addon's name are its own, not the
        // route's.
        compose.runOnIdle { go.go(Leads.Page(AddonRoute("media requests/2", "discover"))) }
        compose.runOnIdle {
            val entry = nav.currentBackStackEntry
            assertEquals(Routes.ADDON_PAGE, entry?.destination?.route)
            assertEquals("media requests/2", entry?.arguments?.getString("addon"))
            assertEquals("discover", entry?.arguments?.getString("key"))
        }
    }
}
