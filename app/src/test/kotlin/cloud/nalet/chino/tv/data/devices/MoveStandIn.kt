@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package cloud.nalet.chino.tv.data.devices

import cloud.nalet.chino.tv.data.api.InfoAudio
import cloud.nalet.chino.tv.data.play.OpenPlaySession
import cloud.nalet.chino.tv.data.play.OpenedPlaySession
import cloud.nalet.chino.tv.data.play.PlayBeat
import cloud.nalet.chino.tv.data.play.PlayDevice
import cloud.nalet.chino.tv.data.play.PlayOpenings
import cloud.nalet.chino.tv.data.play.PlaySession
import cloud.nalet.chino.tv.data.play.PlaySessionPort
import cloud.nalet.chino.tv.data.play.SessionState
import cloud.nalet.chino.tv.data.play.TookPlaySession
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import org.junit.Assert.assertEquals

/** The other device of a move: it plays a title in the session `old`, and
 *  gives it up as it is asked. */
internal class FormerDevice(private val now: () -> Long) {
    var itemId = "item-1"
    var plays = true
        private set
    private var atMs = 600_000L
    private var sinceMs = 0L
    val positionMs: Long get() = if (plays) atMs + now() - sinceMs else atMs

    fun pause() {
        atMs = positionMs
        plays = false
    }
}

/** The server's side of a move, with the other device behind it. */
internal class MoveServer(test: TestScope) : PlaySessionPort {
    val now: () -> Long = { test.testScheduler.currentTime }
    val other = FormerDevice(now)

    /** What was asked, in order. */
    val calls = mutableListOf<String>()
    val opened = mutableListOf<OpenPlaySession>()

    /** Each place saved: who saved it, of what, where. */
    val saves = mutableListOf<String>()

    /** What answers the next openings and takes, one each; else as it is
     *  when all is well. */
    val openings = mutableListOf<suspend () -> OpenedPlaySession>()
    val takes = mutableListOf<suspend () -> TookPlaySession>()

    /** What an opening that is to take one over is told of it. */
    var fromKept = true

    override suspend fun open(body: OpenPlaySession): OpenedPlaySession {
        opened += body
        val id = "s${opened.size}"
        calls += "open ${body.itemId}${body.from?.let { " from $it" }.orEmpty()}"
        if (openings.isNotEmpty()) return openings.removeAt(0)()
        return OpenedPlaySession(id, "pass-$id", from = body.from.takeIf { fromKept })
    }

    override suspend fun beat(id: String, body: PlayBeat) {
        calls += "beat $id ${body.state} ${body.positionSec}"
    }

    override suspend fun end(id: String) {
        calls += "end $id"
    }

    /** The other device is asked, and answers. */
    suspend fun handOver(tookMs: Long = 300, paused: Boolean = false): TookPlaySession {
        delay(tookMs / 2)
        other.pause()
        saves += "other ${other.itemId} ${other.positionMs / 1000}"
        delay(tookMs / 2)
        return TookPlaySession((other.positionMs / 1000).toInt(), if (paused) "paused" else "playing")
    }

    override suspend fun take(old: String, session: String): TookPlaySession {
        calls += "take $old $session"
        return if (takes.isNotEmpty()) takes.removeAt(0)() else handOver()
    }
}

/** A player of this TV's: of a title the person plays, or of an order. */
internal class TvPlayer(
    private val stage: Stage,
    val itemId: String,
    val extraId: String? = null,
    val order: StartOrder? = null,
    /** How long the title loads; null: it never can play. */
    private val loadsInMs: Long? = 1_000,
    atMs: Long = 0,
    var plays: Boolean = false,
) : AskedPlayer, StartControls, StartedPlayer {
    private val now = stage.server.now
    private val upAtMs = now()
    private var at = atMs
    private var sinceMs = now()
    val did = mutableListOf<String>()
    var why: String? = null
    var tracks = listOf<InfoAudio>()
    var moreTracks = listOf<InfoAudio>()
    var playable = setOf("a0")
    var knowsTracks = true

    /** The title's own saved place was read. */
    var knowsPlace = true

    val session: PlaySession? = order?.let { stage.session(itemId, extraId, it.wish.session) }

    override suspend fun obey(ask: DeviceAsk, late: () -> Boolean): AskAnswer {
        did += ask.what
        if (ask.what == "stop") leave()
        return AskAnswer.done()
    }

    override suspend fun account(): String = "anna"

    private fun gone() {
        at = positionMs()
        plays = false
        stage.screens -= this
        order?.left()
        session?.drop()
    }

    override fun stands(): Stands? = if (knowsPlace) Stands(itemId, extraId, positionMs(), paused = !plays) else null

    override fun ended(): Boolean = why == "session_ended"

    override suspend fun save(stands: Stands) {
        stage.saves(this, stands.positionMs)
    }

    override suspend fun giveUp(stands: Stands) {
        pause()
        stage.saves(this, stands.positionMs)
    }

    override fun leave() {
        did += "leave"
        gone()
    }

    override fun vacate() {
        did += "vacate"
        session?.close()
    }

    override fun positionMs() = if (plays) at + now() - sinceMs else at
    override fun durationMs(): Long = 3_600_000

    override fun play() {
        did += "play"
        sinceMs = now()
        plays = true
    }

    override fun pause() {
        at = positionMs()
        did += "pause"
        plays = false
    }

    override fun seekTo(ms: Long) {
        did += "seek $ms"
        at = ms
    }

    override fun tracksKnown() = knowsTracks
    override fun audio(track: String) = (track in playable).also { if (it) did += "audio $track" }
    override fun subtitles(track: String?) = true.also { did += "subtitles $track" }

    override fun asked(from: String) {
        did += "from $from"
    }

    override fun failure(): String? {
        val held = session
        return when (held?.state?.value) {
            is SessionState.Busy -> "too_many_streams"
            SessionState.Missing -> "title_not_found"
            is SessionState.Stopped, SessionState.Moved -> "not_now"
            else -> if (held?.cannotTake == true) "not_now" else why
        }
    }

    override fun controls(): StartControls? = takeIf { why == null }
    override fun loaded() = loadsInMs != null && now() - upAtMs >= loadsInMs
    override fun audioTracks() = tracks
    override suspend fun moreAudioTracks() = moreTracks
    override suspend fun save(positionMs: Long) {
        stage.saves(this, positionMs)
    }
}

