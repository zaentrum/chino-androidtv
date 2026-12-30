package cloud.nalet.chino.tv.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * A typed address that is no address: the check ends as for one where nothing
 * answers, and nothing is thrown at the screen. No name here resolves.
 */
class ServerAddressThatIsNoneTest {
    private fun refused(vararg typed: String) {
        for (address in typed) {
            val result = runBlocking { ServerBootstrap.probe(address) }
            assertEquals(address, BootstrapResult.Fail.Kind.UNREACHABLE, (result as BootstrapResult.Fail).kind)
        }
    }

    @Test
    fun `a port that is no number`() =
        refused("localhost:8765http:", "media.example.org:port", "https://media.example.org:99999")

    @Test
    fun `spaces`() = refused("my media server", "https://media example.org", "media.example.org: 8443")

    @Test
    fun `an empty host`() = refused(":8765", "https://:8765", "name@")

    @Test
    fun `an unknown scheme`() = refused("ftp:media.example.org", "no-such.invalid://media.example.org")
}
