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
    fun `no host at all, and no host is asked`() {
        // Every request would go to this server, as to a proxy, so one to a
        // host that does not resolve is seen as well.
        val proxy = LocalServer { _, _ -> null }
        val keys = listOf("http.proxyHost", "http.proxyPort", "https.proxyHost", "https.proxyPort")
        val before = keys.map { System.getProperty(it) }
        try {
            val port = proxy.origin.substringAfterLast(':')
            keys.zip(listOf("127.0.0.1", port, "127.0.0.1", port)).forEach { (k, v) -> System.setProperty(k, v) }
            refused("https://", "http://", " https:// ", "https:///", "HTTPS://", "https:", "https:/", "/", "//")
            assertEquals(emptyList<String>(), proxy.seen.toList())
        } finally {
            keys.zip(before).forEach { (k, v) -> if (v == null) System.clearProperty(k) else System.setProperty(k, v) }
            proxy.stop()
        }
    }

    @Test
    fun `an unknown scheme`() = refused("ftp:media.example.org", "no-such.invalid://media.example.org")
}
