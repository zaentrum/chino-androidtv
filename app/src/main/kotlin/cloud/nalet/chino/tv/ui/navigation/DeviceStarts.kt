package cloud.nalet.chino.tv.ui.navigation

import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import cloud.nalet.chino.tv.data.devices.StartOrder
import cloud.nalet.chino.tv.data.devices.StartPages
import cloud.nalet.chino.tv.data.devices.Stands
import cloud.nalet.chino.tv.ui.theme.ShownReturns

/*
 * A title another of the person's devices starts here, as the app's pages take
 * it (14.7.6): the player that carries it out takes the place of the one that
 * is there, or comes over the page, and where nothing comes of it what was
 * here is here again.
 */

/** The screen's note of its opening, kept with its back stack entry. */
private const val OPENED = "opened"

/** No title is started over these: who's watching, signing in, the server, and
 *  the deleting of an account. */
private val NO_START = setOf(Routes.PICKER, Routes.AUTH, Routes.SERVER, Routes.SERVER_CHANGE, Routes.DELETE_ACCOUNT)

/** How a player's screen was opened, where that was not by a button for its
 *  title. */
class PlayerOpening internal constructor(
    /** What it is to carry out. */
    internal val order: StartOrder? = null,
    /** The player it is again, as that one stood when a start took its
     *  place. */
    internal val again: Stands? = null,
    /** It is built paused, wherever it takes its place from. */
    internal val paused: Boolean = false,
) {
    /** The start it was opened for came to nothing, or went with an earlier
     *  process: nothing is started by it. */
    internal val dead: Boolean get() = order?.over?.done == false || (order == null && again == null && !paused)
}

/** The openings of this process. The screen keeps its number alone: one that
 *  the system restores after the process was killed has none here. */
class StartOpenings {
    private var last = 0
    private val kept = mutableMapOf<Int, PlayerOpening>()

    private fun keep(opening: PlayerOpening): Int {
        kept[++last] = opening
        return last
    }

    internal fun note(entry: NavBackStackEntry, opening: PlayerOpening) {
        entry.savedStateHandle[OPENED] = keep(opening)
    }

    /** How [entry]'s screen was opened; null where it was as any other. */
    internal fun of(entry: NavBackStackEntry): PlayerOpening? =
        entry.savedStateHandle.get<Int>(OPENED)?.let { kept[it] ?: PlayerOpening() }

    /** [entry]'s screen is as any other from now on: restored, it opens as its
     *  route says. */
    internal fun settled(entry: NavBackStackEntry) {
        entry.savedStateHandle.remove<Int>(OPENED)
    }
}

/** The app's navigation as a start works it. No screen but the started player
 *  is ever taken away. */
internal class NavStartPages(
    private val nav: NavController,
    private val openings: StartOpenings,
    /** The page's controls: BACK from the started player finds the focus
     *  where it was. */
    private val shown: ShownReturns? = null,
    /** Whether the focus is on the frame's button, or on what opened from it. */
    private val fromButton: () -> Boolean = { false },
) : StartPages {
    override fun open(order: StartOrder, stands: Stands?, ended: Boolean): (() -> Unit)? {
        val entry = nav.currentBackStackEntry ?: return null
        val page = entry.destination.route
        if (page == null || page in NO_START) return null
        // The player that is there is taken; any other page stays under.
        val former = page.takeIf { it == Routes.PLAYER || it == Routes.TRAILER }
        val formerRoute = former?.let { routeOf(entry) }
        val formerOpening = openings.of(entry)
        val wish = order.wish
        shown?.covered(fromButton())
        go(
            wish.extraId?.let { Routes.trailer(wish.itemId, it) } ?: detailStartRoute(wish.itemId, wish.positionSec),
            PlayerOpening(order),
            over = former,
        )
        val opened = nav.currentBackStackEntry?.id
        return {
            if (nav.currentBackStackEntry?.id == opened) {
                if (formerRoute == null || ended || order.stopped) {
                    nav.popBackStack()
                } else {
                    // One that was still loading had no place yet: it is
                    // opened as it was. Where the app was put away it stands:
                    // nothing plays by itself as the person comes back.
                    val again = stands ?: formerOpening?.again
                    val paused = order.away || formerOpening?.paused == true
                    val opening = PlayerOpening(again = again, paused = paused).takeIf { again != null || paused }
                    go(formerRoute, opening, over = nav.currentDestination?.route)
                }
            }
        }
    }

    private fun go(route: String, opening: PlayerOpening?, over: String?) {
        nav.navigate(route) { if (over != null) popUpTo(over) { inclusive = true } }
        if (opening != null) nav.currentBackStackEntry?.let { openings.note(it, opening) }
    }

    /** The route [entry]'s player was opened by. */
    private fun routeOf(entry: NavBackStackEntry): String? {
        val args = entry.arguments ?: return null
        val itemId = args.getString("itemId") ?: return null
        return args.getString("extraId")?.let { Routes.trailer(itemId, it) } ?: Routes.player(
            itemId,
            fromStart = args.getBoolean("fromStart"),
            fromBinge = args.getBoolean("fromBinge"),
            resumeSec = args.getInt("resume"),
        )
    }
}

/** The player of a title started at [positionSec]; none is the title's own
 *  saved place. */
private fun detailStartRoute(itemId: String, positionSec: Int?): String = Routes.player(
    itemId,
    fromStart = positionSec != null && positionSec <= 1,
    resumeSec = positionSec?.takeIf { it > 1 } ?: 0,
)
