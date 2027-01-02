package cloud.nalet.chino.tv.data.devices

import android.os.SystemClock
import android.view.KeyEvent
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.CopyOnWriteArrayList

/** How long the look at a title to start may take. */
internal const val TITLE_LOOK_MS = 5_000L

/** The keys that change how loud the TV is: a start under way leaves them be. */
internal val VOLUME_KEYS = setOf(
    KeyEvent.KEYCODE_VOLUME_UP,
    KeyEvent.KEYCODE_VOLUME_DOWN,
    KeyEvent.KEYCODE_VOLUME_MUTE,
    KeyEvent.KEYCODE_MUTE,
)

/** The title a player shows and where that stands. [paused]: not meant to
 *  play. */
data class Stands(val itemId: String, val extraId: String?, val positionMs: Long, val paused: Boolean)

/** A player's screen that is up: it does what is asked, as the TV's own remote
 *  would. */
fun interface AskedPlayer {
    /** Called on the main thread. Null where the ask is [late] by the time it
     *  would be done: then it is neither done nor answered. Whoever waits for
     *  something before doing it asks [late] again after. */
    suspend fun obey(ask: DeviceAsk, late: () -> Boolean): AskAnswer?

    /** The account it plays for. */
    suspend fun account(): String? = null

    /** Null while it shows no title, or doesn't know its place yet. */
    fun stands(): Stands? = null

    /** Its stream was stopped: nothing starts it again. */
    fun ended(): Boolean = false

    /** Saves [stands] as the title's place; waited for a second at most. */
    suspend fun save(stands: Stands) {}

    /** Another device takes the title over at [stands]: it is paused, its place
     *  saved, and nothing is said or saved of it after that. Its play session
     *  is let go of, not ended: the server ends it. */
    suspend fun giveUp(stands: Stands) {}

    /** The player is left without a word. */
    fun leave() {}

    /** Another player takes its place: its play session ends now, ahead of the
     *  next one's opening. */
    fun vacate() {}
}

/** The app's pages, as a start works them. */
internal fun interface StartPages {
    /** Opens the player that carries [order] out, in the place of the one that
     *  is there; the call that takes it back, or null where no player may be
     *  opened now. [stands]: where that one stands, null where it doesn't know.
     *  [ended]: its stream was stopped, and nothing starts it again. */
    fun open(order: StartOrder, stands: Stands?, ended: Boolean): (() -> Unit)?
}

/** How long a title chosen on this TV may take to start. */
internal const val LOCAL_START_MS = 20_000L

/**
 * The players on the screen, and the start of a title under way: where the asks
 * of the person's other devices are done. The player that came last is the one
 * asked. All of it on the main thread.
 *
 * [now]: a clock that runs on while the TV sleeps. For a `start`: whether one
 * may be begun now for an account - the app is in front, and it is signed in
 * ([mayStart]) - and why the account can't have the title ([look], null where
 * it can).
 */
