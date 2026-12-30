package cloud.nalet.chino.tv.data.devices

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/** What the connection says of the person's other devices (change 14.C22). */
@OptIn(ExperimentalCoroutinesApi::class)
class DeviceHeardTest {
    private val said = mutableListOf<String>()

    private val heard = object : DevicesHeard {
        override fun hello(self: String?, devices: List<OtherDevice>) {
            said += "hello $self ${devices.map { "${it.ref} ${it.playing?.positionSec} ${it.playing?.volume}" }}"
        }

        override fun device(device: OtherDevice) {
            said += "device ${device.ref} ${device.connected} ${device.playing?.titleKey}"
        }

        override fun gone(ref: String) {
            said += "gone $ref"
        }

        override fun down() {
            said += "down"
        }
    }

    private val bearers = Channel<Unit>(Channel.UNLIMITED)

    private fun TestScope.connected(): FakeDeviceServer {
        val server = FakeDeviceServer { testScheduler.currentTime }
        val connection = DeviceConnection(
            transport = server,
            players = AskedPlayers(),
            now = { testScheduler.currentTime },
            main = StandardTestDispatcher(testScheduler),
            awaitNewBearer = { bearers.receive() },
            spread = { 0.0 },
            heard = heard,
        )
        backgroundScope.launch { connection.run(TV) }
        runCurrent()
        return server
    }

    private fun TestScope.hear(server: FakeDeviceServer, text: String) {
        server.say(text)
        runCurrent()
    }

    @Test
    fun `hello's list, device and gone, in the order they are said`() = runTest {
        val server = connected()
        hear(server, hello())
        hear(server, "event: device\ndata: {\"ref\":\"d_2\",\"connected\":false,\"playing\":{\"itemId\":\"i\",\"extraId\":\"x\"}}\n\n")
        // A title the account is told nothing of, and a field nobody knows.
        hear(server, "event: device\ndata: {\"ref\":\"d_3\",\"later\":1,\"playing\":{\"title\":null,\"itemId\":null}}\n\n")
        hear(server, "event: gone\ndata: {\"ref\":\"d_2\"}\n\n")
        hear(server, "event: device\ndata: not json\n\n")

        assertEquals(
            listOf("hello d_7Qm… [d_x81… 1043.0 80.0]", "device d_2 false x", "device d_3 true null", "gone d_2"),
            said,
        )
    }

    @Test
    fun `a connection cut says so, a renewed one doesn't`() = runTest {
        val server = connected()
        hear(server, hello())
        bearers.send(Unit)
        runCurrent()
        assertEquals(1, said.size)
        hear(server, hello())
        server.cut()
        runCurrent()
        assertEquals("down", said.last())
    }

    @Test
    fun `refused, unreachable and replaced say so too`() = runTest {
        val server = FakeDeviceServer { testScheduler.currentTime }
        server.refusals.add(DeviceRefused(404, 60_000))
        server.refusals.add(java.io.IOException("no route"))
        val connection = DeviceConnection(
            transport = server,
            players = AskedPlayers(),
            now = { testScheduler.currentTime },
            main = StandardTestDispatcher(testScheduler),
            spread = { 0.0 },
            heard = heard,
        )
        backgroundScope.launch { connection.run(TV) }
        runCurrent()
        assertEquals(listOf("down"), said)
        advanceTimeBy(60_001)
        assertEquals(listOf("down", "down"), said)
        advanceTimeBy(8_000)
        hear(server, ": replaced\n\n")
        assertEquals(listOf("down", "down", "down"), said)
    }
}
