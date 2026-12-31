package cloud.nalet.chino.tv.data

import cloud.nalet.chino.tv.data.api.ChinoApi
import cloud.nalet.chino.tv.data.api.RequestAccount
import cloud.nalet.chino.tv.data.api.WrongAnswer
import cloud.nalet.chino.tv.data.model.WrongSaid
import cloud.nalet.chino.tv.data.model.WrongState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.SerializationException
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.Response

/**
 * What the app keeps of wrong movie, wrong show and wrong episode (6.C31):
 * what a press asks and what becomes of it, whatever is read meanwhile and
 * whoever is signed in. A server and a clock of the test's own.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class WrongTitlesTest {
    /** A press as the server got it, answered when the test says. */
    private class Press(val method: String, val itemId: String, val account: String) {
        val answer = CompletableDeferred<Response<WrongAnswer>>()
        var abandoned = false
    }

    private class Server {
        val presses = mutableListOf<Press>()

        val api: ChinoApi = object : ChinoApi by unasked() {
            override suspend fun reportWrong(id: String, account: RequestAccount) = take("PUT", id, account)
            override suspend fun takeBackWrong(id: String, account: RequestAccount) = take("DELETE", id, account)
        }

        private suspend fun take(method: String, id: String, account: RequestAccount): Response<WrongAnswer> {
            val press = Press(method, id, account.accountId).also(presses::add)
            return try {
                press.answer.await()
            } catch (e: CancellationException) {
                press.abandoned = true
                throw e
            }
        }

        fun last() = presses.last()

        fun says(state: WrongState?) = last().answer.complete(Response.success(WrongAnswer(WrongSaid.Says(state))))

        fun refuses(code: Int) = last().answer.complete(Response.error(code, "{}".toResponseBody("application/json".toMediaType())))

        fun fails(e: Exception) = last().answer.completeExceptionally(e)
    }

    private val server = Server()

    private fun test(body: suspend TestScope.(WrongTitles) -> Unit) = runTest(StandardTestDispatcher()) {
        body(WrongTitles(server.api, backgroundScope))
    }

    private val ada = RequestAccount("ada")
    private val ben = RequestAccount("ben")

    private fun WrongTitles.of(account: String = "ada", id: String = "m1") = shown.value[WrongKey(account, id)] ?: WrongShown()

    private fun WrongTitles.hears(state: WrongState?, askedAt: Long = mark(), account: String = "ada", id: String = "m1") =
        read(account, id, WrongSaid.Says(state), askedAt)

    private val reported = WrongShown(WrongState.Reported)

    @Test
    fun `a press reports at once, under the account, and takes the server's answer`() = test { titles ->
        titles.press(ada, "m1")
        assertEquals("changed at the press", reported, titles.of())
        runCurrent()
        assertEquals("PUT", server.last().method)
        assertEquals("m1", server.last().itemId)
        assertEquals("ada", server.last().account)
        server.says(WrongState.Reported)
        runCurrent()
        assertEquals(reported, titles.of())
    }

    @Test
    fun `pressed again while reported it takes the word back`() = test { titles ->
        titles.hears(WrongState.Reported)
        titles.press(ada, "m1")
        assertEquals(WrongShown(), titles.of())
        runCurrent()
        assertEquals("DELETE", server.last().method)
        server.says(null)
        runCurrent()
        assertEquals(WrongShown(), titles.of())
    }

    @Test
    fun `corrected and checked are reported again`() = test { titles ->
        for ((i, state) in listOf(WrongState.Corrected, WrongState.Checked).withIndex()) {
            titles.hears(state, id = "t$i")
            titles.press(ada, "t$i")
            assertEquals(reported, titles.of(id = "t$i"))
            runCurrent()
            assertEquals("PUT", server.last().method)
        }
    }

    @Test
    fun `the answer's state is the state, whatever was asked`() = test { titles ->
        titles.press(ada, "m1")
        runCurrent()
        server.says(null)
        runCurrent()
        assertEquals(WrongShown(), titles.of())
    }

    /** Each way of not arriving, after a press that would report a checked
     *  title: back to checked, "not sent", and the next press is a PUT again. */
    private fun notSent(fail: () -> Unit) = test { titles ->
        titles.hears(WrongState.Checked)
        titles.press(ada, "m1")
        runCurrent()
        fail()
        runCurrent()
        assertEquals(WrongShown(WrongState.Checked, failed = true), titles.of())
        titles.press(ada, "m1")
        assertEquals("the next press drops not sent", reported, titles.of())
        runCurrent()
        assertEquals("PUT", server.last().method)
        assertEquals(2, server.presses.size)
    }

    @Test fun `401 is not sent`() = notSent { server.refuses(401) }
    @Test fun `403 is not sent`() = notSent { server.refuses(403) }
    @Test fun `404 is not sent`() = notSent { server.refuses(404) }
    @Test fun `429 is not sent`() = notSent { server.refuses(429) }
    @Test fun `503 is not sent`() = notSent { server.refuses(503) }
    @Test fun `no network is not sent`() = notSent { server.fails(java.io.IOException("unreachable")) }
    @Test fun `a body that can't be read is not sent`() = notSent { server.fails(SerializationException("no JSON")) }

    @Test
    fun `an answer without a state is not sent`() = notSent {
        server.last().answer.complete(Response.success(WrongAnswer()))
    }

    @Test
    fun `a success that is no 200 is not sent`() = notSent {
        server.last().answer.complete(Response.success(201, WrongAnswer(WrongSaid.Says(WrongState.Reported))))
    }

    @Test
    fun `a take back that fails stays reported, and the next press takes back again`() = test { titles ->
        titles.hears(WrongState.Reported)
        titles.press(ada, "m1")
        runCurrent()
        server.refuses(503)
        runCurrent()
        assertEquals(WrongShown(WrongState.Reported, failed = true), titles.of())
        titles.press(ada, "m1")
        runCurrent()
        assertEquals("DELETE", server.last().method)
    }

    @Test
    fun `no answer in 15 seconds is not sent, and the request is given up`() = test { titles ->
        titles.press(ada, "m1")
        runCurrent()
        advanceTimeBy(14_999)
        runCurrent()
        assertEquals("still waited for", reported, titles.of())
        advanceTimeBy(1)
        runCurrent()
        assertEquals(WrongShown(failed = true), titles.of())
        assertTrue(server.last().abandoned)
    }

    @Test
    fun `one request for each title at a time, further presses ignored`() = test { titles ->
        titles.press(ada, "m1")
        titles.press(ada, "m1")
        titles.press(ada, "m1")
        runCurrent()
        titles.press(ada, "m1")
        runCurrent()
        assertEquals(1, server.presses.size)
        assertEquals(reported, titles.of())
        // Another title is another request.
        titles.press(ada, "m2")
        runCurrent()
        assertEquals(listOf("m1", "m2"), server.presses.map { it.itemId })
    }

    @Test
    fun `a read asked before the answer doesn't undo it`() = test { titles ->
        titles.press(ada, "m1")
        runCurrent()
        val asked = titles.mark()
        server.says(WrongState.Reported)
        runCurrent()
        titles.hears(null, askedAt = asked)
        assertEquals(reported, titles.of())
        // One asked after it says what is so by then.
        titles.hears(WrongState.Corrected)
        assertEquals(WrongShown(WrongState.Corrected), titles.of())
    }

    @Test
    fun `a read during a press isn't shown, and stands where the press fails, without not sent`() = test { titles ->
        titles.press(ada, "m1")
        runCurrent()
        titles.hears(WrongState.Checked)
        assertEquals("not shown while the press runs", reported, titles.of())
        server.refuses(503)
        runCurrent()
        assertEquals(WrongShown(WrongState.Checked), titles.of())
    }

    @Test
    fun `a read during a press that says what stood before leaves not sent`() = test { titles ->
        titles.press(ada, "m1")
        runCurrent()
        titles.hears(null)
        server.refuses(503)
        runCurrent()
        assertEquals(WrongShown(failed = true), titles.of())
    }

    @Test
    fun `a later read with the same state keeps not sent, another state drops it`() = test { titles ->
        titles.press(ada, "m1")
        runCurrent()
        server.refuses(503)
        runCurrent()
        titles.hears(null)
        assertEquals(WrongShown(failed = true), titles.of())
        titles.hears(WrongState.Reported)
        assertEquals(reported, titles.of())
    }

    @Test
    fun `a read that says nothing keeps what there is`() = test { titles ->
        titles.hears(WrongState.Checked)
        titles.read("ada", "m1", WrongSaid.Unsaid, titles.mark())
        assertEquals(WrongShown(WrongState.Checked), titles.of())
        titles.hears(null)
        assertEquals("null is no word", WrongShown(), titles.of())
    }

    @Test
    fun `an older read that arrives after a newer one is left out`() = test { titles ->
        val older = titles.mark()
        titles.hears(WrongState.Corrected)
        titles.hears(WrongState.Reported, askedAt = older)
        assertEquals(WrongShown(WrongState.Corrected), titles.of())
    }

    @Test
    fun `another account starts empty, and a late answer goes to the one that pressed`() = test { titles ->
        titles.press(ada, "m1")
        runCurrent()
        assertEquals(WrongShown(), titles.of("ben"))
        // Ben presses the same title while ada's request is out: his own.
        titles.press(ben, "m1")
        runCurrent()
        assertEquals(listOf("ada", "ben"), server.presses.map { it.account })
        server.presses[0].answer.complete(Response.success(WrongAnswer(WrongSaid.Says(WrongState.Checked))))
        runCurrent()
        assertEquals(WrongShown(WrongState.Checked), titles.of("ada"))
        assertEquals("ben's is still on its way", reported, titles.of("ben"))
        server.refuses(429)
        runCurrent()
        assertEquals(WrongShown(failed = true), titles.of("ben"))
        assertEquals(WrongShown(WrongState.Checked), titles.of("ada"))
    }

    @Test
    fun `an account that leaves takes its state with it, a late answer and all`() = test { titles ->
        titles.press(ada, "m1")
        titles.press(ben, "m1")
        runCurrent()
        titles.forget("ada")
        assertEquals(listOf("ben"), titles.shown.value.keys.map { it.accountId })
        // Its answer comes after it left: nothing of it is kept.
        server.presses[0].answer.complete(Response.success(WrongAnswer(WrongSaid.Says(WrongState.Reported))))
        runCurrent()
        assertEquals(listOf("ben"), titles.shown.value.keys.map { it.accountId })
        // Signed in again it starts empty, and a press of its own goes out.
        assertEquals(WrongShown(), titles.of("ada"))
        titles.press(ada, "m1")
        runCurrent()
        assertEquals(listOf("ada", "ben", "ada"), server.presses.map { it.account })
    }

    @Test
    fun `an answer for an account that left does not end its next press`() = test { titles ->
        titles.press(ada, "m1")
        runCurrent()
        titles.forget("ada")
        titles.press(ada, "m1")
        runCurrent()
        server.presses[0].answer.complete(Response.success(WrongAnswer(WrongSaid.Says(WrongState.Checked))))
        runCurrent()
        assertEquals("the new press still shows what it asks", reported, titles.of("ada"))
        titles.press(ada, "m1")
        runCurrent()
        assertEquals("and is still on its way", 2, server.presses.size)
    }

    private companion object {
        /** Every other request: none is made here. */
        fun unasked(): ChinoApi = java.lang.reflect.Proxy.newProxyInstance(
            ChinoApi::class.java.classLoader, arrayOf(ChinoApi::class.java),
        ) { _, method, _ -> throw IllegalStateException("not asked here: ${method.name}") } as ChinoApi
    }
}
