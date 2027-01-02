package cloud.nalet.chino.tv.ui.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import cloud.nalet.chino.tv.data.devices.RemoteState
import cloud.nalet.chino.tv.data.devices.offersDevices
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/*
 * The player's button **devices** (casting.md 14.7.7): the list, and a row that
 * takes this title away. The player plays on until the server asks it to hand
 * the title over.
 */

/** What a player shows of the devices. [offered]: the button is there.
 *  [loadingOn]: this title is on its way to the device named so. */
internal data class PlayerDevicesShown(val offered: Boolean = false, val moving: Boolean = false, val loadingOn: String? = null)

/** What the player of [itemId], or of its extra, shows of [this] list. */
internal fun RemoteState.inPlayer(itemId: String, extraId: String?): PlayerDevicesShown {
    val leaving = starting?.takeIf { it.leaving.itemId == itemId && it.leaving.extraId == extraId }
    return PlayerDevicesShown(
        offered = told && offersDevices(devices.values.map { it.device }, moves),
        moving = leaving != null,
        loadingOn = leaving?.name,
    )
}

/** [inPlayer] of the list as it changes: the player is drawn again only as
 *  what it shows changes. */
@Composable
internal fun playerDevices(state: Flow<RemoteState>, now: RemoteState, itemId: String, extraId: String?): PlayerDevicesShown {
    val shown = remember(state, itemId, extraId) { state.map { it.inPlayer(itemId, extraId) }.distinctUntilChanged() }
    val value by produceState(now.inPlayer(itemId, extraId), shown) { shown.collect { value = it } }
    return value
}
