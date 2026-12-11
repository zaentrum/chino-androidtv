package cloud.nalet.chino.tv.ui.addons

import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import cloud.nalet.chino.tv.R
import cloud.nalet.chino.tv.data.addons.AddonRoute
import cloud.nalet.chino.tv.data.addons.BLOCKS_AFTER_MS
import cloud.nalet.chino.tv.data.addons.ContentAction
import cloud.nalet.chino.tv.data.addons.Contribution
import cloud.nalet.chino.tv.data.addons.ContributionContent
import cloud.nalet.chino.tv.data.addons.ListItem
import cloud.nalet.chino.tv.data.addons.ListKnown
import cloud.nalet.chino.tv.data.addons.PageLookup
import cloud.nalet.chino.tv.data.addons.Place
import cloud.nalet.chino.tv.data.addons.ScopeTimers
import cloud.nalet.chino.tv.data.addons.Shown
import cloud.nalet.chino.tv.data.addons.Slot
import cloud.nalet.chino.tv.data.addons.Timers
import cloud.nalet.chino.tv.data.addons.actionId
import cloud.nalet.chino.tv.data.addons.blocksAfter
import cloud.nalet.chino.tv.data.addons.moreItemName
import cloud.nalet.chino.tv.data.addons.pageLookup
import cloud.nalet.chino.tv.data.addons.pagesInMore
import cloud.nalet.chino.tv.data.addons.questionOf
import cloud.nalet.chino.tv.data.api.LoadFailure
import cloud.nalet.chino.tv.data.api.kindOfStatus
import cloud.nalet.chino.tv.data.auth.Account
import cloud.nalet.chino.tv.ui.library.CardAction
import cloud.nalet.chino.tv.ui.library.CardActionsMenu
import cloud.nalet.chino.tv.ui.library.TvSideRail
import cloud.nalet.chino.tv.ui.library.TvTopBar
import cloud.nalet.chino.tv.ui.notices.NoticesBell
import cloud.nalet.chino.tv.ui.theme.ChinoFg
import cloud.nalet.chino.tv.ui.theme.ChinoFocus
import cloud.nalet.chino.tv.ui.theme.ChinoMonoFamily
import cloud.nalet.chino.tv.ui.theme.ChinoMuted
import cloud.nalet.chino.tv.ui.theme.ChinoPage
import cloud.nalet.chino.tv.ui.theme.ChinoSurface
import cloud.nalet.chino.tv.ui.theme.ChinoText
import cloud.nalet.chino.tv.ui.theme.FocusKind
import cloud.nalet.chino.tv.ui.theme.Shell
import cloud.nalet.chino.tv.ui.theme.causeSentence
import cloud.nalet.chino.tv.ui.theme.focusStyle
import cloud.nalet.chino.tv.ui.theme.rememberItemFocus
import cloud.nalet.chino.tv.ui.theme.rememberReturnFocus
import cloud.nalet.chino.tv.ui.theme.requestSoon

/*
 * An addon's pages on a TV (docs/chino, addons in the apps, 19.5.3 to
 * 19.5.5): **more**, the page the rail's item opens, with the pages the
 * server offers (figure 19.18); and a page of the addon's own - rows of
 * cards, or a list - or a page for one thing, in the frame, **more** current
 * while it shows (figures 19.10, 19.13 and 19.16).
 *
 * On a page the focus starts on the first card of the first row, on a list's
 * first row, on a page for one thing's first action, else its first card;
 * back from what a card or a row opened, on that card or row again. A list's
 * row opens its actions on a held OK, as a card's menu; a page for one
 * thing has them as buttons (19.7, AddonActions.kt). The question before an
 * action and a row's actions stand over the whole screen, and the focus
 * comes back from them to the row or the button.
 *
 * A page is looked up in the person's list of the connected server. While
 * the list is still asked for, it waits as a page loads; where the list
 * couldn't be read, it couldn't load. Once the list is known without it, or
 * its read answers that it is gone - switched off, or the addon removed -
 * the TV goes back one step and asks for the list again, so the page leaves
 * **more** (19.12).
 */

/** Where the frame's items lead: the rail's, the top bar's. */
class FrameNav(
    val onHome: () -> Unit = {},
    val onMovies: () -> Unit = {},
    val onSeries: () -> Unit = {},
    val onWatchlist: () -> Unit = {},
    val onZap: () -> Unit = {},
    val onSettings: () -> Unit = {},
    val onSearch: () -> Unit = {},
    val onAccountClick: () -> Unit = {},
    val noticesBell: NoticesBell? = null,
)

/** The timers a page waits on for its list: the app's, or a test's clock. */
internal val LocalPageTimers = staticCompositionLocalOf<Timers?> { null }

/** What a page shows over the whole frame - the question before an action,
 *  a row's actions, the toasts - while it shows; nothing for none. */
