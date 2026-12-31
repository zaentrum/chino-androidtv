package cloud.nalet.chino.tv.data.devices

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield

/** No answer this long after an ask was sent: the device doesn't answer. */
internal const val DEVICE_ASK_MS = 3_000L

/** Without the server this long, the button goes and the controls say so. */
internal const val SERVER_GONE_MS = 10_000L

/** A press on a title's page waits this long at most for the server's list. */
internal const val LIST_WAIT_MS = 2_000L

/** What a device answered. [state] and [positionSec] where it did it. */
internal data class AskReply(val outcome: Outcome, val state: String? = null, val positionSec: Double? = null)

/** Sends one ask to the device [ref] for [account]; [by] is this TV's own
 *  ref. */
internal fun interface DeviceAsker {
    suspend fun ask(account: String, ref: String, by: String?, ask: Ask): AskReply
}

/** **play**, **resume** or **start over** on a title's page, pressed on its
 *  [button]. [code]: an episode's. [over]: from its start. [positionSec]: where
 *  the page says it resumes. */
data class PagePress(
    val button: String,
    val itemId: String,
    val title: String?,
    val over: Boolean,
    val positionSec: Int? = null,
    val code: String? = null,
)

/** The tracks this TV would take for a title, by their names; null and not
 *  said: the other device's own choice. */
internal data class ChosenTracks(val audio: String? = null, val subtitle: String? = null, val subtitleSaid: Boolean = false)

/**
 * This TV as the remote of the person's other devices: what the connection
 * says of them, what the frame's button and the controls are about, and what
 * is asked of each - one queue a device, for as long as the app lives, so
 * that controls closed and opened again never have two asks out. [moving]:
 * the server moves titles, asked as the list comes. [starter] starts a title
 * on another device, [here] on this TV.
 *
 * Used on one thread, [scope]'s.
 */
