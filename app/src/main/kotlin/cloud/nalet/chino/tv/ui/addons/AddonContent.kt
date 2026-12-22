package cloud.nalet.chino.tv.ui.addons

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import cloud.nalet.chino.tv.data.AppContainer
import cloud.nalet.chino.tv.data.addons.ActionOutcome
import cloud.nalet.chino.tv.data.addons.ContentAction
import cloud.nalet.chino.tv.data.addons.ContentPlace
import cloud.nalet.chino.tv.data.addons.ContentRead
import cloud.nalet.chino.tv.data.addons.Contribution
import cloud.nalet.chino.tv.data.addons.ContributionContent
import cloud.nalet.chino.tv.data.addons.ContributionsStore
import cloud.nalet.chino.tv.data.addons.ContributionsView
import cloud.nalet.chino.tv.data.addons.NO_CONTRIBUTIONS
import cloud.nalet.chino.tv.data.addons.Place
import cloud.nalet.chino.tv.data.addons.ScopeTimers
import cloud.nalet.chino.tv.data.addons.Shown
import cloud.nalet.chino.tv.data.addons.Template
import cloud.nalet.chino.tv.data.addons.Timers
import cloud.nalet.chino.tv.data.addons.contentPath
import cloud.nalet.chino.tv.data.addons.keepReading
import cloud.nalet.chino.tv.data.addons.reachableOpens
import cloud.nalet.chino.tv.data.addons.readContent
import cloud.nalet.chino.tv.data.addons.sendAction
import cloud.nalet.chino.tv.data.serverOrigin
import cloud.nalet.chino.tv.ui.theme.HeldFocus
import cloud.nalet.chino.tv.ui.theme.ReturnFocus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/*
 * A contribution in its place on a TV (docs/chino, addons in the apps, 19.5
 * and 19.12): its content asked for when the place opens, drawn with its
 * template, in the state the read is in. A group in search and a section on
 * a title's page show nothing until they have something; a page shows
 * nothing for 0.4 seconds, then grey blocks, then its content, "nothing here
 * yet" or "couldn't load this page". Asked with the bearer of the account
 * active, for as long as the place shows and no longer.
 */

/** What the places of an addon's content ask through: the TV's
 *  ([containerAddonReads]), or a test's. */
interface AddonReads {
    /** The server's origin, where a content's sealed pictures are; null for
     *  none. */
    val origin: String?

    /** The list of what the server's addons add, for the account active. */
    val view: StateFlow<ContributionsView>

    /** The account active now, as the app's screens know it - asking
     *  nothing, so it is read on the main thread. */
    fun account(): String?

    /** Reads [c]'s content with [values] for [account]: null where that
     *  account isn't the one active any more, and nothing is asked. Never
     *  throws but for cancellation. */
    suspend fun read(account: String, c: Contribution, values: Map<String, String>): ContentRead?

    /** Sends [action] of [c] for [account]: what it came to - dropped where
     *  that account isn't the one active any more, and nothing is sent.
     *  Never throws but for cancellation. */
    suspend fun act(account: String, c: Contribution, action: ContentAction): ActionOutcome

    /** Asks for the list again, beyond the place that asks and outliving it
     *  - a page found gone, so that it leaves **more** - and keeps what it
     *  answers. Never throws. */
    fun askListAgain() = Unit
}

/** The [AddonReads] of the screens: the NavHost's. None draws nothing. */
val LocalAddonReads = staticCompositionLocalOf<AddonReads?> { null }

/** The server's origin as the pictures' addresses start: no slash at its end. */
internal fun picturesOrigin(apiBaseUrl: String): String? = serverOrigin(apiBaseUrl)?.toString()?.trimEnd('/')

/**
 * The TV's [AddonReads]: [container]'s store and contribution routes, with
 * [account] the account active as the NavHost knows it. A read asks who is
 * active off the main thread, at the moment of the read: where it is no
 * longer [account], nothing is asked.
 */
