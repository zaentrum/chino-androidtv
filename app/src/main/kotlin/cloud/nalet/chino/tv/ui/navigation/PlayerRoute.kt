package cloud.nalet.chino.tv.ui.navigation

import androidx.compose.runtime.Composable
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import cloud.nalet.chino.tv.ui.player.PlayMode
import cloud.nalet.chino.tv.ui.player.PlayerScreen
import cloud.nalet.chino.tv.ui.player.PlayerViewModel

/**
 * The full-screen player of [entry], a title's or a trailer's, and where it
 * leads. A player that is left stays composed while it fades, and what it had
 * going on goes on: from then on it opens no next title, builds no player,
 * and leaves nothing a second time.
 */
@Composable
internal fun PlayerRoute(navController: NavController, entry: NavBackStackEntry, viewModel: PlayerViewModel) {
    val isOnTop = { navController.currentBackStackEntry?.id == entry.id }
    // Auto-chain into the next episode in binge mode so the VM pre-skips its
    // intro. The chrome's prev/next buttons come here too, and can't be told
    // apart: both feel like "the next episode now", so both get the pre-skip.
    val onPlayNext: (String) -> Unit = { nextId ->
        if (isOnTop()) {
            // The next title plays on in the same play session, named in its
            // next beat.
            viewModel.handOn()
            navController.navigate(Routes.player(nextId, fromBinge = true)) {
                popUpTo(Routes.PLAYER) { inclusive = true }
            }
        }
    }
    PlayerScreen(
        viewModel = viewModel,
        onPlayNext = onPlayNext.takeIf { viewModel.mode is PlayMode.Title },
        // The chrome's Home (no persistent rail in the full-screen player):
        // pops the whole player/detail stack and lands on the library root,
        // as the other screens' rail does.
        onHome = {
            navController.navigate(Routes.LIBRARY) {
                popUpTo(Routes.LIBRARY) { inclusive = true }
            }
        },
        // The remote's Stop, and a trailer's end.
        onClose = { if (isOnTop()) navController.popBackStack() },
        isOnTop = isOnTop,
    )
}
