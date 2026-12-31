package cloud.nalet.chino.tv.ui.addons

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import cloud.nalet.chino.tv.data.addons.ACTION_TIMEOUT_MS
import cloud.nalet.chino.tv.data.addons.ActionOutcome
import cloud.nalet.chino.tv.data.addons.ActionRuns
import cloud.nalet.chino.tv.data.addons.ContentAction
import cloud.nalet.chino.tv.data.addons.ContentPlace
import cloud.nalet.chino.tv.data.addons.Contribution
import cloud.nalet.chino.tv.data.addons.ScopeTimers
import cloud.nalet.chino.tv.data.addons.StatusState
import cloud.nalet.chino.tv.data.addons.Timers
import cloud.nalet.chino.tv.data.addons.Toast
import cloud.nalet.chino.tv.data.addons.Toasts
import cloud.nalet.chino.tv.data.addons.actionFailed
import cloud.nalet.chino.tv.data.addons.questionOf
import cloud.nalet.chino.tv.data.addons.withinTime
import cloud.nalet.chino.tv.ui.theme.AsksSomething
import cloud.nalet.chino.tv.ui.theme.ChinoAccent
import cloud.nalet.chino.tv.ui.theme.ChinoBg
import cloud.nalet.chino.tv.ui.theme.ChinoBorder
import cloud.nalet.chino.tv.ui.theme.ChinoBorderHi
import cloud.nalet.chino.tv.ui.theme.ChinoButton
import cloud.nalet.chino.tv.ui.theme.ChinoDangerButton
import cloud.nalet.chino.tv.ui.theme.ChinoFg
import cloud.nalet.chino.tv.ui.theme.ChinoFocus
import cloud.nalet.chino.tv.ui.theme.ChinoSignalGreen
import cloud.nalet.chino.tv.ui.theme.ChinoSurface
import cloud.nalet.chino.tv.ui.theme.ChinoSurfaceHi
import cloud.nalet.chino.tv.ui.theme.ChinoText
import cloud.nalet.chino.tv.ui.theme.scrim
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay

/*
 * An addon's actions on a page of a TV (docs/chino, addons in the apps, 19.7,
 * figures 19.19 and 19.20; data/addons/ContributionActions.kt): a page for
 * one thing's buttons, and a list row's actions, which a held OK opens. An
 * action asks first where the addon declares a question - the dialog's focus
 * on **cancel**, no ✕ - and is sent for the account active while its button
 * rests, for 15 seconds at the most. Once the addon took it, its toast shows
 * and the content is read again; where it failed, the warning banner stands
 * until an action works or the page goes. What an action comes to after the
 * page went, or once another account is active, settles nothing.
 */

/** Where an action failed: the banner's sentence, and the how-many-th
 *  failure it is, so that a second one is heard again. */
data class ActionFailure(val sentence: String, val at: Int)

/**
 * The actions of the page of [c], whose content is read by [reads]: what its
 * buttons and its rows' actions do ([onAction], [busy]), the question that
 * shows ([asking]), the banner ([failure]) and the toasts ([shownToasts]).
 * [account] is the account active now; [send] sends an action for an
 * account; [readListAgain] asks for the list of contributions again. Its
 * sends run in [scope], which outlives the page: a request under way is not
 * stopped, it may have reached the addon already.
 */
