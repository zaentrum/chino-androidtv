package cloud.nalet.chino.tv.ui.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.getValue
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.media3.exoplayer.mediacodec.MediaCodecDecoderException
import androidx.media3.exoplayer.mediacodec.MediaCodecRenderer
import cloud.nalet.chino.tv.feedback.BugReporter
import cloud.nalet.chino.tv.feedback.bugFingerprint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/*
 * The automatic report of a player error (issue 64): one report, sent once it
 * is known how it ended, that says what the player did about the error and
 * whether the film went on.
 *
 * It opens at an error and gathers every step the recovery takes until the
 * film has played on or ended, the player has given up, the viewer has left,
 * or REPORT_LIMIT_MS have passed since the last error with the title
 * prepared. It is kept on disk from the first error on, so a process that
 * dies before then sends it at the next start, its outcome "unknown".
 *
 * The server keeps the context only of the first report of a fingerprint: a
 * recurrence adds a note without it. So the codes, the decoders and how it
 * ended - went_on, gave_up, or unsettled for all else - are the fingerprint
 * and the title. The steps stand in the context alone.
 */

/** How long after the last error the report waits for an outcome. */
const val REPORT_LIMIT_MS = 60_000L

/** Play after the last error that says the film went on. */
const val WENT_ON_MS = 5_000L

/** More between two looks at the playhead is a seek, not play. */
private const val MAX_PLAYED_BETWEEN_LOOKS_MS = 3_000L

/** Steps a report lists. */
private const val MAX_STEPS = 16

