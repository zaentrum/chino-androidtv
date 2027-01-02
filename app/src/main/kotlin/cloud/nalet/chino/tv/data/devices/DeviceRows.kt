package cloud.nalet.chino.tv.data.devices

/*
 * What a row of the list of devices does (casting.md 14.7.3 and 14.7.7). Pure:
 * DeviceRowsTest runs it on the JVM.
 */

/** Whether a title can be started on it now. [moves]: the server starts titles
 *  on devices and moves them there. */
internal fun OtherDevice.canStart(moves: Boolean): Boolean = moves && connected && "start" in can

/** Whether what plays can go to another device: the server says which title and
 *  which stream it is. */
internal val DevicePlaying.movable: Boolean get() = itemId != null && !session.isNullOrEmpty()

/** What choosing a row of the list does; a row that does nothing is no
 *  button. */
internal enum class RowDoes {
    /** The button and the controls turn to it: it plays another title. */
    Turn,

    /** The title moves there. */
    Move,

    /** It is chosen: the next title starts on it. */
    Choose,

    /** This TV's row: the title moves here. */
    Here,

    /** This TV's row: the choice ends. */
    Unchoose,
}

/** The list as it is open. [about]: the device the controls, or the button, are
 *  about; null in a player. [chosen]: the device the person chose. [inPlayer]:
 *  the title that moves is the one that plays on this TV. */
internal data class ListCase(val about: OtherDevice?, val chosen: String?, val inPlayer: Boolean = false)

/** What choosing the row of [device] does. */
internal fun rowDoes(device: OtherDevice, list: ListCase, moves: Boolean): RowDoes? {
    val about = list.about
    return when {
        device.ref == about?.ref -> null
        // A player has no controls to turn: the row only shows what plays there.
        device.playing != null -> RowDoes.Turn.takeUnless { list.inPlayer }
        !device.canStart(moves) -> null
        list.inPlayer -> RowDoes.Move
        // While a title plays it moves, where it can.
        about?.playing != null -> RowDoes.Move.takeIf { about.playing.movable }
        else -> RowDoes.Choose.takeUnless { device.ref == list.chosen }
    }
}

/** What choosing this TV's own row does. */
internal fun thisRowDoes(list: ListCase, moves: Boolean): RowDoes? = when {
    list.inPlayer -> null
    moves && list.about?.playing?.movable == true -> RowDoes.Here
    moves && list.chosen != null -> RowDoes.Unchoose
    else -> null
}

/** The line under a title page's buttons: the device, and whether a title is
 *  on its way to it. */
internal data class PageLine(val name: String?, val loading: Boolean)

/** What a title's page says: the device a title is on its way to, else the
 *  chosen one where it can start a title. */
internal fun RemoteState.pageLine(): PageLine? {
    starting?.let { return PageLine(it.name, loading = true) }
    val device = chosen?.takeIf { told }?.let { devices[it]?.device } ?: return null
    return PageLine(device.name, loading = false).takeIf { device.canStart(moves) }
}

/** Whether a player offers the list: another device is there that can start a
 *  title. */
internal fun offersDevices(devices: Collection<OtherDevice>, moves: Boolean): Boolean =
    devices.any { it.canStart(moves) }

/** What a row means as it is pressed, the title that would move with it: [ref]
 *  null is this TV's own. */
internal data class RowMeans(val does: RowDoes, val ref: String?, val about: String? = null, val title: String? = null)

/** What pressing the row of [device], null: this TV's own, means now. */
internal fun rowMeans(device: OtherDevice?, list: ListCase, moves: Boolean): RowMeans? {
    val does = (if (device == null) thisRowDoes(list, moves) else rowDoes(device, list, moves)) ?: return null
    val moving = list.about.takeIf { does == RowDoes.Move || does == RowDoes.Here }
    return RowMeans(does, device?.ref, moving?.ref, moving?.playing?.titleKey)
}