fun containerAddonReads(container: AppContainer, account: () -> String?): AddonReads = object : AddonReads {
    override val origin: String? = picturesOrigin(container.baseUrl)

    override val view: StateFlow<ContributionsView> get() = container.contributions.view

    override fun account(): String? = account.invoke()

    override suspend fun read(account: String, c: Contribution, values: Map<String, String>): ContentRead? =
        readContent(
            signedIn = { active(account) },
            fetch = { path -> container.contributionsHttp.content(path, account) },
            c = c,
            values = values,
        )

    override suspend fun act(account: String, c: Contribution, action: ContentAction): ActionOutcome =
        sendAction(
            signedIn = { active(account) },
            post = { path, body -> container.contributionsHttp.action(path, body, account) },
            c = c,
            action = action,
        )

    private suspend fun active(account: String): Boolean =
        withContext(Dispatchers.IO) { container.accountStore.snapshotBlocking().activeAccount?.id == account }

    override fun askListAgain() {
        container.appScope.launch {
            try {
                container.contributions.read()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // A read that broke keeps what shows; the next one asks again.
            }
        }
    }
}

private val NONE = MutableStateFlow(NO_CONTRIBUTIONS)

/** The list of what the server's addons add, for the account active: drawn
 *  at once from the copy, and corrected by each answer; nothing without
 *  [LocalAddonReads]. */
@Composable
fun contributionsView(): ContributionsView {
    val reads = LocalAddonReads.current
    val view by (reads?.view ?: NONE).collectAsState()
    return view
}

/**
 * Asks for the list of what the server's addons add once somebody is
 * active, when the app is in front again, and every five minutes while it
 * is (19.8); nothing where the server doesn't say features.extensions, and
 * a copy kept from before it stopped saying it goes. Off the main thread: a
 * read looks at what this TV keeps. Once, for the whole app, beside the
 * navigation.
 */
@Composable
fun ContributionsReading(store: () -> ContributionsStore, account: String?) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    if (account == null) return
    LaunchedEffect(account, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            keepReading({
                try {
                    withContext(Dispatchers.IO) { store().read() }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // A read that broke keeps what shows; the next one asks again.
                }
            })
        }
    }
}

/**
 * The read of [contribution] for its [place], with the [values] the place
 * hands over - `words`, `title`, or an open's values - asked when it enters
 * the composition and stopped when it leaves: for as long as the place
 * shows, and again for other values or another account. Its timers are
 * [timers] where given - a test's clock - else the place's own.
 */
@Composable
fun rememberContentPlace(
    contribution: Contribution,
    place: Place,
    values: Map<String, String> = emptyMap(),
    timers: Timers? = null,
): ContentPlace {
    val reads = LocalAddonReads.current
    val scope = rememberCoroutineScope()
    val accountId = reads?.account()
    // One read for one address: the template, the addon, the key and the
    // values, on the server connected, for the account active.
    val address = "${contribution.template.wire} ${contentPath(contribution, values)}"
    val reading = remember(reads, address, accountId) {
        ContentPlace(
            scope = scope,
            timers = timers ?: ScopeTimers(scope),
            place = place,
            account = { reads?.account() },
            read = { account -> reads?.read(account, contribution, values) },
        )
    }
    DisposableEffect(reading) {
        reading.open()
        onDispose { reading.close() }
    }
    return reading
}

/**
 * [contribution] in its [place], with the [values] the place hands over
 * ([rememberContentPlace]). [onGone] hears that the contribution is no
 * longer there for the person (a page goes back one step).
 */