/** The TV with its pages and its players, before the server of a move, on the
 *  test's clock. Fails where two devices play at once. */
internal class Stage(val test: TestScope) {
    val server = MoveServer(test)
    private val openings = PlayOpenings()

    /** The players that are on the screen: the last on top. */
    val screens = mutableListOf<TvPlayer>()

    var inFront = true
    var account = "anna"
    var why: String? = null
    var lookMs = 50L
    var loadsInMs: Long? = 1_000
    var saveMs = 20L
    var setUp: TvPlayer.() -> Unit = {}

    val players = AskedPlayers(
        now = server.now,
        mayStart = { inFront && it == account },
        look = {
            delay(lookMs)
            why
        },
    )

    init {
        players.pages = StartPages { order, stands, ended ->
            val left = screens.removeLastOrNull()
            left?.let(::put)
            val player = TvPlayer(this, order.wish.itemId, order.wish.extraId, order, loadsInMs, atMs = 300_000)
            player.setUp()
            show(player)
            test.backgroundScope.launch { carryOut(order, player) { player.session } }
            val back = {
                if (screens.lastOrNull() === player) {
                    close(player)
                    if (left != null && !order.stopped && !ended) {
                        show(
                            stands?.let { TvPlayer(this, it.itemId, it.extraId, atMs = it.positionMs, plays = !it.paused) }
                                ?: TvPlayer(this, left.itemId, left.extraId),
                        )
                    }
                }
            }
            back
        }
        // At no moment do two devices play.
        test.backgroundScope.launch {
            while (true) {
                assertEquals(
                    "two play at ${server.now()}",
                    false,
                    server.other.plays && screens.any { it.plays && it.itemId == server.other.itemId },
                )
                delay(5)
            }
        }
    }

    fun show(player: TvPlayer) {
        screens += player
        players.take(player)
    }

    /** It leaves the stack without a word. */
    private fun put(player: TvPlayer) {
        players.leave(player)
        player.plays = false
    }

    /** The person closes it. */
    fun close(player: TvPlayer) {
        screens -= player
        put(player)
        player.order?.left()
        player.session?.close()
    }

    val top: TvPlayer get() = screens.last()

    fun session(itemId: String, extraId: String?, from: String?) = PlaySession(
        port = server,
        kind = "play",
        device = { PlayDevice("installation-1", "Living room TV", "tv") },
        client = "chino-androidtv test",
        scope = test.backgroundScope,
        openings = openings,
        now = server.now,
        serverKeeps = {},
        known = { false },
        itemId = itemId,
        extraId = extraId,
        from = from,
    )

    suspend fun saves(player: TvPlayer, atMs: Long) {
        delay(saveMs)
        // An extra has no place.
        if (player.extraId == null) server.saves += "tv ${player.itemId} ${atMs / 1000}"
    }

    /** A start of another device's, as the connection brings it. */
    fun start(
        itemId: String = "item-1",
        session: String? = "old",
        extraId: String? = null,
        positionSec: Int? = null,
        audio: String? = null,
        subtitle: String? = null,
        subtitleSaid: Boolean = subtitle != null,
        paused: Boolean? = null,
        lateMs: Long = 0,
    ): Deferred<AskAnswer?> {
        val until = server.now() + 20_000 - lateMs
        val ask = DeviceAsk(
            id = "a1",
            from = "Alex's phone",
            what = "start",
            itemId = itemId,
            extraId = extraId,
            session = session,
            positionSec = positionSec,
            audio = audio,
            subtitle = subtitle,
            subtitleSaid = subtitleSaid,
            paused = paused,
            endsAtMs = until,
        )
        val account = account
        return test.backgroundScope.async(start = CoroutineStart.UNDISPATCHED) {
            players.obey(ask, account) { server.now() >= until }
        }
    }

    suspend fun ask(what: String, itemId: String? = null): AskAnswer? =
        players.obey(DeviceAsk(id = "a2", what = what, itemId = itemId, endsAtMs = server.now() + 5_000), "anna") { false }

    fun pass(ms: Long) {
        test.advanceTimeBy(ms)
        test.runCurrent()
    }

    /** What comes of it within its twenty seconds. */
    suspend fun outcome(start: Deferred<AskAnswer?>): AskAnswer? = start.await().also { test.runCurrent() }
}

/** An answer that never comes. */
internal suspend fun never(): Nothing = awaitCancellation()
