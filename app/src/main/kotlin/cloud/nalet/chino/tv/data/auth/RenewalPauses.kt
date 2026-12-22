package cloud.nalet.chino.tv.data.auth

import android.os.SystemClock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/**
 * The pauses after a renewal the sign-in service gave no answer to (issue 92):
 * 5 s, 15 s, 30 s, then 60 s each, and from the start again after an answer.
 * Where the service names a time (Retry-After), that one instead, 5 minutes at
 * the most, and it is no step of the others. While a pause runs no renewal is
 * sent: it came to what the last one did. A person's press ([personPressed])
 * ends the wait: what they ask for is asked of the sign-in service at once.
 * One renewal is under way at a time already, under [TokenManager]'s lock.
 *
 * A pause about the service ([Renewal.NoAnswer.aboutService]) holds every
 * renewal; any other holds the renewals of the one sign-in it was about, and
 * another account's is sent.
 */
class RenewalPauses(private val time: TimeSource = SinceBoot) {
    /** A pause after a renewal without an answer, the [steps]th step of the
     *  pauses taken, [press] the count of presses as that one was sent. */
    private class Pause(
        val steps: Int,
        val since: TimeMark,
        val length: Duration,
        val press: Int,
        val noAnswer: Renewal.NoAnswer,
    )

    /** The pauses, under [SERVICE] the one that holds every renewal, else
     *  under the sign-in it holds. */
    @Volatile
    private var pauses: Map<String, Pause> = emptyMap()

    /** [send]'s renewal of the sign-in [of] (its refresh token). While a pause
     *  holds it, and nothing was pressed since the renewal before was sent,
     *  what that one came to instead, nothing sent. */
    suspend fun renewal(of: String = ONE, send: suspend () -> Renewal): Renewal {
        val press = presses
        val before = pauses
        listOfNotNull(before[SERVICE], before[of])
            .firstOrNull { it.press == press && it.since.elapsedNow() < it.length }
            ?.let { return it.noAnswer }
        val renewal = send()
        if (renewal !is Renewal.NoAnswer) {
            pauses = pauses - SERVICE - of
            return renewal
        }
        val under = if (renewal.aboutService) SERVICE else of
        val steps = before[under]?.steps ?: 0
        val named = renewal.retryAfter?.coerceAtMost(LONGEST_NAMED)
        val pause = Pause(
            steps = if (named == null) steps + 1 else steps,
            since = time.markNow(),
            length = named ?: PAUSES[minOf(steps, PAUSES.lastIndex)],
            press = press,
            noAnswer = renewal,
        )
        pauses = pauses + (under to pause)
        return renewal
    }

    companion object {
        private val PAUSES = listOf(5.seconds, 15.seconds, 30.seconds, 60.seconds)
        private val LONGEST_NAMED = 5.minutes

        /** No sign-in's refresh token is empty. */
        private const val SERVICE = ""

        /** The one sign-in of a caller that names none. */
        private const val ONE = "-"

        /** How often a person has pressed something in this process. */
        @Volatile
        private var presses = 0

        /** A person pressed something: what follows is asked for at once. */
        fun personPressed() {
            presses += 1
        }
    }
}

/** The time since the TV started, its sleep counted in: a pause goes on
 *  running while the TV sleeps. */
internal object SinceBoot : TimeSource {
    override fun markNow(): TimeMark {
        val at = SystemClock.elapsedRealtime()
        return object : TimeMark {
            override fun elapsedNow(): Duration = (SystemClock.elapsedRealtime() - at).milliseconds
        }
    }
}