@Stable
class PageActions(
    private val c: Contribution,
    private val reads: ContentPlace,
    private val timers: Timers,
    scope: CoroutineScope,
    private val account: () -> String?,
    private val send: suspend (account: String, action: ContentAction) -> ActionOutcome,
    private val readListAgain: () -> Unit,
) {
    private var resting by mutableIntStateOf(0)
    private val runs = ActionRuns(scope) { resting++ }

    /** The action whose question shows; null for none. */
    var asking: ContentAction? by mutableStateOf(null)
        private set

    /** The banner, where an action failed; null for none. */
    var failure: ActionFailure? by mutableStateOf(null)
        private set

    /** The toasts that show, the newest last. */
    var shownToasts: List<Toast> by mutableStateOf(emptyList())
        private set

    private val toasts = Toasts(timers) { shownToasts = it }

    private var failures = 0

    /** Whether the button of [action] rests: it is sent now. */
    fun busy(action: ContentAction): Boolean {
        resting
        return runs.busy(action)
    }

    /** A button or a row's action pressed: asks first, or sends. */
    fun onAction(action: ContentAction) {
        if (busy(action)) return
        if (questionOf(action) != null) asking = action else sendNow(action)
    }

    /** The question's confirming button. */
    fun confirm() {
        val a = asking ?: return
        asking = null
        sendNow(a)
    }

    /** The question's cancel, or BACK. */
    fun cancel() {
        asking = null
    }

    /** The page went: nothing settles any more, and the toasts go. */
    fun stop() {
        runs.stop()
        toasts.clear()
    }

    private fun sendNow(action: ContentAction) {
        val sentFor = account() ?: return
        runs.run(action, send = { withinTime(timers, ACTION_TIMEOUT_MS) { send(sentFor, action) } }) { outcome ->
            settle(sentFor, outcome)
        }
    }

    private fun settle(sentFor: String, outcome: ActionOutcome) {
        // Another account active meanwhile: nothing of this one shows.
        if (account() != sentFor) return
        when (outcome) {
            is ActionOutcome.Done -> {
                failure = null
                toasts.show(outcome.toast)
                reads.readAgain()
            }
            is ActionOutcome.Failed -> {
                failure = ActionFailure(actionFailed(outcome.refused, c.addonTitle), ++failures)
                // The contribution may be gone: the list says so at its next read.
                if (outcome.status == 404) readListAgain()
            }
            ActionOutcome.Dropped -> Unit
        }
    }
}

/** The actions of the page of [c], read by [reads], for as long as the page
 *  shows: sent through [LocalAddonReads], on [timers] where given - a
 *  test's clock - else on timers of their own, which outlive the page with
 *  the request under way. */
@Composable
fun rememberPageActions(c: Contribution, reads: ContentPlace, timers: Timers? = null): PageActions {
    val addonReads = LocalAddonReads.current
    val actions = remember(c, reads, timers, addonReads) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        PageActions(
            c = c,
            reads = reads,
            timers = timers ?: ScopeTimers(scope),
            scope = scope,
            account = { addonReads?.account() },
            send = { account, action -> addonReads?.act(account, c, action) ?: ActionOutcome.Dropped },
            readListAgain = { addonReads?.askListAgain() },
        )
    }
    DisposableEffect(actions) { onDispose { actions.stop() } }
    return actions
}

/**
 * The question before an action (figure 19.19), over the whole screen: the
 * design system's dialog, titled with the action's label, the addon's
 * sentence, then **cancel** and the action again as the confirming button -
 * the danger button where the addon marks the action so, else the
 * emphasized one. On a TV it has no ✕: the focus starts on **cancel** and
 * stays in the dialog, and BACK is cancel.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun AddonQuestion(action: ContentAction, onCancel: () -> Unit, onConfirm: () -> Unit) {
    val q = questionOf(action) ?: return
    AsksSomething()
    BackHandler(onBack = onCancel)
    val cancel = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { cancel.requestFocus() } }
    Box(modifier = Modifier.fillMaxSize().scrim(), contentAlignment = Alignment.Center) {
        Column(
            modifier = Modifier
                .semantics { paneTitle = q.title }
                .focusProperties { exit = { FocusRequester.Cancel } }
                .focusGroup()
                .widthIn(min = 360.dp, max = 560.dp)
                .width(IntrinsicSize.Max)
                .background(ChinoSurface)
                .border(1.dp, ChinoBorder, RectangleShape)
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(text = q.title, style = MaterialTheme.typography.titleLarge, color = ChinoFg)
            Text(text = q.sentence, color = ChinoText, fontSize = 15.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(ChinoFocus.ControlGap)) {
                ChinoButton(onClick = onCancel, modifier = Modifier.focusRequester(cancel)) { Text(q.cancel) }
                if (q.danger) {
                    ChinoDangerButton(onClick = onConfirm) { Text(q.confirm) }
                } else {
                    ChinoButton(onClick = onConfirm, container = ChinoAccent, content = ChinoBg, filled = true) { Text(q.confirm) }
                }
            }
        }
    }
}

/** How long a region that says the same words again is empty first: longer
 *  than Compose on Android takes between its checks of what changed for a
 *  screen reader (100 ms), so that the words are heard again. */
