package cloud.nalet.chino.tv.data.devices

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** No answer this long after an ask was sent: the device doesn't answer. */
internal const val DEVICE_ASK_MS = 3_000L

/** Without the server this long, the button goes and the controls say so. */
internal const val SERVER_GONE_MS = 10_000L

/** What a device answered. [state] and [positionSec] where it did it. */
internal data class AskReply(val outcome: Outcome, val state: String? = null, val positionSec: Double? = null)

/** Sends one ask to the device [ref] for [account]; [by] is this TV's own
 *  ref. */
internal fun interface DeviceAsker {
    suspend fun ask(account: String, ref: String, by: String?, ask: Ask): AskReply
}

/**
 * This TV as the remote of the person's other devices: what the connection
 * says of them, what the frame's button and the controls are about, and what
 * is asked of each - one queue a device, for as long as the app lives, so
 * that controls closed and opened again never have two asks out.
 *
 * Used on one thread, [scope]'s.
 */
internal class RemoteDevices(
    private val scope: CoroutineScope,
    /** A clock that runs on while the TV sleeps. */
    private val now: () -> Long,
    private val asker: DeviceAsker,
) {
    private val _state = MutableStateFlow(RemoteState())
    val state: StateFlow<RemoteState> = _state.asStateFlow()

    private val queues = HashMap<String, AskQueue>()
    private val levelTimers = HashMap<String, Job>()
    private var gone: Job? = null
    private var words = 0L

    /** Counts the accounts: an answer to an ask of one before is nothing. */
    private var generation = 0

    /** [id] is the active account. Another one: nothing of the one before. */
    fun account(id: String?) {
        if (id == _state.value.account) return
        generation++
        forget()
        queues.clear()
        _state.value = RemoteState(account = id)
    }

    /** The app was put away: nothing of the list is drawn again until the
     *  server has told it anew. The controls stay about their device. */
    fun putAway() {
        forget()
        val was = _state.value
        _state.value = RemoteState(account = was.account, chosen = was.chosen, controls = was.controls)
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

    /** A choice ends where its device plays nothing, and the controls close
     *  there; then what waits is sent where it can be. */
    private fun settle() {
        val was = _state.value
        if (was.told) {
            fun plays(ref: String) = was.devices[ref]?.device?.playing != null
            if (was.chosen != null && !plays(was.chosen)) _state.value = _state.value.copy(chosen = null)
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
        val was = _state.value
        val known = was.devices[ref] ?: return
        if (was.controls != ref || !was.told || was.unreachable || !known.device.connected) return
        if (!queues.getOrPut(ref) { AskQueue() }.press(ask.copy(word = known.word))) return
        _state.value = was.copy(notice = null)
        pump(ref)
        publish()
    }

    private fun pump(ref: String) {
        val queue = queues[ref] ?: return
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
        }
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
