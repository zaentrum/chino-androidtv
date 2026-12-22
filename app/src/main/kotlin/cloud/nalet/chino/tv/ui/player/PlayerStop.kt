package cloud.nalet.chino.tv.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import cloud.nalet.chino.tv.R
import cloud.nalet.chino.tv.data.api.LoadFailure
import cloud.nalet.chino.tv.data.api.kindOfStatus
import cloud.nalet.chino.tv.data.api.loadFailureOf
import cloud.nalet.chino.tv.ui.settings.BugReportState
import cloud.nalet.chino.tv.ui.settings.REPORT_SENT
import cloud.nalet.chino.tv.ui.theme.ChinoButton
import cloud.nalet.chino.tv.ui.theme.ChinoError
import cloud.nalet.chino.tv.ui.theme.ChinoFg
import cloud.nalet.chino.tv.ui.theme.ChinoFocus
import cloud.nalet.chino.tv.ui.theme.ChinoMuted
import cloud.nalet.chino.tv.ui.theme.ChinoText
import cloud.nalet.chino.tv.ui.theme.asPress
import retrofit2.HttpException
import java.io.IOException

/*
 * A play that stopped for good (section 11.17 of the specification): why, by
 * the causes of its errors chapter (17.7, 17.11, 17.16), and the page that
 * says so and offers what helps.
 */

/** Why a play stopped for good. */
enum class StopCause {
    /** No answer: the connection dropped, or the server didn't reply. */
    NoAnswer,

    /** The server answered with an error of its own (5xx). */
    ServerProblem,

    /** An answer the app couldn't read: the server's problem too. */
    Unreadable,

    /** 429. */
    Busy,

    /** Another 4xx. */
    Rejected,

    /** 401, on a token just signed anew or on asking for one. */
    SignInRefused,

    /** Something else: the engine's code says what. */
    Stopped,

    /** 403: the account may not play it. */
    NoAccess,

    /** 404 or 410 on the stream's playlists: the title is gone. */
    Removed,
    ;

    /** Trying again can help: it brings back no title that is gone, and no
     *  access. */
    val canTryAgain: Boolean get() = this != NoAccess && this != Removed
}

/** Why a play stopped on a player's error: by the status the failed request
 *  for [failedUrl] was answered with, else by the engine's [code]. */
fun stopCauseOf(code: String, httpStatus: Int?, failedUrl: String?): StopCause = when {
    httpStatus == null -> if (code in NO_ANSWER_CODES) StopCause.NoAnswer else StopCause.Stopped
    kindOfStatus(httpStatus) == LoadFailure.Kind.NotFound && failedUrl?.contains(".m3u8") == true -> StopCause.Removed
    else -> stopCauseOf(kindOfStatus(httpStatus))
}

/** Why a title couldn't be prepared: [e], a request that failed before
 *  there was a player. */
fun stopCauseOf(e: Throwable): StopCause =
    if (e is HttpException || e is IOException) stopCauseOf(loadFailureOf(e).kind) else StopCause.Unreadable

// A 404 here is of a segment, or of the stream token: not of the title.
private fun stopCauseOf(kind: LoadFailure.Kind): StopCause = when (kind) {
    LoadFailure.Kind.Connection -> StopCause.NoAnswer
    LoadFailure.Kind.Server -> StopCause.ServerProblem
    LoadFailure.Kind.Busy -> StopCause.Busy
    LoadFailure.Kind.Rejected, LoadFailure.Kind.NotFound -> StopCause.Rejected
    LoadFailure.Kind.Forbidden -> StopCause.NoAccess
    LoadFailure.Kind.SignedOut -> StopCause.SignInRefused
}

/** Media3's names for a request nothing answered. */
private val NO_ANSWER_CODES = setOf(
    "ERROR_CODE_IO_NETWORK_CONNECTION_FAILED",
    "ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT",
)

/** What the stop is headed: what couldn't happen, or what is true of the
 *  title instead. */
@Composable
private fun StopCause.heading(): String = when (this) {
    StopCause.Removed -> stringResource(R.string.gone_title, stringResource(R.string.player_stop_what))
    StopCause.NoAccess -> stringResource(R.string.forbidden_title, stringResource(R.string.forbidden_this))
    else -> stringResource(R.string.player_stop_title)
}

