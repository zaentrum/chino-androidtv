package cloud.nalet.chino.tv.ui.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Issue 19: at a change of episode no second player is built while the first
 * still holds the TV's decoders. The screens here go as the app's do: auto
 * play next starts the next episode's screen, which builds its player, while
 * the screen before is still up; that one goes afterwards, and its player
 * was released only then.
 */
class OnePlayerTest {
    /** A TV, and what the players built on it hold from their build to
     *  their release - its decoder, its audio output - counted. */
    private class Tv {
        val events = mutableListOf<String>()
        var holding = 0
        var mostAtOnce = 0

        inner class Player(val episode: String) {
            var released = false

            init {
                holding += 1
                mostAtOnce = maxOf(mostAtOnce, holding)
                events += "build $episode"
            }

            fun release() {
                check(!released) { "$episode was released twice" }
                released = true
                holding -= 1
                events += "release $episode"
            }
        }
    }

    /** How a screen comes by its player as it starts, and lets it go as it
     *  goes: "mount" once it has one, "unmount" as its last word of it. */
    private interface Screens {
        fun start(tv: Tv, episode: String): Tv.Player
        fun go(tv: Tv, player: Tv.Player)
    }

    /** As it was: a screen built its own player, and released it as it went. */
    private val before = object : Screens {
        override fun start(tv: Tv, episode: String) = tv.Player(episode).also { tv.events += "mount $episode" }

        override fun go(tv: Tv, player: Tv.Player) {
            tv.events += "unmount ${player.episode}"
            player.release()
        }
    }

    /** Now: every screen builds its player through the app's one player. */
    private fun now(one: OnePlayer = OnePlayer()) = object : Screens {
        override fun start(tv: Tv, episode: String): Tv.Player {
            val player = one.next(release = Tv.Player::release) { tv.Player(episode) }
            tv.events += "mount $episode"
            one.beforeRelease(player) { tv.events += "unmount $episode" }
            return player
        }

        override fun go(tv: Tv, player: Tv.Player) = one.release(player)
    }

    /** [episodes] in a row with auto play next: each next screen starts, and
     *  builds its player, while the screen before is still up; that one goes
     *  after it. What the TV saw of it. */
    private fun watch(episodes: List<String>, screens: Screens): Tv {
        val tv = Tv()
        var up: Tv.Player? = null
        for (episode in episodes) {
            val next = screens.start(tv, episode)
            up?.let { screens.go(tv, it) }
            up = next
        }
        up?.let { screens.go(tv, it) }
        return tv
    }

    @Test
    fun `issue 19 - as it was, the next episode's player was built while the one before still held the decoders`() {
        val tv = watch(listOf("e1", "e2"), before)
        assertEquals(
            listOf(
                "build e1", "mount e1",
                "build e2", "mount e2", "unmount e1", "release e1",
                "unmount e2", "release e2",
            ),
            tv.events,
        )
        assertEquals(2, tv.mostAtOnce)
    }

    @Test
    fun `issue 19 - at a change of episode the next player is built only once the one before is released`() {
        val tv = watch(listOf("e1", "e2"), now())
        // The screen before still says "unmount", ahead of its player's
        // release, and before the next one's "mount".
        assertEquals(
            listOf(
                "build e1", "mount e1",
                "unmount e1", "release e1", "build e2", "mount e2",
                "unmount e2", "release e2",
            ),
            tv.events,
        )
        assertEquals(1, tv.mostAtOnce)
    }

    @Test
    fun `issue 19 - the next player's build finds the one before released`() {
        val tv = Tv()
        val one = OnePlayer()
        val first = one.next(release = Tv.Player::release) { tv.Player("e1") }
        var releasedByThen: Boolean? = null
        one.next(release = Tv.Player::release) {
            releasedByThen = first.released
            tv.Player("e2")
        }
        assertEquals(true, releasedByThen)
    }

    @Test
    fun `issue 19 - four episodes in a row, never two players at once, each released once`() {
        val tv = watch(listOf("e1", "e2", "e3", "e4"), now())
        assertEquals(1, tv.mostAtOnce)
        assertEquals(0, tv.holding)
        assertEquals(listOf("release e1", "release e2", "release e3", "release e4"), tv.events.filter { it.startsWith("release") })
    }

    @Test
    fun `issue 19 - from Zap to a title and back, never two players at once`() {
        // Zap's screen stays up while the title's starts, and the title's
        // while Zap's starts again.
        val tv = watch(listOf("zap", "title", "zap again"), now())
        assertEquals(1, tv.mostAtOnce)
        assertEquals(0, tv.holding)
    }

    @Test
    fun `the screen before goes after the next player was built - it releases nothing more, and not the next one`() {
        val tv = Tv()
        val screens = now()
        val first = screens.start(tv, "e1")
        val second = screens.start(tv, "e2")
        screens.go(tv, first)
        assertTrue(first.released)
        assertEquals(false, second.released)
        assertEquals(1, tv.holding)
        assertEquals(1, tv.events.count { it == "unmount e1" })
    }

    @Test
    fun `what a screen does of a player released already is done at once, and once`() {
        val tv = Tv()
        val one = OnePlayer()
        val first = one.next(release = Tv.Player::release) { tv.Player("e1") }
        // The next player is built before the first one's screen has said
        // what it does of it.
        one.next(release = Tv.Player::release) { tv.Player("e2") }
        var done = 0
        one.beforeRelease(first) { done += 1 }
        assertEquals(1, done)
        one.release(first)
        assertEquals(1, done)
        assertEquals(1, tv.holding)
    }

    @Test
    fun `a player is released though what its screen does of it before fails`() {
        val tv = Tv()
        val one = OnePlayer()
        val first = one.next(release = Tv.Player::release) { tv.Player("e1") }
        one.beforeRelease(first) { error("the last save failed") }
        assertThrows(IllegalStateException::class.java) { one.release(first) }
        assertTrue(first.released)
        // And the next is built alone.
        one.next(release = Tv.Player::release) { tv.Player("e2") }
        assertEquals(1, tv.mostAtOnce)
    }
}
