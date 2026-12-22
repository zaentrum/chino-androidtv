package cloud.nalet.chino.tv.ui.player

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import cloud.nalet.chino.tv.data.api.RetrofitFactory
import cloud.nalet.chino.tv.data.play.PlayAnswer
import cloud.nalet.chino.tv.data.play.PlaySession
import cloud.nalet.chino.tv.data.play.SessionState
import kotlinx.coroutines.runBlocking
import java.io.IOException
import java.io.InterruptedIOException

/*
 * The play session's pass on every address a player asks: an address is built
 * once, as the play starts, and asked with the pass that holds as it is
 * asked. So a session opened anew - one that ran out, or one opened again
 * after the player was left - needs no other player.
 */

private val PASS_PARAM = Regex("""([?&]stream=)[^&#]*""")

/** [url] asked with [pass] in place of the one in its `stream=`; unchanged
 *  where it has none. */
internal fun withPass(url: String, pass: String): String = url.replace(PASS_PARAM) { it.groupValues[1] + pass }

/**
 * [url] as this session has it asked now: with its pass while it is open. It
 * waits while the session is not there to ask with yet - opening, streams in
 * the way, or the player left - so it is not for the main thread. Where the
 * session fell away after it had been open, the account's own token
 * ([accountToken]) takes its place; where none ever was, the address stays as
 * it was built.
 */
internal fun PlaySession.sign(url: String, accountToken: () -> String): String {
    if (!PASS_PARAM.containsMatchIn(url)) return url
    var now = state.value
    if (now == SessionState.Opening || now is SessionState.Busy || now == SessionState.Parked) {
        now = try {
            runBlocking { settled() }
        } catch (e: InterruptedException) {
            // The player was released while it waited.
            throw InterruptedIOException("the player was released").apply { initCause(e) }
        }
    }
    return when (now) {
        is SessionState.Open -> withPass(url, now.pass)
        SessionState.None -> {
            val token = if (hadSession) runCatching(accountToken).getOrNull() else null
            if (token.isNullOrEmpty()) url else withPass(url, token)
        }
        else -> url
    }
}

/**
 * Every request of a player's, on its way out: asked at the address [sign]
 * makes of it. Where the server could not check the session
 * (`session_unchecked`) it is asked again after the wait the server names, so
 * the player sees no failure and goes down no quality; where the session has
 * ended (`session_ended`), [ended] hears of it.
 */
internal class SessionDataSource(
    private val upstream: DataSource,
    private val sign: (String) -> String,
    private val ended: () -> Unit,
    /** True while a request waits to be asked again. */
    private val held: (Boolean) -> Unit,
    /** Whether an unchecked request waits, or fails for its asker. */
    private val waits: Boolean,
    private val pause: (Long) -> Unit,
) : DataSource {
    /** The address as the player wrote it, and as it was sent. */
    private var written: Uri? = null
    private var sent: Uri? = null

    override fun addTransferListener(transferListener: TransferListener) = upstream.addTransferListener(transferListener)

    override fun open(dataSpec: DataSpec): Long {
        var holding = false
        try {
            while (true) {
                val url = dataSpec.uri.toString()
                val signed = sign(url)
                val request = if (signed == url) dataSpec else dataSpec.withUri(Uri.parse(signed))
                written = dataSpec.uri
                sent = request.uri
                try {
                    return upstream.open(request)
                } catch (e: IOException) {
                    when (sessionRefusal(e)) {
                        SESSION_ENDED -> ended()
                        SESSION_UNCHECKED -> if (waits) {
                            if (!holding) {
                                holding = true
                                held(true)
                            }
                            upstream.close()
                            try {
                                pause(retryAfterMs(e as HttpDataSource.InvalidResponseCodeException))
                            } catch (i: InterruptedException) {
                                throw InterruptedIOException("the player was released").apply { initCause(i) }
                            }
                            continue
                        }
                    }
                    throw e
                }
            }
        } finally {
            if (holding) held(false)
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int = upstream.read(buffer, offset, length)

    /** The address read: as the player wrote it where no redirect moved it,
     *  so that no pass is kept with what is cached or reported. */
    override fun getUri(): Uri? = upstream.uri.let { if (it != null && it == sent) written else it }

    override fun getResponseHeaders(): Map<String, List<String>> = upstream.responseHeaders

    override fun close() = upstream.close()

    class Factory(
        private val upstream: DataSource.Factory,
        private val sign: (String) -> String,
        private val ended: () -> Unit = {},
        private val held: (Boolean) -> Unit = {},
        private val waits: Boolean = true,
        private val pause: (Long) -> Unit = { Thread.sleep(it) },
    ) : DataSource.Factory {
        override fun createDataSource(): DataSource =
            SessionDataSource(upstream.createDataSource(), sign, ended, held, waits, pause)
    }
}

/** A player's load errors in a play session: a link refused as its session's
 *  end is not asked again, and no refusal for a session puts another quality
 *  in its place (which the library would do for a 410 and a 503). */
open class SessionLoadErrorPolicy : DefaultLoadErrorHandlingPolicy() {
    override fun getRetryDelayMsFor(info: LoadErrorHandlingPolicy.LoadErrorInfo): Long =
        if (sessionRefusal(info.exception) == SESSION_ENDED) C.TIME_UNSET else super.getRetryDelayMsFor(info)

    override fun getFallbackSelectionFor(
        fallbackOptions: LoadErrorHandlingPolicy.FallbackOptions,
        loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo,
    ): LoadErrorHandlingPolicy.FallbackSelection? =
        if (sessionRefusal(loadErrorInfo.exception) != null) {
            null
        } else {
            super.getFallbackSelectionFor(fallbackOptions, loadErrorInfo)
        }
}

/** A play request refused for its session: `session_ended` (410), or
 *  `session_unchecked` (503), where nothing was played and nothing has ended.
 *  Null for any other failure. */
internal fun sessionRefusal(e: Throwable?): String? {
    val answer = e as? HttpDataSource.InvalidResponseCodeException ?: return null
    if (answer.responseCode != 410 && answer.responseCode != 503) return null
    val error = runCatching {
        RetrofitFactory.json.decodeFromString(PlayAnswer.serializer(), answer.responseBody.decodeToString()).error
    }.getOrNull()
    return error?.takeIf {
        (it == SESSION_ENDED && answer.responseCode == 410) || (it == SESSION_UNCHECKED && answer.responseCode == 503)
    }
}

/** [sessionRefusal] of the request a player stopped on. */
internal fun sessionRefusalOf(error: PlaybackException): String? = sessionRefusal(error.cause)

/** The Retry-After of [answer], a second where it names none worth waiting. */
private fun retryAfterMs(answer: HttpDataSource.InvalidResponseCodeException): Long {
    val seconds = answer.headerFields.entries.firstOrNull { it.key.equals("Retry-After", ignoreCase = true) }
        ?.value?.firstOrNull()?.trim()?.toLongOrNull()
    return (seconds?.takeIf { it in 1..10 } ?: 1L) * 1000L
}

internal const val SESSION_ENDED = "session_ended"
internal const val SESSION_UNCHECKED = "session_unchecked"

/** After a session's refusal the player is loaded again at once, and then no
 *  sooner than this after that. */
internal const val SESSION_RELOAD_GAP_MS = 5_000L
