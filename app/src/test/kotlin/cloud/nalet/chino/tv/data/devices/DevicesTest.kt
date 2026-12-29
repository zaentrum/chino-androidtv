package cloud.nalet.chino.tv.data.devices

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** When the app's connection stands, and when it is closed. */
@OptIn(ExperimentalCoroutinesApi::class)
class DevicesTest {
    private val inFront = MutableStateFlow(true)
    private val account = MutableStateFlow<String?>("ada")
    private val shown = MutableStateFlow(true)

    /** What the server says of `features.devices`, one answer a time and the
     *  last one from then on; null is no answer. */
    private val answers = ArrayDeque(listOf<Boolean?>(true))
    private var asked = 0

    /** The connections opened and closed, in the order it happened. */
    private val said = mutableListOf<String>()

    /** The accounts whose connection the server replaces. */
    private val replaces = mutableSetOf<String>()

    private fun TestScope.devices(accounts: Flow<String?> = account) {
        val devices = Devices(
            inFront = inFront,
            account = { accounts },
            shown = { shown },
            offered = {
                asked++
                if (answers.size > 1) answers.removeFirst() else answers.first()
            },
            keep = { id, shown ->
                val name = if (shown) id else "$id, not shown"
                said += "open $name"
                if (id !in replaces) {
                    try {
                        awaitCancellation()
                    } finally {
                        said += "close $name"
                    }
                }
            },
        )
        backgroundScope.launch { devices.run() }
        runCurrent()
    }

    private fun <T> TestScope.set(flow: MutableStateFlow<T>, value: T) {
        flow.value = value
        runCurrent()
    }

    @Test
    fun `one connection while the app is in front and signed in`() = runTest {
        inFront.value = false
        account.value = null
        devices()
        assertEquals(emptyList<String>(), said)

        set(inFront, true)
        assertEquals(emptyList<String>(), said)
        set(account, "ada")

        assertEquals(listOf("open ada"), said)
    }

    @Test
    fun `the app put away closes it, and back in front opens it`() = runTest {
        devices()

        set(inFront, false)
        assertEquals(listOf("open ada", "close ada"), said)
        set(inFront, true)

        assertEquals(listOf("open ada", "close ada", "open ada"), said)
    }

    @Test
    fun `another account chosen closes the old one's first`() = runTest {
        devices()

        set(account, "bea")
        assertEquals(listOf("open ada", "close ada", "open bea"), said)
        set(account, null)

        assertEquals(listOf("open ada", "close ada", "open bea", "close bea"), said)
    }

    @Test
    fun `the switch connects anew, saying it`() = runTest {
        devices()

        set(shown, false)

        assertEquals(listOf("open ada", "close ada", "open ada, not shown"), said)
    }

    @Test
    fun `a server without devices is not connected to, and is asked again next time`() = runTest {
        answers.clear()
        answers += listOf(false, true)
        devices()
        advanceTimeBy(600_000)
        assertEquals(emptyList<String>(), said)
        assertEquals(1, asked)

        set(inFront, false)
        set(inFront, true)

        assertEquals(listOf("open ada"), said)
    }

    @Test
    fun `a server that couldn't be asked is asked again after a pause`() = runTest {
        answers.clear()
        answers += listOf(null, null, true)
        devices()
        advanceTimeBy(999)
        assertEquals(1, asked)
        advanceTimeBy(2)
        assertEquals(2, asked)
        advanceTimeBy(2_000)

        assertEquals(listOf("open ada"), said)
    }

    @Test
    fun `a connection that was replaced is not opened again while the app stays in front`() = runTest {
        replaces += "ada"
        devices()

        set(shown, false)
        set(shown, true)
        set(account, "bea")
        set(account, "ada")

        assertEquals(listOf("open ada", "open bea", "close bea"), said)
    }

    @Test
    fun `it is opened again once the app was put away and comes to the front anew`() = runTest {
        replaces += "ada"
        devices()

        set(inFront, false)
        set(inFront, true)

        assertEquals(listOf("open ada", "open ada"), said)
    }

    @Test
    fun `a change of the account store that keeps the account connects nothing anew`() = runTest {
        // Every renewed bearer is such a change.
        val store = MutableSharedFlow<String?>(replay = 1)
        store.tryEmit("ada")
        devices(store)

        repeat(3) {
            store.tryEmit("ada")
            runCurrent()
        }

        assertEquals(listOf("open ada"), said)
    }

    @Test
    fun `a server that stays out of reach is asked about once a minute, not every second`() = runTest {
        answers.clear()
        answers += listOf<Boolean?>(null)
        devices()

        advanceTimeBy(600_000)

        assertTrue("asked $asked times in ten minutes", asked in 12..18)
    }

    @Test
    fun `a new bearer is waited for and renewed shortly before the old one runs out`() = runTest {
        var expires = 3_600_000L
        var renewed: Long? = null
        var back: Long? = null
        backgroundScope.launch {
            awaitNewBearer(
                expiresAt = { expires },
                renew = {
                    renewed = testScheduler.currentTime
                    expires += 3_600_000
                },
                wallClock = { testScheduler.currentTime },
            )
            back = testScheduler.currentTime
        }

        advanceTimeBy(3_600_000)

        assertEquals(3_555_000L, renewed)
        assertEquals(3_555_000L, back)
    }

    @Test
    fun `a bearer that isn't renewed is not waited on, nor asked about again`() = runTest {
        var renewals = 0
        var back = false
        backgroundScope.launch {
            awaitNewBearer(expiresAt = { 10_000L }, renew = { renewals++ }, wallClock = { testScheduler.currentTime })
            back = true
        }

        advanceTimeBy(29_999)
        assertEquals(0, renewals)
        advanceTimeBy(600_000)

        assertEquals(1, renewals)
        assertEquals(false, back)
    }
}
