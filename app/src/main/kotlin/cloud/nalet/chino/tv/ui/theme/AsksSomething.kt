package cloud.nalet.chino.tv.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import cloud.nalet.chino.tv.data.devices.AskingDialogs

/** In a dialog that asks something: no title is started from another device
 *  while it is on the screen ([AskingDialogs]). */
@Composable
fun AsksSomething() {
    DisposableEffect(Unit) {
        val gone = AskingDialogs.shown()
        onDispose { gone() }
    }
}