@Stable
private class PageOverlay {
    var content: (@Composable BoxScope.() -> Unit)? by mutableStateOf(null)
}

/** The frame of **more** and of a page: the rail, **more** current on it -
 *  its item takes [railFocus] - and the top bar, [content] beside and
 *  under them, and [overlay] over them all. */
@Composable
private fun AddonFrame(
    nav: FrameNav,
    activeAccount: Account?,
    railFocus: FocusRequester,
    overlay: PageOverlay? = null,
    content: @Composable () -> Unit,
) {
    ChinoPage {
        Row(modifier = Modifier.fillMaxSize()) {
            TvSideRail(
                activeType = "addon", // no view of the rail's own
                onHome = nav.onHome,
                onMovies = nav.onMovies,
                onSeries = nav.onSeries,
                onSettings = nav.onSettings,
                onZap = nav.onZap,
                onWatchlist = nav.onWatchlist,
                moreActive = true,
                activeFocus = railFocus,
            )
            Column(modifier = Modifier.fillMaxHeight().weight(1f)) {
                TvTopBar(
                    onSearch = nav.onSearch,
                    noticesBell = nav.noticesBell,
                    activeAccount = activeAccount,
                    onAccountClick = nav.onAccountClick,
                )
                Box(modifier = Modifier.fillMaxSize()) { content() }
            }
        }
        overlay?.content?.invoke(this)
    }
}

// ─── more ────────────────────────────────────────────────────────────────────

/** The key a page's item on **more** is known by to its [ReturnFocus]. */
internal fun moreBackKey(c: Contribution): String = "more/${c.addon}/${c.key}"

/**
 * **more**: the pages the server offers, in the list's order, four at the
 * most - each with its icon, its title and the addon's name at its end. The
 * focus starts on the first; back from a page, on that page's item. OK opens
 * a page ([onOpen]). Once the list is known without a page, the TV goes back
 * one step ([onGone]), once.
 */
@Composable
fun MoreScreen(nav: FrameNav, activeAccount: Account?, onOpen: (Contribution) -> Unit, onGone: () -> Unit) {
    val view = contributionsView()
    val pages = pagesInMore(view.contributions)
    val back = rememberReturnFocus()
    val railFocus = remember { FocusRequester() }
    val first = remember { FocusRequester() }
    val gone by rememberUpdatedState(onGone)
    var left by remember { mutableStateOf(false) }
    LaunchedEffect(pages.isEmpty(), view.known) {
        if (pages.isEmpty() && view.known != ListKnown.Waiting && !left) {
            left = true
            gone()
        }
    }
    LaunchedEffect(pages.isNotEmpty()) {
        if (pages.isEmpty()) return@LaunchedEffect
        // Back to the item whose page it comes back from, where that page is
        // still offered; else to the first.
        if (!(back.pending && back.restore())) requestSoon(first)
    }
    AddonFrame(nav, activeAccount, railFocus) {
        Column(
            modifier = Modifier.fillMaxSize().padding(Shell.Gutter),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                MORE,
                color = ChinoFg,
                style = MaterialTheme.typography.headlineMedium,
                fontFamily = ChinoMonoFamily,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(bottom = 8.dp).semantics { heading() },
            )
            pages.forEachIndexed { i, c ->
                val key = moreBackKey(c)
                MoreItem(
                    c,
                    onClick = {
                        back.opens(key)
                        onOpen(c)
                    },
                    modifier = Modifier
                        .then(if (i == 0) Modifier.focusRequester(first) else Modifier)
                        .focusRequester(back.requester(key))
                        .then(if (i == pages.lastIndex) Modifier.focusProperties { down = FocusRequester.Cancel } else Modifier),
                )
            }
        }
    }
}

/** A page's item on **more**: its icon, its title, and the addon's name,
 *  quieter, at its end - heard as "discover · requests". */
@Composable
private fun MoreItem(c: Contribution, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val focus = rememberItemFocus()
    Row(
        modifier = modifier
            .widthIn(max = 560.dp)
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .focusStyle(focus, FocusKind.Row, surface = ChinoSurface)
            // Focusable from the first frame, OK on the key's press - as a
            // notice's row.
            .focusable()
            .onKeyEvent { e ->
                if (e.type == KeyEventType.KeyDown &&
                    (e.nativeKeyEvent.keyCode == android.view.KeyEvent.KEYCODE_DPAD_CENTER ||
                        e.nativeKeyEvent.keyCode == android.view.KeyEvent.KEYCODE_ENTER)
                ) {
                    onClick(); true
                } else false
            }
            .clickable(onClick = onClick)
            .clearAndSetSemantics {
                contentDescription = moreItemName(c)
                role = Role.Button
                onClick { onClick(); true }
            }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Icon(pageIcon(c.icon), contentDescription = null, tint = ChinoFocus.title(ChinoText, focus.focused), modifier = Modifier.size(22.dp))
        Text(
            c.title,
            color = ChinoFocus.title(ChinoText, focus.focused),
            style = MaterialTheme.typography.titleMedium,
            fontFamily = ChinoMonoFamily,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(
            c.addonTitle,
            color = ChinoFocus.text(ChinoMuted, focus.focused),
            fontSize = 14.sp,
            fontFamily = ChinoMonoFamily,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 200.dp),
        )
    }
}