/** The cause's sentence; null where the heading says it. */
@Composable
private fun StopCause.sentence(): String? = when (this) {
    StopCause.NoAnswer -> stringResource(R.string.load_error_body)
    StopCause.ServerProblem, StopCause.Unreadable -> stringResource(R.string.load_error_body_server)
    StopCause.Busy -> stringResource(R.string.load_error_body_busy)
    StopCause.Rejected -> stringResource(R.string.load_error_body_rejected)
    StopCause.SignInRefused -> stringResource(R.string.player_stop_sign_in)
    StopCause.Stopped -> stringResource(R.string.player_stop_stopped)
    StopCause.NoAccess, StopCause.Removed -> null
}

/**
 * The page of a play that stopped: what couldn't happen and why, [details]
 * (the status, the engine's code), and what helps - "try again", filled, with
 * the focus on it and "back" beside it; "back" alone, with the focus, where
 * trying again can't help. Under them "report this problem" ([onReport];
 * null where the server takes no reports), which says in its place how the
 * [report] went. BACK leaves the player, as "back" does.
 */
@Composable
internal fun PlayerStopScreen(
    cause: StopCause,
    details: String?,
    onTryAgain: () -> Unit,
    onBack: () -> Unit,
    report: BugReportState,
    onReport: (() -> Unit)?,
) {
    val first = remember { FocusRequester() }
    // The button of a report that is filed goes, and the focus with it; so it
    // does with "try again", where another cause leaves "back" alone.
    LaunchedEffect(report is BugReportState.Filed, cause.canTryAgain) { runCatching { first.requestFocus() } }
    Box(
        modifier = Modifier.fillMaxSize().background(Color.Black).padding(48.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.widthIn(max = 640.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                text = cause.heading(),
                style = MaterialTheme.typography.titleLarge,
                color = ChinoFg,
                textAlign = TextAlign.Center,
            )
            cause.sentence()?.let {
                Text(text = it, style = MaterialTheme.typography.bodyLarge, color = ChinoText, textAlign = TextAlign.Center)
            }
            Row(
                modifier = Modifier.padding(top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(ChinoFocus.ControlGap),
            ) {
                if (cause.canTryAgain) {
                    ChinoButton(
                        onClick = { asPress(onTryAgain) },
                        modifier = Modifier.focusRequester(first),
                        container = MaterialTheme.colorScheme.primary,
                        content = MaterialTheme.colorScheme.onPrimary,
                        filled = true,
                    ) { Text(stringResource(R.string.load_error_retry)) }
                    ChinoButton(onClick = onBack) { Text(stringResource(R.string.load_error_back)) }
                } else {
                    ChinoButton(
                        onClick = onBack,
                        modifier = Modifier.focusRequester(first),
                        container = MaterialTheme.colorScheme.primary,
                        content = MaterialTheme.colorScheme.onPrimary,
                        filled = true,
                    ) { Text(stringResource(R.string.load_error_back)) }
                }
            }
            val shown = if (cause == StopCause.Unreadable) stringResource(R.string.player_stop_unreadable) else details
            if (!shown.isNullOrBlank()) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = stringResource(R.string.load_error_details),
                        style = MaterialTheme.typography.titleSmall,
                        color = ChinoMuted,
                    )
                    Text(text = shown, style = MaterialTheme.typography.bodySmall, color = ChinoMuted)
                }
            }
            StopReport(report, onReport)
        }
    }
}

/** The report of a stop: its button, and once it is filed its number, worded
 *  as Settings' report is. */
@Composable
private fun StopReport(report: BugReportState, onReport: (() -> Unit)?) {
    if (report is BugReportState.Filed) {
        Text(
            text = if (report.duplicate) "Added to existing bug #${report.id}" else "Filed bug #${report.id}",
            color = ChinoFg,
            fontWeight = FontWeight.SemiBold,
        )
        Text(text = REPORT_SENT, color = ChinoMuted, fontSize = 13.sp)
        return
    }
    if (onReport == null) return
    if (report is BugReportState.Failed) Text(text = report.message, color = ChinoError, fontSize = 13.sp)
    // A press while a report is on its way sends no second one.
    ChinoButton(onClick = { if (report !is BugReportState.Sending) onReport() }) {
        Text(if (report is BugReportState.Sending) "sending the report…" else "report this problem")
    }
}