@Composable
fun AddonContent(
    contribution: Contribution,
    place: Place,
    modifier: Modifier = Modifier,
    values: Map<String, String> = emptyMap(),
    onOpen: OnOpen? = null,
    onAction: OnAction? = null,
    onHold: OnHold? = null,
    onGone: (() -> Unit)? = null,
    first: FocusRequester? = null,
    end: Dp = 0.dp,
) {
    val reads = rememberContentPlace(contribution, place, values)
    val shown by reads.shown.collectAsState()
    LaunchedEffect(shown is Shown.Gone) { if (shown is Shown.Gone) onGone?.invoke() }
    AddonShown(
        contribution,
        shown,
        onRetry = reads::retry,
        modifier = modifier,
        onOpen = onOpen,
        onAction = onAction,
        onHold = onHold,
        first = first,
        end = end,
    )
}

/**
 * What [contribution]'s place shows ([shown]), drawn with its template, in
 * its state. [notice] stands under a page for one thing's addon name: the
 * banner of an action that failed. With [opens], a card or a row opens where
 * its open leads, and one whose open leads nowhere is drawn as one without
 * an open; else [onOpen] hears every open. A line of cards is drawn as
 * [line] says, its heading in [headingStyle]; a page's rows run [line]'s
 * runOn on to the screen's edge too. With [back], a page's card or row that
 * opened something has the focus again once the page comes back. A page for
 * one thing's buttons rest while [busy] says their action is sent, and take
 * their requesters from [actionFocus]. On a screen whose focus [held] keeps,
 * "try again" takes it only where the person hasn't moved it.
 */
@Composable
fun AddonShown(
    contribution: Contribution,
    shown: Shown,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    onOpen: OnOpen? = null,
    onAction: OnAction? = null,
    onHold: OnHold? = null,
    notice: (@Composable () -> Unit)? = null,
    busy: Busy? = null,
    actionFocus: ((ContentAction) -> FocusRequester)? = null,
    first: FocusRequester? = null,
    end: Dp = 0.dp,
    opens: AddonOpens? = null,
    line: CardLine = CardLine(),
    headingStyle: TextStyle = MaterialTheme.typography.titleLarge,
    back: ReturnFocus? = null,
    held: HeldFocus? = null,
) {
    val origin = LocalAddonReads.current?.origin
    val onOpen: OnOpen? = opens?.onOpen ?: onOpen
    Column(modifier = modifier) {
        when (val s = shown) {
            Shown.Nothing, Shown.Gone -> Unit
            Shown.Blocks -> AddonBlocks(
                of = when (contribution.template) {
                    Template.List -> BlocksOf.List
                    Template.Detail -> BlocksOf.Detail
                    else -> BlocksOf.Rows
                },
            )
            is Shown.Empty -> AddonEmpty(s.sentence)
            is Shown.Failed -> AddonFailed(s.status, contribution.addonTitle, onRetry = onRetry, held = held)
            is Shown.Drawn -> when (val content = opens?.let { o -> reachableOpens(s.content, o.leads) } ?: s.content) {
                is ContributionContent.Cards -> CardsTemplate(
                    addonTitle = contribution.addonTitle,
                    title = contribution.title,
                    items = content.items,
                    origin = origin,
                    onOpen = onOpen,
                    headingStyle = headingStyle,
                    first = first,
                    end = end,
                    line = line,
                )
                is ContributionContent.Facts -> FactsTemplate(
                    contribution.addonTitle,
                    contribution.title,
                    content.facts,
                    headingStyle = headingStyle,
                )
                is ContributionContent.Rows -> RowsTemplate(content.rows, origin, onOpen, first = first, end = end, back = back, runOn = line.runOn)
                is ContributionContent.ListOf -> ListTemplate(
                    content.items, origin, onOpen, onHold, first = first, back = back, rowKeys = content.followed.keys,
                )
                is ContributionContent.OneThing -> DetailTemplate(
                    addonTitle = contribution.addonTitle,
                    detail = content.detail,
                    origin = origin,
                    onOpen = onOpen,
                    onAction = onAction,
                    first = first,
                    notice = notice,
                    busy = busy,
                    actionFocus = actionFocus,
                    end = end,
                    back = back,
                    runOn = line.runOn,
                )
            }
        }
    }
}