internal class RemoteDevices(
    private val scope: CoroutineScope,
    /** A clock that runs on while the TV sleeps. */
    private val now: () -> Long,
    private val asker: DeviceAsker,
    private val moving: () -> Boolean = { false },
    private val starter: DeviceStarter = DeviceStarter.NONE,
    here: suspend (StartWish) -> AskAnswer? = { AskAnswer.NOT_NOW },
) {
    private val _state = MutableStateFlow(RemoteState())
    val state: StateFlow<RemoteState> = _state.asStateFlow()

    private val starts = DeviceMoves(
        word = { _state.value.devices[it]?.word },
        send = { ref, wish -> sendStart(ref, wish) },
        here = here,
        choose = { _state.value = _state.value.copy(chosen = it) },
        changed = { _state.value = _state.value.copy(starting = it.starting, said = it.said) },
    )

    /** A `start` in a device's queue: behind the ask that is out, and before
     *  all that waits. */
    private class Lane {
        val turn = CompletableDeferred<Unit>()
        var sending: Job? = null
        var givenUp = false
    }

    private val lanes = HashMap<String, Lane>()

    /** The devices whose press came from a title's page. */
    private val fromPage = HashSet<String>()

    private val queues = HashMap<String, AskQueue>()
    private val levelTimers = HashMap<String, Job>()
    private var gone: Job? = null
    private var words = 0L

    /** A press on a title's page that waits for the server's list. */
    private var listWait: Job? = null

    /** Counts the accounts: an answer to an ask of one before is nothing. */
    private var generation = 0

    /** [id] is the active account. Another one: nothing of the one before. */
    fun account(id: String?) {
        if (id == _state.value.account) return
        stopWaiting()
        generation++
        lanes.keys.toList().forEach(::giveUp)
        fromPage.clear()
        forget()
        queues.clear()
        _state.value = RemoteState(account = id)
        starts.reset()
    }

    /** The app is being closed: the choice ends with it. */
    fun closing() {
        stopWaiting()
        _state.value = _state.value.copy(chosen = null)
    }

    /** The app was put away: nothing of the list is drawn again until the
     *  server has told it anew. The controls stay about their device, and
     *  what the server can do stays known with the choice. */
    fun putAway() {
        stopWaiting()
        forget()
        val was = _state.value
        _state.value = RemoteState(
            account = was.account,
            chosen = was.chosen,
            moves = was.moves,
            controls = was.controls,
            starting = was.starting,
            said = was.said,
            waiting = was.waiting,
        )
    }

    /** The app is in front again, or for the first time: a server that says
     *  nothing for ten seconds is not there. */
    fun inFront() {
        if (!_state.value.told && gone == null) countToGone()
    }

    /** Nothing waits any more. A queue with an ask out is kept until that is
     *  answered: one ask out at a time holds over putting away and coming
     *  back. */
    private fun forget() {
        queues.values.forEach { it.lost() }
        queues.values.removeAll { it.idle }
        levelTimers.values.forEach { it.cancel() }
        levelTimers.clear()
        gone?.cancel()
        gone = null
    }

    /** What [account]'s connection says. */
    fun heardFor(account: String): DevicesHeard = object : DevicesHeard {
        private val mine get() = _state.value.account == account

        override fun hello(self: String?, devices: List<OtherDevice>) {
            if (mine) this@RemoteDevices.hello(self, devices)
        }

        override fun device(device: OtherDevice) {
            if (mine) this@RemoteDevices.device(device)
        }

        override fun gone(ref: String) {
            if (mine) this@RemoteDevices.gone(ref)
        }

        override fun down() {
            if (mine) this@RemoteDevices.down()
        }
    }

    private fun hello(self: String?, devices: List<OtherDevice>) {
        gone?.cancel()
        gone = null
        val at = now()
        _state.value = _state.value.copy(
            self = self,
            // Nothing of the old list is kept.
            devices = devices.associate { it.ref to Known(it, at, ++words) },
            told = true,
            downAtMs = null,
            unreachable = false,
            answered = emptyMap(),
            notice = null,
            moves = moving(),
        )
        devices.forEach(::heard)
        // What waited for a device that is not in it any more is nothing.
        queues.forEach { (ref, queue) -> if (devices.none { it.ref == ref }) queue.lost() }
        settle()
    }

    private fun device(device: OtherDevice) {
        val was = _state.value
        if (!was.told) return
        _state.value = was.copy(devices = was.devices + (device.ref to Known(device, now(), ++words)))
        heard(device)
        settle()
    }

    private fun gone(ref: String) {
        val was = _state.value
        queues[ref]?.lost()
        _state.value = was.copy(
            devices = was.devices - ref,
            answered = was.answered - ref,
            // A choice ends with its device, and doesn't come back with it.
            chosen = was.chosen.takeUnless { it == ref },
            notice = was.notice.takeUnless { it?.ref == ref },
        )
        settle()
    }

    private fun down() {
        val was = _state.value
        queues.values.forEach { it.lost() }
        _state.value = was.copy(downAtMs = was.downAtMs ?: now())
        publish()
        if (gone == null && !was.unreachable) countToGone()
    }

    private fun countToGone() {
        gone = scope.launch {
            delay(SERVER_GONE_MS)
            _state.value = _state.value.copy(unreachable = true)
        }
    }

    private fun heard(device: OtherDevice) {
        val queue = queues[device.ref] ?: return
        val playing = device.playing
        if (!device.connected || playing == null) queue.lost()
        else queue.heard(playing.titleKey, playing.state, playing.muted)
    }

    /** A choice ends where its device is not there any more, and the controls
     *  close where theirs plays nothing; then what waits is sent where it can
     *  be. */
    private fun settle() {
        val was = _state.value
        if (was.told) {
            fun plays(ref: String) = was.devices[ref]?.device?.playing != null
            if (was.chosen != null && was.chosen !in was.devices) _state.value = _state.value.copy(chosen = null)
            if (was.controls != null && !plays(was.controls)) close()
        }
        queues.keys.toList().forEach(::pump)
        publish()
    }

    /** The full controls open, about [ref]. */
    fun open(ref: String) {
        _state.value = _state.value.copy(controls = ref, notice = null)
        publish()
    }

    /** The controls close: what waits is left but the level. */
    fun close() {
        val was = _state.value
        val ref = was.controls ?: return
        queues[ref]?.closed()
        _state.value = was.copy(controls = null, notice = null)
        publish()
    }

    /** The person chose [ref] in the list: the button and the controls turn
     *  to it. */
    fun choose(ref: String) {
        if (_state.value.controls != ref) close()
        _state.value = _state.value.copy(chosen = ref)
        open(ref)
    }

    /** A press on the controls, asked of [ref] in its turn. */
    fun press(ref: String, ask: Ask) {
        if (_state.value.controls == ref) put(ref, ask)
    }

    /** [ask] into [ref]'s queue, where the device can be asked. */
    private fun put(ref: String, ask: Ask) {
        val was = _state.value
        val known = was.devices[ref] ?: return
        if (!was.told || was.unreachable || !known.device.connected) return
        // A stop ends a start of it, and goes out at once.
        if (ask.control == Control.Stop) giveUp(ref)
        if (!queues.getOrPut(ref) { AskQueue() }.press(ask.copy(word = known.word))) return
        _state.value = _state.value.copy(notice = null)
        pump(ref)
        publish()
    }

    /**
     * A row of the list was pressed and meant [meant]; [about] is the device
     * the list was about. Nothing is done where the row means something else
     * by now, or while a start is out.
     */
    fun pick(meant: RowMeans, about: String?) {
        stopWaiting()
        val was = _state.value
        val device = meant.ref?.let { was.devices[it]?.device ?: return }
        val list = ListCase(about?.let { was.devices[it]?.device }, was.chosen)
        if (starts.out || rowMeans(device, list, was.moves) != meant) return
        starts.dismiss()
        when (meant.does) {
            RowDoes.Turn -> choose(meant.ref!!)
            RowDoes.Choose -> _state.value = _state.value.copy(chosen = meant.ref)
            RowDoes.Unchoose -> _state.value = _state.value.copy(chosen = null)
            RowDoes.Move, RowDoes.Here -> {
                val from = list.about ?: return
                val playing = from.playing ?: return
                // From where it stands now.
                val wish = moveWish(playing, was.shown(from.ref, now())?.positionSec) ?: return
                close()
                if (device != null) {
                    val leaving = Leaving(wish.itemId, wish.extraId, playing.title, playing.code)
                    scope.launch { starts.startElsewhere(device.ref, device.name, leaving) { wish.copy(local = false) } }
                } else {
                    _state.value = _state.value.copy(chosen = null)
                    scope.launch { starts.moveHere(from.ref, from.name, wish) }
                }
            }
        }
    }

    /**
     * This TV's own title, [leaving], moves to the device a row of the player's
     * list is of; [wish] is made at the press. True once it plays there.
     */
    suspend fun moveFromPlayer(meant: RowMeans, leaving: Leaving, wish: suspend () -> StartWish?): Boolean {
        val was = _state.value
        val device = meant.ref?.let { was.devices[it]?.device } ?: return false
        if (starts.out || rowMeans(device, ListCase(null, was.chosen, inPlayer = true), was.moves) != meant) return false
        // The player may close before the answer is there.
        return scope.async { starts.startElsewhere(device.ref, device.name, leaving, wish) }.await()
    }

    /** This TV's player hands [itemId] over. */
    fun handedOver(itemId: String) = starts.handedOver(itemId)

    /** What was to be said has been. */
    fun dismissSaid() {
        fromPage.clear()
        starts.dismiss()
    }

    /**
     * A press on a title's page. False: no other device is chosen, or it can't
     * do it, and the title starts here. True: it is the chosen device's, or one
     * before is not answered yet; or the server's list is not there, after the
     * app was put away or the connection was lost, and the press waits for it,
     * [LIST_WAIT_MS] at most. The list then decides; where it says no, or
     * doesn't come, [here] starts the title on this TV. [tracks]: those this TV
     * would take, as far as they can be read.
     */
    fun startsOnChosen(press: PagePress, tracks: suspend (itemId: String) -> ChosenTracks, here: () -> Unit): Boolean {
        // The last press counts.
        stopWaiting()
        val was = _state.value
        if (was.chosen == null || !was.moves) return false
        if (was.told && was.downAtMs == null) return startsThere(press, tracks)
        if (starts.out || was.waiting != null) return true
        _state.value = was.copy(waiting = press, awaitingList = true)
        starts.dismiss()
        listWait = scope.launch {
            val told = withTimeoutOrNull(LIST_WAIT_MS) { state.first { it.told && it.downAtMs == null } }
            // Once all of the list is taken in, not in the middle of it.
            yield()
            listWait = null
            _state.value = _state.value.copy(waiting = null, awaitingList = false)
            if (told == null || !startsThere(press, tracks)) here()
        }
        return true
    }

    /** Back, another press or the page left: nothing comes of a press that
     *  waits for the server's list. */
    fun stopWaiting() {
        val wait = listWait ?: return
        listWait = null
        wait.cancel()
        _state.value = _state.value.copy(waiting = null, awaitingList = false)
    }

    /** [press] on the chosen device, as the server's list has it. */
    private fun startsThere(press: PagePress, tracks: suspend (itemId: String) -> ChosenTracks): Boolean {
        val was = _state.value
        val ref = was.chosen?.takeIf { was.moves } ?: return false
        val device = was.devices[ref]?.device?.takeIf { it.connected } ?: return false
        val playing = device.playing
        val has = !press.over && playing != null && playing.itemId == press.itemId && playing.extraId == null
        if (if (has) "play" !in device.can else !device.canStart(was.moves)) return false
        if (starts.out || was.waiting != null) return true
        _state.value = was.copy(waiting = press)
        starts.dismiss()
        scope.launch {
            try {
                if (has) playOn(ref) else startOn(ref, device.name, press, tracks)
            } finally {
                if (_state.value.waiting === press) _state.value = _state.value.copy(waiting = null)
            }
        }
        return true
    }

    private suspend fun playOn(ref: String) {
        fromPage += ref
        put(ref, Ask(Control.Toggle, "play"))
        _state.first { it.pending[ref]?.controls?.contains(Control.Toggle) != true }
    }

    private suspend fun startOn(ref: String, name: String?, press: PagePress, tracks: suspend (itemId: String) -> ChosenTracks) {
        val of = generation
        val own = try {
            tracks(press.itemId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ChosenTracks()
        }
        // Another choice since, or none: the last one counts.
        if (of != generation || _state.value.chosen != ref) return
        val wish = StartWish(
            itemId = press.itemId,
            // None: the title's own saved place, there.
            positionSec = if (press.over) 0 else press.positionSec,
            audio = own.audio,
            subtitle = own.subtitle,
            subtitleSaid = own.subtitleSaid,
        )
        starts.startElsewhere(ref, name, Leaving(press.itemId, null, press.title, press.code)) { wish }
    }

    /** [send] a `start` of [ref] in its turn; nothing else is asked of the
     *  device meanwhile. Null where a stop gave it up. */
    private suspend fun <T : Any> inTurn(ref: String, send: suspend () -> T): T? {
        if (ref in lanes) return null
        val lane = Lane()
        lanes[ref] = lane
        return try {
            coroutineScope {
                val sending = async(start = CoroutineStart.UNDISPATCHED) {
                    if (queues[ref]?.out != null) lane.turn.await()
                    send()
                }
                lane.sending = sending
                try {
                    sending.await()
                } catch (e: CancellationException) {
                    if (lane.givenUp) null else throw e
                }
            }
        } finally {
            if (lanes[ref] === lane) {
                lanes.remove(ref)
                pump(ref)
                publish()
            }
        }
    }

    private fun giveUp(ref: String) {
        val lane = lanes.remove(ref) ?: return
        lane.givenUp = true
        lane.sending?.cancel()
    }

    private suspend fun sendStart(ref: String, wish: StartWish): StartReply? = inTurn(ref) {
        val state = _state.value
        val account = state.account
        val reply = account?.let {
            withTimeoutOrNull(DEVICE_START_MS) {
                try {
                    starter.start(it, ref, state.self, wish)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    null
                }
            }
        }
        reply ?: StartReply(Trouble.NoAnswer)
    }

    private fun pump(ref: String) {
        val queue = queues[ref] ?: return
        if (ref in lanes) return
        val state = _state.value
        val known = state.devices[ref] ?: return
        val account = state.account ?: return
        // What it is known to do: its own word, or its answer since.
        val answer = state.answered[ref]?.takeIf { it.word == known.word }
        val turn = queue.turn(
            now(),
            known.device.playing?.titleKey,
            answer?.state ?: known.device.playing?.state,
            answer?.muted ?: known.device.playing?.muted,
        )
        levelTimers.remove(ref)?.cancel()
        when (turn) {
            Turn.None -> Unit
            is Turn.Wait -> levelTimers[ref] = scope.launch {
                delay(turn.ms)
                levelTimers.remove(ref)
                pump(ref)
                publish()
            }
            is Turn.Send -> send(account, ref, turn.ask, known.word)
        }
    }

    private fun send(account: String, ref: String, ask: Ask, wordAtSend: Long) {
        val of = generation
        val by = _state.value.self
        scope.launch {
            val reply = withTimeoutOrNull(DEVICE_ASK_MS) {
                try {
                    asker.ask(account, ref, by, ask)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    AskReply(Outcome.NoAnswer)
                }
            } ?: AskReply(Outcome.NoAnswer)
            if (of == generation) answered(ref, ask, reply, wordAtSend)
        }
    }

    private fun answered(ref: String, ask: Ask, reply: AskReply, wordAtSend: Long) {
        val queue = queues[ref] ?: return
        // An ask sent before the app was put away: its queue is gone.
        if (queue.out != ask) return
        val twin = queue.answered(reply.outcome)
        lanes[ref]?.turn?.complete(Unit)
        val was = _state.value
        val known = was.devices[ref]
        if (reply.outcome == Outcome.Done && known != null && known.word == wordAtSend) {
            val before = was.answered[ref]?.takeIf { it.word == known.word }
            // After another episode or a stop, the answer's place says
            // nothing.
            val placed = ask.control != Control.Next && ask.control != Control.Previous && ask.control != Control.Stop
            val answer = Answered(
                word = known.word,
                atMs = now(),
                state = reply.state ?: before?.state,
                positionSec = if (placed) reply.positionSec else null,
                level = ask.level ?: before?.level,
                muted = if (ask.level != null && ask.level > 0) false else ask.muted ?: before?.muted,
            )
            _state.value = was.copy(answered = was.answered + (ref to answer))
        }
        val trouble = when (reply.outcome) {
            Outcome.NoAnswer -> Trouble.NoAnswer
            Outcome.CannotPlay -> Trouble.CannotPlay
            Outcome.NeedsClick -> Trouble.NeedsClick
            Outcome.Done, Outcome.Refused -> null
        }
        // A refused track says nothing: the mark stays with what plays.
        val silent = twin || (ask.control == Control.Audio || ask.control == Control.Subtitles) && reply.outcome == Outcome.CannotPlay
        if (trouble != null && !silent && _state.value.controls == ref) {
            _state.value = _state.value.copy(notice = Notice(ref, trouble, ask.word))
        } else if (trouble != null && ref in fromPage) {
            _state.value = _state.value.copy(said = Failed(ref, known?.device?.name, trouble, word = ask.word))
        }
        if (ask.control == Control.Toggle) fromPage -= ref
        pump(ref)
        publish()
    }

    /** What is out and what waits, as the controls show it. */
    private fun publish() {
        val pending = queues.filterValues { !it.idle }.mapValues { (_, queue) ->
            val (level, muted) = queue.sound()
            val seek = queue.latest(Control.Seek)
            Pending(queue.controls, level, muted, seek?.positionSec, seek?.title)
        }
        _state.value = _state.value.copy(pending = pending)
    }
}