class AskedPlayers(
    private val now: () -> Long = { SystemClock.elapsedRealtime() },
    private val mayStart: (account: String) -> Boolean = { false },
    private val look: suspend (StartWish) -> String? = { null },
    /** This TV's player has handed the title over, and closes. */
    private val handedOver: (itemId: String) -> Unit = {},
) {
    private val players = CopyOnWriteArrayList<AskedPlayer>()

    fun take(player: AskedPlayer) {
        players.remove(player)
        players.add(player)
    }

    fun leave(player: AskedPlayer) {
        players.remove(player)
    }

    val current: AskedPlayer? get() = players.lastOrNull()

    /** Set while the app's pages are there. */
    internal var pages: StartPages? = null

    /** The start under way. */
    internal var starting: StartOrder? = null
        private set

    /** The keys a start took as they went down: their release is its too. */
    private val taken = mutableSetOf<Int>()

    /**
     * A key of the TV's own remote: true where a start under way takes it. Any
     * but the volume's ends one before its take, and does nothing else; after
     * the take none does anything until the title plays, for as long as the
     * start's own time at most. A key held since before the start does
     * nothing either - its repeats and its release would work the player the
     * start opened - and ends nothing.
     */
    fun takesKey(code: Int, down: Boolean, repeat: Int): Boolean {
        if (code in VOLUME_KEYS) return false
        val order = starting?.takeIf { it.over?.done != true && now() < it.untilMs }
        if (!down) return taken.remove(code) || order != null
        if (repeat > 0) {
            // Its release is the start's too, however late it comes.
            if (order != null) taken.add(code)
            return code in taken
        }
        if (order == null) {
            taken.remove(code)
            return false
        }
        order.press()
        taken.add(code)
        return true
    }

    /** The app left the front: a start that has not taken anything over yet
     *  ends. */
    fun putAway() {
        starting?.putAway()
    }

    /** [ask], of a connection of [account]'s: the answer, or null where it gets
     *  none. */
    suspend fun obey(ask: DeviceAsk, account: String, late: () -> Boolean): AskAnswer? {
        if (late()) return null
        if (ask.what == "start") return start(ask, account)
        val order = starting
        if (order != null) {
            // While a title is started here, every other ask but stop waits for
            // its turn and gets none.
            if (ask.what != "stop") return AskAnswer.NOT_NOW
            if (!order.taken) {
                order.stop()
                return AskAnswer.done()
            }
            // Taken over, the title is this TV's: an ordinary stop, once it is
            // up.
            order.result()
            if (late()) return null
        }
        val player = current ?: return AskAnswer.NOT_NOW
        return if (ask.what == "handover") handOver(ask, player, account) else player.obey(ask, late)
    }

    /** Another device takes this one's title over: only the one it names, a
     *  dialog over it or not. The state from before the pause. */
    private suspend fun handOver(ask: DeviceAsk, player: AskedPlayer, account: String): AskAnswer {
        if (player.account() != account) return AskAnswer.NOT_NOW
        val stands = player.stands() ?: return AskAnswer.NOT_NOW
        if (ask.itemId != stands.itemId || ask.extraId != stands.extraId) return AskAnswer.NOT_NOW
        player.giveUp(stands)
        leave(player)
        handedOver(stands.itemId)
        player.leave()
        return AskAnswer.done(if (stands.paused) "paused" else "playing", (stands.positionMs / 1000).toInt())
    }

    /** A title another device starts here. Nothing here is left before it is
     *  known that the account can have it, and where nothing comes of it what
     *  was here is here again. */
    private suspend fun start(ask: DeviceAsk, account: String): AskAnswer? {
        if (starting != null || !mayStart(account)) return AskAnswer.NOT_NOW
        val wish = startWish(ask) ?: return AskAnswer.refused("cannot_play")
        val until = ask.endsAtMs ?: return null
        val from = ask.from?.takeIf { it.isNotBlank() }.orEmpty()
        return carry(wish, account, from, until)
    }

    /** A title the person moves to this TV on the TV itself: as another
     *  device's start. Null where they ended it themself. */
    internal suspend fun startHere(wish: StartWish, account: String): AskAnswer? {
        if (starting != null || !mayStart(account)) return AskAnswer.NOT_NOW
        return carry(wish.copy(local = true), account, "", now() + LOCAL_START_MS)
    }

    private suspend fun carry(wish: StartWish, account: String, from: String, until: Long): AskAnswer? {
        return coroutineScope {
            val order = StartOrder(wish, from, until, now, this) { mayStart(account) }
            starting = order
            try {
                withTimeoutOrNull(TITLE_LOOK_MS) { look(wish).also { why -> if (why != null) order.fail(why) } ?: "" }
                    ?: order.fail("not_now")
                val here = current?.takeIf { order.over == null }?.takeIf { it.account() == account }
                val ended = here?.ended() == true
                val stands = here?.stands()?.also { here.save(it) }
                if (!mayStart(account)) order.fail("not_now")
                val back = if (order.over == null) pages?.open(order, stands, ended) else null
                if (back == null) order.fail("not_now") else here?.vacate()
                val answer = order.result()
                if (!answer.done) back?.invoke()
                answer.takeUnless { order.endedHere }
            } finally {
                order.fail("not_now")
                starting = null
            }
        }
    }
}
