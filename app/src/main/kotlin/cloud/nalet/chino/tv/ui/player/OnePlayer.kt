package cloud.nalet.chino.tv.ui.player

/**
 * One player at a time (issue 19). A TV may have one hardware decoder for a
 * codec, and it has one audio output: a player built while another still
 * holds them gets what is left, and its sound and picture can stay apart for
 * as long as it plays. And a screen's player was released only as the screen
 * went - after the next screen had started: auto play next opens the next
 * episode on a screen of its own, which built its player while the one
 * before was still up.
 *
 * So every player is built through [next], which releases the one before
 * first. What a screen does of its player as the player goes - its last
 * save, its last report - it hands over with [beforeRelease], so that
 * happens ahead of the release whichever comes first: the screen going
 * ([release]), or the next player's build.
 *
 * One for the app (AppContainer). Main thread, as the players are. Pure:
 * OnePlayerTest changes episode on the JVM.
 */
class OnePlayer {
    private class Turn(val player: Any, val release: () -> Unit) {
        var before: () -> Unit = {}
    }

    /** The player built last, until it is released. */
    private var turn: Turn? = null

    /**
     * The next player: [build] runs once the player before it is released,
     * never while that one still holds the TV's decoders. [release] is how
     * the one built is released, when its turn ends.
     */
    fun <P : Any> next(release: (P) -> Unit, build: () -> P): P {
        end()
        val player = build()
        turn = Turn(player) { release(player) }
        return player
    }

    /**
     * What its screen does of [player] before it is released: [block], once,
     * as the screen goes ([release]) or as the next player is about to be
     * built, where that comes first. At once where [player] is released
     * already.
     */
    fun beforeRelease(player: Any, block: () -> Unit) {
        val held = turn?.takeIf { it.player === player }
        if (held != null) held.before = block else block()
    }

    /** [player]'s screen goes: it is released now, unless the next player's
     *  build has released it already. */
    fun release(player: Any) {
        if (turn?.player === player) end()
    }

    private fun end() {
        val ending = turn ?: return
        turn = null
        try {
            ending.before()
        } finally {
            ending.release()
        }
    }
}
