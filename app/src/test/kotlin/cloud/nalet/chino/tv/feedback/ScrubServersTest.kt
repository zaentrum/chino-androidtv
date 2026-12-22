package cloud.nalet.chino.tv.feedback

import org.junit.Assert.assertEquals
import org.junit.Test

/** Issue 64: no report names a server, and it still names the code. */
class ScrubServersTest {
    private fun scrubbed(text: String, vararg hosts: String) = scrubServers(text, hosts.toList())

    @Test
    fun `the words a network failure is said in name no server`() {
        val cases = mapOf(
            "Failed to connect to media.example.org/192.0.2.7:443" to "Failed to connect to [server]/[server]:443",
            "failed to connect to nas/192.0.2.7 (port 443) from /192.0.2.9 (port 5000)" to
                "failed to connect to [server]/[server] (port 443) from /[server] (port 5000)",
            "Failed to connect to /[2001:db8::7]:443" to "Failed to connect to /[[server]]:443",
            "Unable to resolve host \"nas\": No address associated with hostname" to
                "Unable to resolve host \"[server]\": No address associated with hostname",
            "Hostname media.example.org not verified:" to "Hostname [server] not verified:",
            "CLEARTEXT communication to nas not permitted by network security policy" to
                "CLEARTEXT communication to [server] not permitted by network security policy",
            "java.net.UnknownHostException: nas" to "java.net.UnknownHostException: [server]",
            "GET https://media.example.org:8443/api/x?stream=abc failed" to "GET [server] failed",
            "GET http://[2001:db8::7]:8080/a failed" to "GET [server] failed",
            "at fe80::1%wlan0 and 2001:db8:0:0:0:0:0:7" to "at [server] and [server]",
            "DN: CN=*.example.org, DNS:media.example.org" to "DN: CN=[server], DNS:[server]",
        )
        cases.forEach { (said, clean) -> assertEquals(said, clean, scrubbed(said)) }
    }

    @Test
    fun `a certificate's names are hosts, whatever they start with`() {
        assertEquals("DN: CN=[server], O=x", scrubbed("DN: CN=cloud.other.org, O=x"))
        assertEquals(
            "subjectAltNames: [[server]]",
            scrubbed("subjectAltNames: [cloud.other.org, com.other.org, *.other.org, Tv.Other.Org]"),
        )
        assertEquals("DNS:[server]", scrubbed("DNS:net.other.org"))
    }

    @Test
    fun `a media type is no host`() {
        val types = "audio/vnd.dts audio/vnd.dts.hd application/vnd.apple.mpegurl video/vnd.on2.vp9 " +
            "format=Format(1, null, audio/vnd.dts.hd, en)"
        assertEquals(types, scrubbed(types))
    }

    @Test
    fun `the connected server is replaced however it is said`() {
        assertEquals("[server]:8096 refused, [server] too.", scrubbed("Nas:8096 refused, nas too.", "nas"))
        assertEquals("nasal", scrubbed("nasal", "nas"))
    }

    @Test
    fun `a stack trace, a decoder and a time stay as they are`() {
        val stack = """
            androidx.media3.exoplayer.ExoPlaybackException: Source error
            	at androidx.media3.exoplayer.ExoPlayerImplInternal.handleIoException(ExoPlayerImplInternal.java:736)
            	at cloud.nalet.chino.tv.ui.player.PlayerScreenKt${'$'}ExoPlayback${'$'}1.onPlayerError(PlayerScreen.kt:637)
            	at okhttp3.internal.connection.RealConnection.connectSocket(RealConnection.kt:295)
            	at android.os.Handler.dispatchMessage(Handler.java:106)
            Caused by: java.net.ConnectException: refused after 10000ms at 12:34:56
            Decoder failed: OMX.MTK.VIDEO.DECODER.HEVC, c2.mtk.hevc.decoder, omx.google.aac.decoder
            hvc1.2.4.L120.90 avc1.64001f mp4a.40.2 23.976 0.1.10 android.media.MediaCodec.error_neg_1 Foo::bar
        """.trimIndent()
        assertEquals(stack, scrubbed(stack))
    }
}