internal const val SAID_AGAIN_AFTER_MS = 250L

/**
 * What a screen reader hears of [said], politely: once, as it comes, and
 * once more for a new [at] with the same words - the region is empty for a
 * moment first ([SAID_AGAIN_AFTER_MS]). "" for nothing.
 */
@Composable
internal fun rememberHeard(said: String, at: Any?): String {
    var heard by remember { mutableStateOf("") }
    LaunchedEffect(said, at) {
        if (said.isEmpty()) {
            heard = ""
            return@LaunchedEffect
        }
        // New words are a change a screen reader hears by itself; the same
        // words again are not, unless the region was empty in between.
        if (heard == said) {
            heard = ""
            delay(SAID_AGAIN_AFTER_MS)
        }
        heard = said
    }
    return heard
}

/**
 * Where an action failed (19.7, 19.12): the design system's warning banner,
 * with the app's own sentence, "That didn't work: requests didn't answer.".
 * It stands until the person leaves the page or an action works, and takes
 * no focus. Its region is there before the banner, so a screen reader hears
 * it politely, with "warning:" before it, once for each failure.
 */
@Composable
fun AddonWarning(failure: ActionFailure?, modifier: Modifier = Modifier) {
    val heard = rememberHeard(failure?.let { "warning: ${it.sentence}" }.orEmpty(), failure?.at)
    Box(
        modifier = modifier.clearAndSetSemantics {
            liveRegion = LiveRegionMode.Polite
            if (heard.isNotEmpty()) contentDescription = heard
        },
    ) {
        val f = failure ?: return@Box
        val (border, fill, text) = stateColors(StatusState.Warning)
        Row(
            modifier = Modifier
                .padding(bottom = 24.dp)
                .widthIn(max = 720.dp)
                .height(IntrinsicSize.Min)
                .background(fill)
                .border(1.dp, border, RectangleShape),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(modifier = Modifier.width(3.dp).fillMaxHeight().background(text))
            Canvas(modifier = Modifier.padding(start = 13.dp).size(16.dp)) { stateGlyph(StatusState.Warning, text) }
            Text(
                f.sentence,
                color = ChinoFg,
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
            )
        }
    }
}

/**
 * Where an action's toast appears (figure 19.20): the design system's
 * toaster, at the foot of the screen in the middle, three at the most, the
 * newest last; each leaves by itself after five seconds. Nothing in it takes
 * the focus. Its region is there before the first toast, so a screen reader
 * hears each politely, once, as it comes, and finds the newest there.
 */
@Composable
fun AddonToaster(toasts: List<Toast>, modifier: Modifier = Modifier) {
    val newest = toasts.lastOrNull()
    val heard = rememberHeard(newest?.text.orEmpty(), newest?.id)
    Column(
        modifier = modifier.clearAndSetSemantics {
            liveRegion = LiveRegionMode.Polite
            if (heard.isNotEmpty()) contentDescription = heard
        },
    ) {
        if (toasts.isEmpty()) return@Column
        Column(
            modifier = Modifier.padding(bottom = 48.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            toasts.forEach { t ->
                key(t.id) {
                    Row(
                        modifier = Modifier
                            .height(IntrinsicSize.Min)
                            .background(ChinoSurfaceHi)
                            .border(1.dp, ChinoBorderHi, RectangleShape),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(modifier = Modifier.width(3.dp).fillMaxHeight().background(ChinoSignalGreen))
                        Canvas(modifier = Modifier.padding(start = 14.dp).size(14.dp)) { stateGlyph(StatusState.Success, ChinoSignalGreen) }
                        Text(
                            t.text,
                            color = ChinoFg,
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.padding(start = 10.dp, end = 24.dp, top = 12.dp, bottom = 12.dp),
                        )
                    }
                }
            }
        }
    }
}