/**
 * What a decoder failure says of itself: the decoder, its diagnostic, and the
 * format it was fed, as fields of their own. Empty for another error.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
fun decoderFacts(error: PlaybackException): Map<String, String> = buildMap {
    for (cause in generateSequence<Throwable>(error) { it.cause }.take(8)) {
        val (name, diagnostic) = when (cause) {
            is MediaCodecDecoderException -> cause.codecInfo?.name to cause.diagnosticInfo
            is MediaCodecRenderer.DecoderInitializationException -> cause.codecInfo?.name to cause.diagnosticInfo
            else -> continue
        }
        name?.let { put("decoder", it) }
        diagnostic?.let { put("decoder_diagnostic", it) }
        break
    }
    val format = (error as? ExoPlaybackException)?.rendererFormat ?: return@buildMap
    format.sampleMimeType?.let { put("format_mime", it) }
    format.codecs?.let { put("format_codecs", it) }
    if (format.width > 0 && format.height > 0) put("format_size", "${format.width}x${format.height}")
    if (format.frameRate > 0) put("format_frame_rate", format.frameRate.toString())
    format.colorInfo?.let { put("format_colour", it.toLogString()) }
}

/** The errors of one play, gathered into reports. Main thread only. */
internal class PlayerErrorReports(
    private val bugReporter: BugReporter,
    private val scope: CoroutineScope,
) {
    private class Open(
        val id: String,
        val code: String,
        val description: String,
        val context: Map<String, String>,
    ) {
        val steps = mutableListOf<String>()
        var errors = 0
        var lastCode = code
        /** What the first error that named a decoder or a format said of it. */
        var facts: Map<String, String> = emptyMap()
        /** The decoder of the latest error that named one. */
        var lastDecoder: String? = null
        var playedMs = 0L
        var lastPositionMs: Long? = null
        var ready = false
        var paused = false
    }

    private var open: Open? = null
    private var limit: Job? = null

    /** The title is being prepared: the limit does not run then. */
    private var preparing = false

    /**
     * An error, and the [step] the recovery answered it with. [context] is
     * the play's as it failed, the first error's being the report's; [facts]
     * what a decoder failure says of itself ([decoderFacts]); [playWhenReady]
     * the player's as it failed.
     */
    fun error(
        code: String,
        description: String,
        context: Map<String, String>,
        facts: Map<String, String>,
        step: String,
        playWhenReady: Boolean,
    ) {
        val report = open ?: Open(java.util.UUID.randomUUID().toString(), code, description, context)
            .also { open = it }
        report.errors++
        report.lastCode = code
        if (report.facts.isEmpty() || "decoder" !in report.facts && "decoder" in facts) report.facts = facts
        facts["decoder"]?.let { report.lastDecoder = it }
        add(report, step, playWhenReady)
        startLimit()
    }

    /** A step taken without an error (a stall) while a report is open. */
    fun step(step: String, playWhenReady: Boolean) {
        open?.let { add(it, step, playWhenReady) }
    }

    /** The title is being prepared, for the first time or anew. */
    fun preparing() {
        preparing = true
        limit?.cancel()
    }

    /** It is prepared: the limit runs from here. */
    fun prepared() {
        preparing = false
        if (open != null) startLimit()
    }

    private fun startLimit() {
        limit?.cancel()
        if (preparing) return
        limit = scope.launch {
            delay(REPORT_LIMIT_MS)
            // A player still on its way, neither ready nor paused (a try in
            // place counts), has no outcome yet: one trouble, one report.
            val report = open ?: return@launch
            if (!report.ready && !report.paused) startLimit() else close("not_yet")
        }
    }

    /** A look at the player, about once a second. */
    fun look(positionMs: Long, ready: Boolean, playWhenReady: Boolean) {
        val report = open ?: return
        report.ready = ready
        report.paused = !playWhenReady
        val before = report.lastPositionMs
        report.lastPositionMs = positionMs.takeIf { ready && playWhenReady }
        // Play in pieces between waits is not the film going on.
        if (!ready) report.playedMs = 0
        if (!ready || !playWhenReady || before == null) return
        val played = positionMs - before
        if (played in 1..MAX_PLAYED_BETWEEN_LOOKS_MS) report.playedMs += played
        if (report.playedMs >= WENT_ON_MS) close("went_on")
    }

    /** The title played to its end. */
    fun ended() = close("went_on")

    /** The play ended with an error page. */
    fun gaveUp() = close("gave_up")

    /** The player screen closed. */
    fun left() = close("left")

    private fun add(report: Open, step: String, playWhenReady: Boolean) {
        if (report.steps.size < MAX_STEPS) report.steps += step
        // What played before this step says nothing of after it.
        report.playedMs = 0
        report.lastPositionMs = null
        report.ready = false
        report.paused = !playWhenReady
        bugReporter.hold(report.id, send = false) { asReport(report, "unknown") }
    }

    private fun close(outcome: String) {
        val report = open ?: return
        open = null
        limit?.cancel()
        bugReporter.hold(report.id, send = true) { asReport(report, outcome) }
    }

    private fun asReport(report: Open, outcome: String): BugReporter.Auto {
        val decoder = report.facts["decoder"]
        val lastCode = report.lastCode.takeIf { it != report.code }
        val lastDecoder = report.lastDecoder?.takeIf { it != decoder }
        // What a ticket is told apart by, and all its title says; the outcome
        // early, where the server's cut of a long title leaves it.
        val apart = listOfNotNull(
            report.code,
            if (outcome == "went_on" || outcome == "gave_up") outcome else "unsettled",
            lastCode,
            decoder,
            lastDecoder,
        )
        return BugReporter.Auto(
            kind = "player",
            title = apart.joinToString(", "),
            description = report.description,
            fingerprint = bugFingerprint(name = apart.joinToString("|"), message = null),
            gaveUp = outcome == "gave_up",
            context = buildMap {
                putAll(report.context)
                putAll(report.facts)
                lastDecoder?.let { put("last_decoder", it) }
                put("recovery", report.steps.joinToString(", "))
                put("outcome", outcome)
                put("errors", report.errors.toString())
                if (report.lastCode != report.code) put("last_code", report.lastCode)
                // Where the film was left to stand: ready or not, paused or not.
                if (outcome == "left" || outcome == "not_yet") {
                    put("ready", report.ready.toString())
                    put("paused", report.paused.toString())
                }
            },
        )
    }
}

/** Looks at [player] once a second, for the report of an error it is past. */
@Composable
internal fun WatchErrorOutcome(player: Player, look: (positionMs: Long, ready: Boolean, playWhenReady: Boolean) -> Unit) {
    val latest by rememberUpdatedState(look)
    LaunchedEffect(player) {
        while (true) {
            delay(1_000)
            latest(player.currentPosition, player.playbackState == Player.STATE_READY, player.playWhenReady)
        }
    }
}