// ─── a page ──────────────────────────────────────────────────────────────────

/**
 * The page of [route] in the frame: [onBack] goes one step back, once the
 * page is gone - however often it is told.
 */
@Composable
fun AddonPageScreen(route: AddonRoute, nav: FrameNav, activeAccount: Account?, onBack: () -> Unit) {
    val reads = LocalAddonReads.current
    val view = contributionsView()
    val lookup = pageLookup(view.contributions, route, view.known)
    val back by rememberUpdatedState(onBack)
    var left by remember { mutableStateOf(false) }
    val gone: () -> Unit = {
        if (!left) {
            left = true
            // Asked again beyond the page, so that it leaves more.
            reads?.askListAgain()
            back()
        }
    }
    LaunchedEffect(lookup is PageLookup.Gone) { if (lookup is PageLookup.Gone) gone() }
    val railFocus = remember { FocusRequester() }
    val overlay = remember { PageOverlay() }
    // While the list is still asked for, the rail has the focus: more, or
    // Home where the server offers no page for more.
    LaunchedEffect(lookup is PageLookup.Waiting) { if (lookup is PageLookup.Waiting) requestSoon(railFocus) }
    AddonFrame(nav, activeAccount, railFocus, overlay) {
        when (lookup) {
            is PageLookup.Page -> {
                val c = lookup.contribution
                key(c.addon, c.key) { PageShown(c, lookup.values, railFocus, overlay, onGone = gone) }
            }
            PageLookup.Waiting -> Box(modifier = Modifier.padding(Shell.Gutter)) { ListWaited(detail = route.values.isNotEmpty()) }
            is PageLookup.Failed -> AddonFailedSaying(listFailedSentence(lookup.status), onRetry = { reads?.askListAgain() })
            PageLookup.Gone -> Unit
        }
    }
}

/** Why the list couldn't be read, in chapter 17's sentence: no answer, the
 *  server's problem, a busy server, a request it didn't take. */
@Composable
private fun listFailedSentence(status: Int?): String =
    causeSentence(LoadFailure(status?.let(::kindOfStatus) ?: LoadFailure.Kind.Connection, ""))
        ?: stringResource(R.string.load_error_body_rejected)

/**
 * The page of [c], opened with [values], once the list names it: its
 * content, read for as long as the page shows, with its actions (19.7) -
 * the warning banner at its head, or under a page for one thing's name; the
 * toasts at the screen's foot, in the middle; the question and a row's
 * actions over the whole screen ([overlay]). The focus starts in it once it
 * is drawn - back from what a card or a row opened, on that one - and is on
 * the rail ([railFocus]: **more**, else Home) while it loads or has nothing
 * to take it; where the content read again after an action took away what
 * had it, on the page's first. [onGone] hears that the contribution is gone.
 */
