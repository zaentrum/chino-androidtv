package cloud.nalet.chino.tv.data

import cloud.nalet.chino.tv.data.auth.OidcDiscovery
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * A server whose sign-in addresses are none, the issuer it names in
 * /api/config or an endpoint of that issuer: discovery fails, and nothing is
 * thrown at the screen or left for a later request. No name here resolves.
 */
class MalformedIssuerTest {
    private val servers = mutableListOf<LocalServer>()

    @After
    fun stop() = servers.forEach { it.stop() }

    private fun server(answer: (String) -> String?) =
        LocalServer { _, path -> answer(path)?.let { 200 to it } }.also { servers += it }

    @Test
    fun `an issuer that is no address`() {
        for (issuer in listOf(
            "id.example.org",
            "https://id example.org/realms/name",
            "https://id.example.org:port",
            "https://",
            "",
        )) {
            val server = server { path ->
                when (path) {
                    "/api/healthz" -> """{"product":"chino"}"""
                    "/api/config" -> """{"oidcIssuer":"$issuer"}"""
                    else -> null
                }
            }
            val result = runBlocking { ServerBootstrap.probe(server.origin) }
            assertEquals(
                issuer,
                BootstrapResult.Fail.Kind.DEVICE_GRANT_UNSUPPORTED,
                (result as BootstrapResult.Fail).kind,
            )
        }
    }

    @Test
    fun `an endpoint that is no address`() {
        val good = "https://id.example.org/token"
        val bad = "https://id example.org/token"
        for ((device, token) in listOf(bad to good, good to bad)) {
            val server = server { """{"device_authorization_endpoint":"$device","token_endpoint":"$token"}""" }
            assertNull("$device, $token", runBlocking { OidcDiscovery.discover(server.origin) })
        }
    }
}
