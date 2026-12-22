package cloud.nalet.chino.tv.ui.addons

import androidx.compose.foundation.clickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.onFocusedBoundsChanged
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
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
import androidx.compose.runtime.saveable.rememberSaveable
import cloud.nalet.chino.tv.data.addons.RowKnown
import cloud.nalet.chino.tv.data.addons.knownRow
import cloud.nalet.chino.tv.data.addons.rowFoundAgain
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
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import cloud.nalet.chino.tv.data.addons.FollowedRows
import kotlinx.coroutines.awaitCancellation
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
import cloud.nalet.chino.tv.ui.theme.HeldFocus
import cloud.nalet.chino.tv.ui.theme.Shell
import cloud.nalet.chino.tv.ui.theme.causeSentence
import cloud.nalet.chino.tv.ui.theme.focusStyle
import cloud.nalet.chino.tv.ui.theme.holdsFocus
import cloud.nalet.chino.tv.ui.theme.rememberHeldFocus
import cloud.nalet.chino.tv.ui.theme.rememberItemFocus
import cloud.nalet.chino.tv.ui.theme.rememberReturnFocus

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
 *  under them, and [overlay] over them all. [held] keeps its focus. */
@Composable
private fun AddonFrame(
    nav: FrameNav,
    activeAccount: Account?,
    railFocus: FocusRequester,
    overlay: PageOverlay? = null,
    held: HeldFocus? = null,
    content: @Composable () -> Unit,
) {
    ChinoPage {
        Box(modifier = Modifier.fillMaxSize().then(if (held != null) Modifier.holdsFocus(held) else Modifier)) {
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
}

// ─── more ────────────────────────────────────────────────────────────────────

/** The key a page's item on **more** is known by to its [ReturnFocus]. */
internal fun moreBackKey(c: Contribution): String = "more/${c.addon}/${c.key}"

/**
 * **more**: the pages the server offers, in the list's order, four at the
 * most - each with its icon, its title and the addon's name at its end. The
 * focus starts on the first; back from a page, on that page's item. While
 * the list is still asked for, the rail holds it - **more**, else Home - and
 * where the person moves it meanwhile, it stays where they put it. OK opens
 * a page ([onOpen]). Once the list is known without a page, the TV goes back
 * one step ([onGone]), once.
 */
@Composable
fun MoreScreen(nav: FrameNav, activeAccount: Account?, onOpen: (Contribution) -> Unit, onGone: () -> Unit) {
    val view = contributionsView()
    val pages = pagesInMore(view.contributions)
    val back = rememberReturnFocus()
    val held = rememberHeldFocus()
    back.keptBy(held)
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
        // While no page shows, the rail holds the focus, so that something
        // has it at every moment (zaentrum/zaentrum#724).
        if (pages.isEmpty()) {
            held.give(railFocus)
            return@LaunchedEffect
        }
        // Back to the item whose page it comes back from, where that page is
        // still offered; else to the first - neither where the person moved
        // the focus meanwhile.
        if (!(back.pending && back.restore())) held.give(first)
    }
    AddonFrame(nav, activeAccount, railFocus, held = held) {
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
    // Where the person moved the focus since the page opened, it stays:
    // "try again" takes it only from the rail that held it.
    val held = rememberHeldFocus()
    // While the list is still asked for, the rail has the focus: more, or
    // Home where the server offers no page for more.
    LaunchedEffect(lookup is PageLookup.Waiting) { if (lookup is PageLookup.Waiting) held.give(railFocus) }
    AddonFrame(nav, activeAccount, railFocus, overlay, held) {
        when (lookup) {
            is PageLookup.Page -> {
                val c = lookup.contribution
                key(c.addon, c.key) { PageShown(c, lookup.values, railFocus, overlay, held, onGone = gone) }
            }
            PageLookup.Waiting -> Box(modifier = Modifier.padding(Shell.Gutter)) { ListWaited(detail = route.values.isNotEmpty()) }
            is PageLookup.Failed -> AddonFailedSaying(listFailedSentence(lookup.status), onRetry = { reads?.askListAgain() }, held = held)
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
 * had it, on the page's first. Where it couldn't load, "try again" takes the
 * focus only where the person hasn't moved it ([held]). [onGone] hears that
 * the contribution is gone.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PageShown(
    c: Contribution,
    values: Map<String, String>,
    railFocus: FocusRequester,
    overlay: PageOverlay,
    held: HeldFocus,
    onGone: () -> Unit,
) {
    val timers = LocalPageTimers.current
    val reads = rememberContentPlace(c, Place.Page, values, timers)
    val shown by reads.shown.collectAsState()
    LaunchedEffect(shown is Shown.Gone) { if (shown is Shown.Gone) onGone() }
    val back = rememberReturnFocus()
    back.keptBy(held)
    val first = remember { FocusRequester() }
    val actions = rememberPageActions(c, reads, timers)
    // The buttons of a page for one thing, each by its action.
    val actionFocus = remember { HashMap<String, FocusRequester>() }
    val focusOf: (ContentAction) -> FocusRequester = { a -> actionFocus.getOrPut(actionId(a)) { FocusRequester() } }
    // The row whose actions show, held; null for none.
    var heldRow by remember { mutableStateOf<HeldRow?>(null) }
    // Where the focus goes once the row's actions and the question are gone:
    // the row held, or the button that asked.
    val giveBack = remember { GiveBack() }
    // Where the action was pressed whose question shows: a row, or null for
    // the page for one thing.
    var askedRow by remember { mutableStateOf<String?>(null) }
    val onAction: OnAction = { a ->
        askedRow = null
        if (!actions.busy(a) && questionOf(a) != null) {
            giveBack.to = focusOf(a)
            giveBack.button = a.key
            giveBack.at = null
        }
        actions.onAction(a)
    }
    // A row with an action sent opens none, as its actions rest.
    val onHold: OnHold = { item, row ->
        if (item.actions.none(actions::busy)) {
            val rows = followedRows(shown)
            // Its row by its requester: the one drawn may be a copy of the
            // item, its open left out.
            val at = rows?.keys?.indexOfFirst { back.requester(listBackKey(it)) === row } ?: -1
            if (rows != null && at >= 0) {
                giveBack.to = row
                giveBack.button = null
                giveBack.at = at
                giveBack.onItsWay = rows.items.any { it.progress != null }
                heldRow = HeldRow(rows.keys[at], rows.closes[at], item)
            }
        }
    }
    // While something is on its way the page is read again (19.8): only
    // while it is seen - never while the app is in the background, the TV's
    // screen is off or shows something else.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(reads, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            reads.seen(true)
            try {
                awaitCancellation()
            } finally {
                reads.seen(false)
            }
        }
    }
    val told by reads.told.collectAsState()
    val heard by rememberUpdatedState(rememberHeard(told.said, told.at))
    // Whether what an action was pressed on still offers it, by its key and
    // values: a question holds only so long.
    fun offered(a: ContentAction): Boolean {
        val row = askedRow
        val offers = if (row == null) {
            ((shown as? Shown.Drawn)?.content as? ContributionContent.OneThing)?.detail?.actions
        } else {
            followedRows(shown)?.let { rows -> rows.items.getOrNull(rows.keys.indexOf(row))?.actions }
        }
        return offers.orEmpty().any { actionId(it) == actionId(a) }
    }
    // A read that takes the action away takes its question with it: nothing
    // is sent.
    LaunchedEffect(shown, actions.asking) {
        val a = actions.asking ?: return@LaunchedEffect
        if (!offered(a)) actions.cancel()
    }
    val over = heldRow != null || actions.asking != null
    // Where the page's content goes when what had the focus is gone: its
    // first - on a page for one thing only a button that is not destructive or
    // asks first, else the rail, so that OK never does what nobody chose.
    suspend fun putFirst() {
        val detail = ((shown as? Shown.Drawn)?.content as? ContributionContent.OneThing)?.detail
        val to = if (detail == null || detail.actions.isEmpty()) {
            first
        } else {
            detail.actions.firstOrNull { !destroysUnasked(it) }?.let(focusOf)
        }
        if (to == null || !held.put(to)) held.put(railFocus)
    }
    val scroll = rememberScrollState()
    val inView = remember { KeptInView() }
    inView.margin = with(LocalDensity.current) { Shell.Gutter.toPx() }
    LaunchedEffect(over) {
        if (over) return@LaunchedEffect
        val to = giveBack.to ?: return@LaunchedEffect
        giveBack.to = null
        // A frame for the menu or the question to go.
        withFrameNanos { }
        // A button that destroys without asking since it was pressed takes no
        // focus by itself.
        val detail = ((shown as? Shown.Drawn)?.content as? ContributionContent.OneThing)?.detail
        val unasked = giveBack.button != null && detail?.actions.orEmpty().any { it.key == giveBack.button && destroysUnasked(it) }
        if (!unasked && held.put(to)) return@LaunchedEffect
        // Its row left the list meanwhile, or is another by its key now: the
        // row in its place.
        val keys = followedRows(shown)?.keys.orEmpty()
        val there = giveBack.at?.let { at -> rowInItsPlace(keys, at, giveBack.onItsWay) }
        if (there != null && held.put(back.requester(listBackKey(there)))) return@LaunchedEffect
        putFirst()
    }
    // A row's menu stays open while the list is read again, holding what the
    // row held as it opened; it goes where its row, or its actions, went.
    LaunchedEffect(shown) {
        val h = heldRow ?: return@LaunchedEffect
        if (rowNow(shown, h) == null) heldRow = null
    }
    DisposableEffect(overlay, actions, reads) {
        overlay.content = {
            AddonToaster(actions.shownToasts, modifier = Modifier.align(Alignment.BottomCenter))
            // What a screen reader is told once the page read again: the
            // node is there from the start, so that its change is heard.
            Box(
                modifier = Modifier.size(1.dp).semantics {
                    liveRegion = LiveRegionMode.Polite
                    contentDescription = heard
                },
            )
            heldRow?.let { h ->
                // Never another row's, nor one that can't be told from others.
                if (rowNow(shown, h) == null) return@let
                // What the row held as the menu opened, whatever a read
                // brought since: OK never sends what wasn't shown.
                val item = h.item
                CardActionsMenu(
                    title = item.title,
                    name = actionsFor(item.title),
                    // Sent as they are: the focus goes back to the row held,
                    // past the question too, not to a button of the action.
                    actions = item.actions.map { a ->
                        CardAction(icon = null, label = a.label, destructive = a.danger) {
                            askedRow = h.key
                            // One that asks first is sent only while the row
                            // still offers it.
                            if (questionOf(a) == null || offered(a)) actions.onAction(a)
                        }
                    },
                    onDismiss = { heldRow = null },
                )
            }
            actions.asking?.let {
                AddonQuestion(it, onCancel = actions::cancel, onConfirm = { if (offered(it)) actions.confirm() else actions.cancel() })
            }
        }
        onDispose { overlay.content = null }
    }
    // Whether the page's content has the focus: where the content read again
    // after an action took away the item that had it - a button the addon
    // put a status in the place of, a row gone - the page's first takes it.
    val content = remember { ContentFocus() }
    val hadIt = remember(shown) { content.has }
    // The row of a list that had the focus, and the rows as they were.
    val hadRow = remember(shown) { back.lastFocused }
    val rowsBefore = remember { RowsBefore() }
    LaunchedEffect(shown) {
        val before = rowsBefore.keys
        val onItsWay = rowsBefore.onItsWay
        val rows = followedRows(shown)
        val after = rows?.keys.orEmpty().map(::listBackKey)
        rowsBefore.keys = after
        rowsBefore.onItsWay = rows?.items.orEmpty().any { it.progress != null }
        if (shown !is Shown.Drawn || !hadIt) return@LaunchedEffect
        withFrameNanos { }
        if (heldRow != null || actions.asking != null) return@LaunchedEffect
        // The focus stays on its row, or goes to the row that took its place.
        val at = before.indexOf(hadRow)
        val left = at >= 0 && hadRow !in after
        val row = if (left) rowInItsPlace(after, at, onItsWay) else hadRow?.takeIf { it in after }
        // The read may leave the focus on the page, yet on another row.
        val there = content.has && !left && (row == null || back.lastFocused == row)
        if (!there && (row == null || !held.put(back.requester(row)))) {
            putFirst()
            return@LaunchedEffect
        }
        // Rows may have come, or grown, above it: it is brought into view.
        withFrameNanos { }
        inView.show(scroll)
    }
    LaunchedEffect(shown::class) {
        when (shown) {
            is Shown.Drawn -> {
                if (back.pending) {
                    // The card or the row takes the focus back itself once
                    // drawn; one not drawn is given it here, and where it is
                    // gone, the page's first takes it.
                    repeat(RETURN_FRAMES) { withFrameNanos { } }
                    if (back.pending && !back.restore() && held.mayGive() && !held.put(first)) held.put(railFocus)
                } else if (!held.give(first)) {
                    held.give(railFocus)
                }
            }
            // "try again" takes it, where the person hasn't moved it.
            is Shown.Failed -> Unit
            // Loading, or nothing in it: the rail has it - more, or Home
            // where the server offers no page for more - until the page is
            // drawn and the card or the row it comes back to takes it.
            else -> held.give(railFocus)
        }
    }
    // The rows of a list as they were last drawn, kept while what a row opened
    // is over the page: by them the row is found again, whatever its title or
    // values became, else the one in its place. Before the list is drawn, so
    // that no other row takes the focus by an old key.
    var rowsLeft by rememberSaveable { mutableStateOf(listOf<String>()) }
    remember(shown) {
        val rows = followedRows(shown) ?: return@remember
        // Key, what it is known by and title, row after row.
        val was = rowsLeft.chunked(3)
        val opened = back.openedBy
        val at = was.indexOfFirst { listBackKey(it[0]) == opened }
        if (opened != null && at >= 0) {
            val found = rowFoundAgain(was.map { RowKnown(it[1], it[2]) }, at, rows.items)
            // None: an empty key, which no row has, so the page's first takes it.
            back.returnsTo(found?.let { listBackKey(rows.keys[it]) }.orEmpty())
        }
        rowsLeft = rows.items.flatMapIndexed { i, item -> knownRow(item).let { listOf(rows.keys[i], it.by, it.title) } }
    }
    // A page for one thing has the banner under its name, in the template;
    // any other page, and one for one thing not drawn yet, at its head.
    val within = (shown as? Shown.Drawn)?.content is ContributionContent.OneThing
    Column(
        modifier = Modifier
            .fillMaxSize()
            .onFocusChanged { content.has = it.hasFocus }
            .onGloballyPositioned { inView.page = it }
            .onFocusedBoundsChanged { inView.focused = it }
            .verticalScroll(scroll)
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
            held = held,
        )
    }
}

/** A list's row whose actions show: its key, its count of the reads its menu
 *  had to close at, and the row, each as it was held. */
private class HeldRow(val key: String, val closes: Int, val item: ListItem)

/** Whether OK on [a] destroys something with no question first. */
private fun destroysUnasked(a: ContentAction): Boolean = a.danger && a.confirm.isEmpty()

/** The rows of a list that shows; null for anything else. */
private fun followedRows(shown: Shown): FollowedRows? =
    ((shown as? Shown.Drawn)?.content as? ContributionContent.ListOf)?.followed

/** Where the page and what has the focus on it are drawn, for the focused
 *  item to be brought back into view after a read. Not a state. */
private class KeptInView {
    var page: LayoutCoordinates? = null
    var focused: LayoutCoordinates? = null

    /** The room kept between the item and the page's edge. */
    var margin = 0f

    /** Scrolls only as far as the focused item is off the page. */
    suspend fun show(scroll: ScrollState) {
        val page = page?.takeIf { it.isAttached } ?: return
        val item = focused?.takeIf { it.isAttached } ?: return
        val at = page.localBoundingBoxOf(item, clipBounds = false)
        val height = page.size.height
        val by = when {
            at.top < 0f -> at.top - margin
            at.bottom > height -> minOf(at.bottom - height + margin, at.top - margin)
            else -> return
        }
        scroll.scrollBy(by)
    }
}

/** The row held, as the list holds it now; null where it left, can no longer
 *  be told from another, or has no actions any more. */
private fun rowNow(shown: Shown, held: HeldRow): ListItem? {
    val rows = followedRows(shown) ?: return null
    val at = rows.keys.indexOf(held.key)
    if (at < 0 || rows.closes[at] != held.closes) return null
    return rows.items[at].takeIf { it.actions.isNotEmpty() }
}

/** The row that takes the place [at] of one that left: the one there now.
 *  Past the list's end, the last where something was on its way (19.8), else
 *  none - the page's first takes the focus, as after any action. */
private fun rowInItsPlace(keys: List<String>, at: Int, onItsWay: Boolean): String? =
    keys.getOrNull(at) ?: keys.lastOrNull()?.takeIf { onItsWay }

/** The keys of the rows the page showed last. Not a state. */
private class RowsBefore {
    var keys: List<String> = emptyList()
    var onItsWay = false
}

/** Where the focus goes back to once what stood over the page is gone. */
private class GiveBack {
    var to: FocusRequester? = null

    /** The key of the action whose button asked; null for a row. */
    var button: String? = null

    /** The place of the row held in its list. */
    var at: Int? = null

    /** Whether something on that list was on its way. */
    var onItsWay = false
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