@Composable
private fun PageShown(c: Contribution, values: Map<String, String>, railFocus: FocusRequester, overlay: PageOverlay, onGone: () -> Unit) {
    val timers = LocalPageTimers.current
    val reads = rememberContentPlace(c, Place.Page, values, timers)
    val shown by reads.shown.collectAsState()
    LaunchedEffect(shown is Shown.Gone) { if (shown is Shown.Gone) onGone() }
    val back = rememberReturnFocus()
    val first = remember { FocusRequester() }
    val actions = rememberPageActions(c, reads, timers)
    // The buttons of a page for one thing, each by its action.
    val actionFocus = remember { HashMap<String, FocusRequester>() }
    val focusOf: (ContentAction) -> FocusRequester = { a -> actionFocus.getOrPut(actionId(a)) { FocusRequester() } }
    // The row whose actions show, held; null for none.
    var held by remember { mutableStateOf<HeldRow?>(null) }
    // Where the focus goes once the row's actions and the question are gone:
    // the row held, or the button that asked.
    val giveBack = remember { GiveBack() }
    val onAction: OnAction = { a ->
        if (!actions.busy(a) && questionOf(a) != null) giveBack.to = focusOf(a)
        actions.onAction(a)
    }
    // A row with an action sent opens none, as its actions rest.
    val onHold: OnHold = { item, row ->
        if (item.actions.none(actions::busy)) {
            giveBack.to = row
            held = HeldRow(item, row)
        }
    }
    val over = held != null || actions.asking != null
    LaunchedEffect(over) {
        if (over) return@LaunchedEffect
        val to = giveBack.to ?: return@LaunchedEffect
        giveBack.to = null
        // A frame for the menu or the question to go.
        withFrameNanos { }
        if (!requestSoon(to) && !requestSoon(first)) requestSoon(railFocus)
    }
    DisposableEffect(overlay, actions) {
        overlay.content = {
            AddonToaster(actions.shownToasts, modifier = Modifier.align(Alignment.BottomCenter))
            held?.let { h ->
                CardActionsMenu(
                    title = h.item.title,
                    name = actionsFor(h.item.title),
                    // Sent as they are: the focus goes back to the row held,
                    // past the question too, not to a button of the action.
                    actions = h.item.actions.map { a -> CardAction(icon = null, label = a.label, destructive = a.danger) { actions.onAction(a) } },
                    onDismiss = { held = null },
                )
            }
            actions.asking?.let { AddonQuestion(it, onCancel = actions::cancel, onConfirm = actions::confirm) }
        }
        onDispose { overlay.content = null }
    }
    // Whether the page's content has the focus: where the content read again
    // after an action took away the item that had it - a button the addon
    // put a status in the place of, a row gone - the page's first takes it.
    val content = remember { ContentFocus() }
    val hadIt = remember(shown) { content.has }
    LaunchedEffect(shown) {
        if (shown !is Shown.Drawn || !hadIt) return@LaunchedEffect
        withFrameNanos { }
        if (!content.has && held == null && actions.asking == null && !requestSoon(first)) requestSoon(railFocus)
    }
    LaunchedEffect(shown::class) {
        when (shown) {
            is Shown.Drawn -> {
                if (back.pending) {
                    // The card or the row takes the focus back itself once
                    // drawn; one not drawn is given it here, and where it is
                    // gone, the page's first takes it.
                    repeat(RETURN_FRAMES) { withFrameNanos { } }
                    if (back.pending && !back.restore() && !requestSoon(first)) requestSoon(railFocus)
                } else if (!requestSoon(first)) {
                    requestSoon(railFocus)
                }
            }
            // "try again" takes it.
            is Shown.Failed -> Unit
            // Loading, or nothing in it: the rail has it - more, or Home
            // where the server offers no page for more - until the page is
            // drawn and the card or the row it comes back to takes it.
            else -> requestSoon(railFocus)
        }
    }
    // A page for one thing has the banner under its name, in the template;
    // any other page, and one for one thing not drawn yet, at its head.
    val within = (shown as? Shown.Drawn)?.content is ContributionContent.OneThing
    Column(
        modifier = Modifier
            .fillMaxSize()
            .onFocusChanged { content.has = it.hasFocus }
            .verticalScroll(rememberScrollState())
            .padding(start = Shell.Gutter, top = Shell.Gutter, end = Shell.Gutter, bottom = Shell.Gutter),
    ) {
        // A page for one thing is named by what it shows: its template puts
        // the addon's name over it.
        if (c.slot != Slot.Detail) {
            AddonHeading(c.addonTitle, c.title, style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(bottom = 16.dp))
        }
        if (!within) AddonWarning(actions.failure)
        AddonShown(
            contribution = c,
            shown = shown,
            onRetry = reads::retry,
            opens = rememberAddonOpens(c.addon),
            onAction = onAction,
            onHold = onHold,
            notice = { AddonWarning(actions.failure) },
            busy = actions::busy,
            actionFocus = focusOf,
            first = first,
            line = CardLine(runOn = Shell.Gutter),
            back = back,
        )
    }
}

/** A list's row whose actions show: the row, and its requester. */
private class HeldRow(val item: ListItem, val row: FocusRequester?)

/** Where the focus goes back to once what stood over the page is gone. */
private class GiveBack {
    var to: FocusRequester? = null
}

/** Whether a page's content has the focus. Not a state: a change of the
 *  focus redraws nothing. */
private class ContentFocus {
    var has = false
}

/** Frames a page gives the card or the row it comes back to, to take the
 *  focus itself. */
private const val RETURN_FRAMES = 3

/** A page whose list is still asked for: nothing for 0.4 seconds, then the
 *  blocks of a page loading - of a page for one thing where it was opened
 *  with values, else of rows. */
@Composable
private fun ListWaited(detail: Boolean) {
    var waited by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val timers = LocalPageTimers.current ?: remember(scope) { ScopeTimers(scope) }
    DisposableEffect(timers) {
        val stop = blocksAfter(timers, BLOCKS_AFTER_MS) { waited = true }
        onDispose { stop() }
    }
    if (waited) AddonBlocks(of = if (detail) BlocksOf.Detail else BlocksOf.Rows)
}
