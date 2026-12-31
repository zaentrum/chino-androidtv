package cloud.nalet.chino.tv.ui.player

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import cloud.nalet.chino.tv.R
import cloud.nalet.chino.tv.data.api.LoadFailure
import cloud.nalet.chino.tv.data.play.OtherPlaySession
import cloud.nalet.chino.tv.ui.theme.AsksSomething
import cloud.nalet.chino.tv.ui.theme.ChinoBorder
import cloud.nalet.chino.tv.ui.theme.ChinoButton
import cloud.nalet.chino.tv.ui.theme.ChinoError
import cloud.nalet.chino.tv.ui.theme.ChinoFg
import cloud.nalet.chino.tv.ui.theme.ChinoFocus
import cloud.nalet.chino.tv.ui.theme.ChinoMonoFamily
import cloud.nalet.chino.tv.ui.theme.ChinoMuted
import cloud.nalet.chino.tv.ui.theme.ChinoSurface
import cloud.nalet.chino.tv.ui.theme.ChinoText
import cloud.nalet.chino.tv.ui.theme.causeSentence
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/*
 * What the players and Zap say where an account's limit refuses a stream or a
 * stream was stopped (section 17.10.1 of the specification): neither is a
 * failure, and no report is filed.
 */

/** The streams in the way of a player, as the dialog shows them. */
data class PlayingElsewhere(
    val maxStreams: Int,
    val sessions: List<OtherPlaySession>,
    /** The one being stopped now; its **stop** is busy. */
    val stopping: String? = null,
    /** Why the last **stop** did not go through. */
    val failure: LoadFailure? = null,
)

/** "18:42", on the TV's clock; null for a time that can't be read. */
internal fun sinceTime(startedAt: String?, zone: ZoneId = ZoneId.systemDefault()): String? =
    startedAt?.let {
        runCatching { DateTimeFormatter.ofPattern("HH:mm").format(Instant.parse(it).atZone(zone)) }.getOrNull()
    }

/**
 * **playing elsewhere**, the design system's dialog: how many devices the
 * account plays on at once, a row for each stream in the way - the device's
 * name, the title, since when - with **stop**, and **cancel**, the quiet
 * button, where the focus starts. BACK is cancel.
 */
@Composable
internal fun PlayingElsewhereDialog(
    elsewhere: PlayingElsewhere,
    onStop: (String) -> Unit,
    onCancel: () -> Unit,
) {
    AsksSomething()
    BackHandler(onBack = onCancel)
    val cancel = remember { FocusRequester() }
    // Also when a stream stopped took its row, and the focus with it.
    LaunchedEffect(elsewhere.sessions.map { it.id }) { runCatching { cancel.requestFocus() } }
    Box(
        modifier = Modifier.fillMaxSize().background(Color.Black),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .width(560.dp)
                .background(ChinoSurface)
                .border(1.dp, ChinoBorder, RectangleShape)
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                text = stringResource(R.string.play_elsewhere_title),
                style = MaterialTheme.typography.titleLarge,
                color = ChinoFg,
            )
            Text(text = elsewhereSentence(elsewhere.maxStreams), color = ChinoText, fontSize = 15.sp)
            Column(
                modifier = Modifier.heightIn(max = 240.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                elsewhere.sessions.forEach { session ->
                    StreamRow(
                        session = session,
                        busy = elsewhere.stopping == session.id,
                        // One at a time: a press while one is stopping does nothing.
                        onStop = { if (elsewhere.stopping == null) onStop(session.id) },
                    )
                }
            }
            elsewhere.failure?.let { failure ->
                // The design system's error banner: what didn't happen, and why.
                Column(
                    modifier = Modifier.border(1.dp, ChinoError, RectangleShape).padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(text = stringResource(R.string.play_stop_failed), color = ChinoError, fontSize = 14.sp)
                    causeSentence(failure)?.let { Text(text = it, color = ChinoText, fontSize = 14.sp) }
                }
            }
            ChinoButton(onClick = onCancel, modifier = Modifier.focusRequester(cancel)) {
                Text(stringResource(R.string.play_cancel))
            }
        }
    }
}

@Composable
private fun StreamRow(session: OtherPlaySession, busy: Boolean, onStop: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(ChinoFocus.ControlGap),
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = session.device.name,
                color = ChinoFg,
                fontFamily = ChinoMonoFamily,
                fontSize = 15.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            session.title?.takeIf { it.isNotBlank() }?.let {
                Text(text = it, color = ChinoText, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            sinceTime(session.startedAt)?.let { time ->
                val paused = session.state == "paused"
                Text(
                    text = stringResource(if (paused) R.string.play_paused_since else R.string.play_since, time),
                    color = ChinoMuted,
                    fontSize = 13.sp,
                )
            }
        }
        // Each row's **stop** says whose stream it stops.
        val device = session.device.name
        val title = session.title?.takeIf { it.isNotBlank() }
        val named = if (title == null) {
            stringResource(R.string.play_stop_device, device)
        } else {
            stringResource(R.string.play_stop_named, device, title)
        }
        ChinoButton(onClick = onStop, modifier = Modifier.semantics { contentDescription = named }) {
            if (busy) {
                PreparingSpinner(diameter = 14.dp, thickness = 2.dp)
                Spacer(Modifier.width(8.dp))
            }
            Text(stringResource(R.string.play_stop))
        }
    }
}

@Composable
private fun elsewhereSentence(maxStreams: Int): String = when {
    maxStreams <= 1 -> stringResource(R.string.play_elsewhere_one)
    maxStreams == 2 -> stringResource(R.string.play_elsewhere_two)
    else -> stringResource(R.string.play_elsewhere_many, maxStreams)
}

/**
 * The player's place once its stream was stopped: the design system's empty
 * state, as no access has it - "this stream was stopped", who stopped it, and
 * **back**, with the focus.
 */
@Composable
internal fun StreamStoppedScreen(by: String, name: String?, onBack: () -> Unit) {
    val back = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { back.requestFocus() } }
    Box(
        modifier = Modifier.fillMaxSize().background(Color.Black).padding(48.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                text = stringResource(R.string.play_stopped_title),
                style = MaterialTheme.typography.titleLarge,
                color = ChinoFg,
            )
            Text(
                text = when {
                    by != "admin" -> stringResource(R.string.play_stopped_self)
                    name == null -> stringResource(R.string.play_stopped_admin_unnamed)
                    else -> stringResource(R.string.play_stopped_admin, name)
                },
                style = MaterialTheme.typography.bodyLarge,
                color = ChinoText,
            )
            ChinoButton(
                onClick = onBack,
                modifier = Modifier.padding(top = 4.dp).focusRequester(back),
                container = MaterialTheme.colorScheme.primary,
                content = MaterialTheme.colorScheme.onPrimary,
                filled = true,
            ) { Text(stringResource(R.string.load_error_back)) }
        }
    }
}
