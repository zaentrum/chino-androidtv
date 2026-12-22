package cloud.nalet.chino.tv.ui.auth

import cloud.nalet.chino.tv.data.LocalServer
import cloud.nalet.chino.tv.data.auth.DeviceAuthorization
import cloud.nalet.chino.tv.data.auth.OidcDeviceClient
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.SerializationException
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * A sign-in whose answer is a success the app can't read: the screen says so
 * with the status under details, and neither the screen nor the exception
 * quotes the answer, which may hold tokens.
 */
@RunWith(RobolectricTestRunner::class)
class UnreadableSignInAnswerTest {
    @Volatile private var body = ""

    private val signIn = LocalServer { _, _ -> 200 to body }

    @After fun stop() = signIn.stop()

    private val client = OidcDeviceClient(
        deviceAuthEndpoint = "${signIn.origin}/device",
        tokenEndpoint = "${signIn.origin}/token",
        userinfoEndpoint = "${signIn.origin}/userinfo",
        clientId = "chino",
    )

    private val code = DeviceAuthorization(
        deviceCode = "device-1", userCode = "WDJB-MJHT", verificationUri = "https://auth.example.com/device", expiresIn = 600, interval = 1,
    )

    /** What [ask] fails with, where the server answers [answer]. */
    private fun failure(answer: String, ask: suspend () -> Any): Throwable {
        body = answer
        return checkNotNull(runCatching { runBlocking { ask() } }.exceptionOrNull()) { "taken as an answer: $answer" }
    }

    private fun assertQuotesNothing(e: Throwable) {
        val said = e.stackTraceToString() + signInFailure(e)
        assertTrue(said, "secret" !in said)
    }

    @Test
    fun `tokens that can't be read, or an empty access token, sign nobody in and are not quoted`() {
        for (answer in listOf(
            """{"access_token":"secret-1","refresh_token":"secret-2","expires_in":"soon"}""",
            """{"access_token":"","refresh_token":"secret-2","expires_in":300}""",
            """{"refresh_token":"secret-2"}""",
            "<html>secret-3</html>",
        )) {
            val e = failure(answer) { client.pollForTokens(code) }
            assertEquals(AuthUiState.Error("The server's answer couldn't be read.", "HTTP 200 without readable tokens"), signInFailure(e))
            assertQuotesNothing(e)
        }
    }

    @Test
    fun `an empty refresh token is none`() {
        body = """{"access_token":"access-1","refresh_token":"","expires_in":300}"""
        assertEquals(null, runBlocking { client.pollForTokens(code) }.refreshToken)
    }

    @Test
    fun `a code that can't be read is not quoted`() {
        val e = failure("""{"device_code":"secret-1","expires_in":"soon"}""") { client.startDeviceAuthorization() }
        assertEquals(AuthUiState.Error("The server's answer couldn't be read.", "HTTP 200 without a readable code"), signInFailure(e))
        assertQuotesNothing(e)
    }

    @Test
    fun `the decoder's own words are never on the screen`() {
        assertEquals(
            AuthUiState.Error("The server's answer couldn't be read."),
            signInFailure(SerializationException("Unexpected token\nJSON input: {\"access_token\":\"secret-1\"}")),
        )
    }
}
