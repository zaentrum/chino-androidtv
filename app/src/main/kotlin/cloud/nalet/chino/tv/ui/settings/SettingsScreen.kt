package cloud.nalet.chino.tv.ui.settings

import cloud.nalet.chino.tv.data.HomeRow
import cloud.nalet.chino.tv.data.PlaybackField
import cloud.nalet.chino.tv.data.api.LoadFailure
import cloud.nalet.chino.tv.ui.theme.ChinoFg
import cloud.nalet.chino.tv.ui.theme.ChinoPage
import cloud.nalet.chino.tv.ui.theme.ChinoBorder
import cloud.nalet.chino.tv.ui.theme.ChinoError
import cloud.nalet.chino.tv.ui.theme.ChinoErrorBg
import cloud.nalet.chino.tv.ui.theme.causeSentence
import cloud.nalet.chino.tv.ui.theme.ChinoMuted
import cloud.nalet.chino.tv.ui.theme.ChinoSurface
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import cloud.nalet.chino.tv.ui.theme.ChinoButton
import cloud.nalet.chino.tv.ui.theme.ChinoFocus
import cloud.nalet.chino.tv.ui.theme.FocusKind
import cloud.nalet.chino.tv.ui.theme.focusStyle
import cloud.nalet.chino.tv.ui.theme.rememberItemFocus
import cloud.nalet.chino.tv.ui.theme.ReadingOrder
import cloud.nalet.chino.tv.ui.theme.inReadingOrder
import cloud.nalet.chino.tv.ui.theme.readingOrderGroup
import cloud.nalet.chino.tv.ui.theme.rememberReturnFocus
import cloud.nalet.chino.tv.ui.theme.requestSoon
import cloud.nalet.chino.tv.ui.theme.ScrollsClearOfEdges
import cloud.nalet.chino.tv.ui.theme.Shell
import cloud.nalet.chino.tv.ui.theme.LocalFocusAlong
import cloud.nalet.chino.tv.ui.theme.PageTop
import cloud.nalet.chino.tv.ui.theme.PartBottom
import cloud.nalet.chino.tv.ui.theme.and
import cloud.nalet.chino.tv.ui.theme.pageTop
import cloud.nalet.chino.tv.ui.theme.partBottom
import androidx.compose.runtime.CompositionLocalProvider
import androidx.tv.material3.Text
import androidx.tv.material3.Icon
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.size
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import cloud.nalet.chino.tv.ui.theme.ChinoText
import cloud.nalet.chino.tv.ui.theme.ChoiceMenu
import cloud.nalet.chino.tv.ui.theme.ChoiceRow
import cloud.nalet.chino.tv.ui.theme.scrim
import com.composables.icons.lucide.ChevronDown
import com.composables.icons.lucide.Lucide
import androidx.compose.foundation.ScrollState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.key
import cloud.nalet.chino.tv.ui.theme.FocusAlong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    onSwitchAccount: (() -> Unit)? = null,
    /** Opens the Profile + watch-history surface (web/mobile parity). Null
     *  hides the row. */
    onProfile: (() -> Unit)? = null,
    /** Opens the watch history's page of its own (change 16.C29): a row of
     *  the account group beside the account row. Null hides the row. */
    onHistory: (() -> Unit)? = null,
    /** Opens Delete Account (the signed-in account and what the server keeps
     *  of it, asked first). Null hides the button. */
    onDeleteAccount: (() -> Unit)? = null,
    /** Opens the prefilled Add-Server flow (clears accounts + restarts on
     *  connect to a different server). Null hides the row. */
    onChangeServer: (() -> Unit)? = null,
    /** Current connected-server host, shown as the row subtitle. */
    serverHost: String? = null,
    onHomeNav: () -> Unit = {},
    onMoviesNav: () -> Unit = {},
    onSeriesNav: () -> Unit = {},
    onSearch: () -> Unit = {},
    onWatchlist: () -> Unit = {},
    onZapNav: () -> Unit,
    onAccountClick: () -> Unit = {},
    noticesBell: cloud.nalet.chino.tv.ui.notices.NoticesBell? = null,
    activeAccount: cloud.nalet.chino.tv.data.auth.Account? = null,
    /** Opened by home's manage home (change 4.C26): the focus goes to the
     *  first switch of the home group, not the rail. */
    focusHomeGroup: Boolean = false,
    /** The focus was placed, or the page was left: the request is spent. */
    onHomeGroupFocused: () -> Unit = {},
) {
    val s by viewModel.state.collectAsState()
    val refused by viewModel.refused.collectAsState()
    val reportsTaken by viewModel.reportsTaken.collectAsState()
    val listsByKind by viewModel.listsByKind.collectAsState()
    val homeRows by viewModel.homeRows.collectAsState()
    val bugReport by viewModel.bugReport.collectAsState()
    var showReportPanel by remember { mutableStateOf(false) }
    // The languages each setting offers (LanguageChoices.kt): the server's
    // subtitle languages, every language for the audio - where every
    // language is offered, the one set and the TV's first.
    val serverLanguages by viewModel.serverSubtitleLanguages.collectAsState()
    val tvLanguage = cloud.nalet.chino.tv.ui.player.deviceLanguage(
        androidx.compose.ui.platform.LocalConfiguration.current.locales[0],
    )
    val subtitleChoices = remember(serverLanguages, s.preferredSubLang, tvLanguage) {
        subtitleLanguageChoices(serverLanguages, s.preferredSubLang, tvLanguage)
    }
    val audioChoices = remember(s.preferredAudioLang, tvLanguage) { audioLanguageChoices(s.preferredAudioLang, tvLanguage) }
    // The language menu open, if one is.
    var languageMenu by remember { mutableStateOf<LanguageMenuFor?>(null) }
    // Opened from the rail, the focus stays on the rail's Settings; back
    // from what a button opened - your account, delete account, change
    // server - it is on that button. Never the rail's Home.
    val railFocus = remember { FocusRequester() }
    // The page's controls in reading order (ReadingOrder): RIGHT to the
    // next and LEFT to the one before, never a jump to whatever lies
    // nearest - LEFT from the first to the rail's Settings; nothing past the
    // last, DOWN from the last on the page; the rail's RIGHT onto the first.
    val back = rememberReturnFocus()
    val keys = listOfNotNull(
        "intro", "credits", "next", "fewer", "more",
        "kinds".takeIf { listsByKind.shown != null },
        *(if (homeRows.hidden != null) HomeRow.entries.map { homeRowKey(it) } else emptyList()).toTypedArray(),
        "audio", "subtitles",
        "profile".takeIf { onProfile != null },
        "history".takeIf { onHistory != null },
        "switch".takeIf { onSwitchAccount != null },
        "delete".takeIf { onDeleteAccount != null },
        "server".takeIf { onChangeServer != null },
        "report".takeIf { reportsTaken },
    )
    val order = remember(keys) { ReadingOrder(keys, back::requester, start = railFocus) }
    // Under the last section, the group addons: what ends the page, brought
    // into view by that section's controls.
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    val pageEnd = remember(scroll, scope) { PageEnd(scroll, scope) }
    val lastKey = keys.last()
    fun endsPage(vararg sectionKeys: String) = lastKey in sectionKeys
    fun endAlong(vararg sectionKeys: String): FocusAlong? = pageEnd.bottom.takeIf { endsPage(*sectionKeys) }
    fun endKeys(vararg sectionKeys: String): Modifier = if (endsPage(*sectionKeys)) pageEnd.onDown else Modifier
    LaunchedEffect(Unit) {
        if (!focusHomeGroup && !back.restore()) requestSoon(railFocus)
    }
    LaunchedEffect(focusHomeGroup, homeRows.hidden != null) {
        if (focusHomeGroup && homeRows.hidden != null) {
            requestSoon(order[homeRowKey(HomeRow.entries.first())])
            onHomeGroupFocused()
        }
    }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { onHomeGroupFocused() } }
    // A menu or the report dialog that closes - a pick, BACK, close - takes
    // its focused row with it: the focus goes back to the row or the button
    // that opened it, never to the first item on the screen (the rail's
    // Home, where the next OK would leave Settings).
    val audioRow = order["audio"]
    val subtitleRow = order["subtitles"]
    var opener by remember { mutableStateOf<FocusRequester?>(null) }
    val overlayOpen = languageMenu != null || showReportPanel
    // The page's top, its "settings" heading, comes back into view with the
    // focus on its first control: back UP from the sections below, and UP
    // there.
    val pageTop = remember { PageTop() }
    LaunchedEffect(overlayOpen) {
        if (!overlayOpen) {
            opener?.let { runCatching { it.requestFocus() } }
            opener = null
        }
    }
    // Integrated into the same shell as the rest of the app — rail (Settings
    // active) + top bar — instead of a standalone full-screen page.
    ChinoPage {
        Row(modifier = Modifier.fillMaxSize()) {
            cloud.nalet.chino.tv.ui.library.TvSideRail(
                activeType = null,
                settingsActive = true,
                onHome = onHomeNav,
                onMovies = onMoviesNav,
                onSeries = onSeriesNav,
                onWatchlist = onWatchlist,
                onZap = onZapNav,
                onSettings = {},
                activeFocus = railFocus,
            )
            Column(modifier = Modifier.fillMaxHeight().weight(1f)) {
                cloud.nalet.chino.tv.ui.library.TvTopBar(
                    onSearch = onSearch,
                    noticesBell = noticesBell,
                    activeAccount = activeAccount,
                    onAccountClick = onAccountClick,
                )
                // The page scrolls out to the screen's right and bottom edges,
                // as Home and a title's page do: what scrolls by shows out to
                // them; what rests keeps the shell's gutter, and a focused
                // control is brought into view a gutter clear of the bottom.
                ScrollsClearOfEdges(trailing = Shell.Gutter) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .readingOrderGroup(order)
                        .verticalScroll(scroll)
                        .pageTop(pageTop)
                        .padding(Shell.Gutter),
                    verticalArrangement = Arrangement.spacedBy(24.dp),
                ) {
            Text(
                text = "settings",
                style = MaterialTheme.typography.displaySmall,
                fontWeight = FontWeight.Bold,
                color = ChinoFg,
            )
            Section(
                title = "binge watching",
                subtitle = "Skip recurring parts back-to-back without leaving the player. " +
                    "A short countdown gives you a chance to cancel before each skip fires.",
            ) {
                // The page's first control: its top along with it, and the
                // section's text.
                CompositionLocalProvider(LocalFocusAlong provides (pageTop and LocalFocusAlong.current)) {
                    ToggleRow(
                        label = "Auto-skip intros & recaps",
                        help = "Skips the title sequence and any \"Previously on…\" recap at the top of an episode.",
                        value = s.autoSkipIntro,
                        onChange = viewModel::setAutoSkipIntro,
                        modifier = Modifier.inReadingOrder(order, "intro"),
                    )
                }
                ToggleRow(
                    label = "Auto-skip credits",
                    help = "Skips the closing credits at the end of an episode.",
                    value = s.autoSkipCredits,
                    onChange = viewModel::setAutoSkipCredits,
                    modifier = Modifier.inReadingOrder(order, "credits"),
                )
                ToggleRow(
                    label = "Auto-play next episode",
                    help = "Starts the next episode automatically when credits roll.",
                    value = s.autoPlayNext,
                    onChange = viewModel::setAutoPlayNext,
                    modifier = Modifier.inReadingOrder(order, "next"),
                )
                StepperRow(
                    label = "Countdown before auto-skip",
                    help = "Seconds the countdown stays on screen before the player skips.",
                    value = s.countdownSec,
                    suffix = "s",
                    min = 1,
                    max = 15,
                    onChange = viewModel::setCountdownSec,
                    fewer = Modifier.inReadingOrder(order, "fewer"),
                    more = Modifier.inReadingOrder(order, "more"),
                )
                refused
                    ?.takeIf { it.field != PlaybackField.Audio && it.field != PlaybackField.Subtitles }
                    ?.let { SaveFailedBanner(it.failure) }
            }
            // After binge watching, only where the server keeps the setting
            // and fills a list by kind, and the account's choice is known.
            if (listsByKind.shown != null) {
                ListsByKindGroup(
                    setting = listsByKind,
                    onChange = viewModel::setListsByKind,
                    modifier = Modifier.inReadingOrder(order, "kinds"),
                )
            }
            // After the watchlist group: a switch for each row of home.
            if (homeRows.hidden != null) {
                HomeRowsGroup(
                    setting = homeRows,
                    onChange = viewModel::setHomeRow,
                    modifierOf = { row -> Modifier.inReadingOrder(order, homeRowKey(row)) },
                )
            }
            Section(
                title = "audio",
                // The same text in every app (docs/chino, playback: the audio
                // setting).
                subtitle = "Titles play with audio in the language you pick here, where they have it. " +
                    "With Original, each title plays in the language it was made in. " +
                    "A choice in the player applies only to what's playing now.",
            ) {
                LanguageSettingRow(
                    choices = audioChoices,
                    value = s.preferredAudioLang,
                    onOpen = { opener = audioRow; languageMenu = LanguageMenuFor.Audio },
                    modifier = Modifier.inReadingOrder(order, "audio"),
                )
                refused?.takeIf { it.field == PlaybackField.Audio }?.let { SaveFailedBanner(it.failure) }
            }
            Section(
                title = "subtitles",
                // The same text in every app (docs/chino, subtitles).
                subtitle = "Subtitles in the language you pick here come on when a title's audio is in another " +
                    "language. Otherwise, only the foreign-language parts get subtitles, where a title has them. " +
                    "A choice in the player applies only to what's playing now.",
                along = endAlong("subtitles"),
                modifier = endKeys("subtitles"),
            ) {
                LanguageSettingRow(
                    choices = subtitleChoices,
                    value = s.preferredSubLang,
                    onOpen = { opener = subtitleRow; languageMenu = LanguageMenuFor.Subtitles },
                    modifier = Modifier.inReadingOrder(order, "subtitles"),
                )
                refused?.takeIf { it.field == PlaybackField.Subtitles }?.let { SaveFailedBanner(it.failure) }
            }
            if (onSwitchAccount != null || onProfile != null || onHistory != null || onDeleteAccount != null) {
                Section(
                    title = "account",
                    // "account", the word for who is watching (docs/chino words).
                    subtitle = "See your account and its watch history, sign in to another " +
                        "account or add one, or delete your account.",
                    along = endAlong("profile", "history", "switch", "delete"),
                    modifier = endKeys("profile", "history", "switch", "delete"),
                ) {
                    SettingButtons {
                        // Profile first (mirrors chino-mobile's Settings Account
                        // ordering): identity + watch history.
                        if (onProfile != null) {
                            ChinoButton(
                                onClick = { back.opens("profile"); onProfile() },
                                modifier = Modifier.inReadingOrder(order, "profile"),
                            ) {
                                Text("see your account")
                            }
                        }
                        // The watch history, a page of its own beside the account.
                        if (onHistory != null) {
                            ChinoButton(
                                onClick = { back.opens("history"); onHistory() },
                                modifier = Modifier.inReadingOrder(order, "history"),
                            ) {
                                Text("watch history")
                            }
                        }
                        if (onSwitchAccount != null) {
                            ChinoButton(
                                onClick = { back.opens("switch"); onSwitchAccount() },
                                modifier = Modifier.inReadingOrder(order, "switch"),
                            ) {
                                Text("switch account")
                            }
                        }
                        // Last in the row: a screen of its own asks before
                        // anything is deleted.
                        if (onDeleteAccount != null) {
                            ChinoButton(
                                onClick = { back.opens("delete"); onDeleteAccount() },
                                modifier = Modifier.inReadingOrder(order, "delete"),
                            ) {
                                Text("delete account")
                            }
                        }
                    }
                }
            }
            // Change-server entry — re-opens Add-Server prefilled with the
            // current server. Connecting to a DIFFERENT server clears the
            // existing accounts (their tokens are for the old issuer) and
            // restarts the process, then routes back to sign-in. Mirrors
            // chino-mobile's Settings "Change server" row.
            if (onChangeServer != null) {
                Section(
                    title = "server",
                    subtitle = serverHost?.let { "Connected to $it." }
                        ?: "Connect to a different Chino server.",
                    along = endAlong("server"),
                    modifier = endKeys("server"),
                ) {
                    SettingButtons {
                        ChinoButton(
                            onClick = { back.opens("server"); onChangeServer() },
                            modifier = Modifier.inReadingOrder(order, "server"),
                        ) {
                            Text("change server")
                        }
                    }
                }
            }
            // Manual bug-report entry — DPAD-only, so no free text: OK opens
            // a canned-category picker (panel overlay below) and one more OK
            // files the report through BugReporter.reportManual. Mirrors
            // chino-mobile's Settings "Report a bug" dialog minus the
            // keyboard.
            // Only where the server takes reports: the line promises them a
            // recipient (features.feedback in /api/config).
            if (reportsTaken) Section(
                title = "feedback",
                subtitle = "Tell the people who run this server. The app's and the device's details go with your report.",
                along = endAlong("report"),
                modifier = endKeys("report"),
            ) {
                SettingButtons {
                    ChinoButton(
                        onClick = {
                            // Reset BEFORE showing so a stale Filed/Failed body
                            // from the previous report doesn't flash.
                            viewModel.resetBugReport()
                            opener = order["report"]
                            showReportPanel = true
                        },
                        modifier = Modifier.inReadingOrder(order, "report"),
                    ) {
                        Text("report a problem")
                    }
                }
            }
            // Last, where about follows once the TV has one (19.10): what the
            // server's addons add, while the person's list names any.
            AddonsGroup(modifier = Modifier.partBottom(pageEnd.bottom))
                }
                }
            }
        }
        when (languageMenu) {
            LanguageMenuFor.Audio -> LanguageMenu(
                header = "audio language",
                choices = audioChoices,
                value = s.preferredAudioLang,
                onPick = { code -> viewModel.setPreferredAudioLang(code); languageMenu = null },
                onDismiss = { languageMenu = null },
            )
            LanguageMenuFor.Subtitles -> LanguageMenu(
                header = "subtitle language",
                choices = subtitleChoices,
                value = s.preferredSubLang,
                onPick = { code -> viewModel.setPreferredSubLang(code); languageMenu = null },
                onDismiss = { languageMenu = null },
            )
            null -> Unit
        }
        if (showReportPanel) {
            ReportProblemDialog(
                state = bugReport,
                onPick = viewModel::fileBugReport,
                onDismiss = { showReportPanel = false },
            )
        }
    }
}

/** What a filed report says under its number: where it went. */
internal const val REPORT_SENT = "Sent to the people who run this server."

/** Canned bug-report categories — DPAD-only, so the manual path offers a
 *  pick-one list instead of free text (no on-screen-IME round-trip in this
 *  iteration). The category doubles as the ticket title; "Something else"
 *  exists so nothing is unreportable. */
private val REPORT_CATEGORIES = listOf(
    "Playback won't start",
    "Video stutters or freezes",
    "Audio out of sync",
    "Subtitles wrong or missing",
    "App is slow",
    "Something else",
)

/**
 * Manual bug-report picker — full-screen scrim + #161B22 card, the player
 * MenuPopover idiom (focusable rows, CENTER/ENTER selects, BACK closes, first
 * row auto-focuses). Selecting a category files the report through
 * SettingsViewModel.fileBugReport: success swaps the card body for
 * "Filed bug #id" / "Added to existing bug #id" (server deduplicated),
 * failure shows a plain-language line above the rows so the user can retry.
 */
@Composable
private fun ReportProblemDialog(
    state: BugReportState,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    BackHandler { onDismiss() }
    val firstRow = remember { FocusRequester() }
    val closeRow = remember { FocusRequester() }
    val filed = state as? BugReportState.Filed
    // First category row grabs focus on open; the Close row takes over once
    // the report is filed (the category rows it replaced are gone).
    LaunchedEffect(filed != null) {
        runCatching { (if (filed != null) closeRow else firstRow).requestFocus() }
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .scrim(),
        contentAlignment = Alignment.Center,
    ) {
        // Its rows set in from its sides, so a focused row's growth stays
        // inside it, as in every menu (ChoiceMenu).
        Column(
            modifier = Modifier
                .width(440.dp)
                .background(ChinoSurface)
                .border(1.dp, ChinoBorder, RectangleShape)
                .padding(vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (filed != null) {
                Text(
                    text = if (filed.duplicate) "Added to existing bug #${filed.id}"
                    else "Filed bug #${filed.id}",
                    color = ChinoFg,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 20.dp),
                )
                Text(
                    text = REPORT_SENT,
                    color = ChinoMuted,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
                )
                ReportDialogRow(
                    label = "Close",
                    focusRequester = closeRow,
                    onClick = onDismiss,
                )
            } else {
                Text(
                    text = "report a problem",
                    style = MaterialTheme.typography.titleSmall,
                    color = ChinoMuted,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
                )
                Text(
                    text = when (state) {
                        // Manual reports DO surface failures (auto reports
                        // never do) — inline, with the rows kept for a retry.
                        is BugReportState.Failed -> state.message
                        is BugReportState.Sending -> "Sending the report…"
                        else -> "What's going wrong? Pick the closest match."
                    },
                    color = if (state is BugReportState.Failed) ChinoError else ChinoMuted,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(horizontal = 20.dp).padding(bottom = 4.dp),
                )
                REPORT_CATEGORIES.forEachIndexed { idx, category ->
                    ReportDialogRow(
                        label = category,
                        focusRequester = firstRow.takeIf { idx == 0 },
                        // Swallow repeat presses while a submit is in flight.
                        onClick = { if (state !is BugReportState.Sending) onPick(category) },
                    )
                }
            }
        }
    }
}

/** Focusable dialog row — structural clone of the player's PlayerMenuRow
 *  (CENTER/ENTER select, a row in the focus style) so the picker inherits the
 *  same DPAD model as every other panel. */
@Composable
private fun ReportDialogRow(
    label: String,
    focusRequester: FocusRequester? = null,
    onClick: () -> Unit,
) {
    val focus = rememberItemFocus()
    Row(
        modifier = Modifier
            // Set in from the panel's sides by more than a focused row grows
            // (1 % each side), its text where the panel's other text is.
            .padding(horizontal = 6.dp)
            .fillMaxWidth()
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .focusStyle(focus, FocusKind.Row, surface = Color.Transparent)
            .focusable()
            .onKeyEvent { e ->
                if (e.type == KeyEventType.KeyDown &&
                    (e.nativeKeyEvent.keyCode == android.view.KeyEvent.KEYCODE_DPAD_CENTER ||
                        e.nativeKeyEvent.keyCode == android.view.KeyEvent.KEYCODE_ENTER)) {
                    onClick(); true
                } else false
            }
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // A row rests in fg-2 and turns fg on focus.
        Text(text = label, color = ChinoFocus.title(ChinoText, focus.focused), fontSize = 15.sp)
    }
}

/** Which language setting's menu is open. */
private enum class LanguageMenuFor { Audio, Subtitles }

/**
 * A language setting: a row in the focus style with the language set ("off",
 * "Original", "German"), which opens its menu of one choice ([LanguageMenu]),
 * as the languages can be many - every language, where the server names none.
 */
@Composable
internal fun LanguageSettingRow(
    choices: List<LanguageChoice>,
    value: String,
    onOpen: () -> Unit,
    focus: cloud.nalet.chino.tv.ui.theme.ItemFocus = rememberItemFocus(),
    /** Takes the focus back when the row's menu closes. */
    focusRequester: FocusRequester? = null,
    /** Before its focus target: its place in the page's reading order. */
    modifier: Modifier = Modifier,
) {
    val name = settingName(choices, value)
    Row(
        modifier = modifier
            // Set in from the section's sides by more than a focused row
            // grows (1 % each side), its text where the other rows' is.
            .padding(horizontal = 8.dp)
            .fillMaxWidth()
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .focusStyle(focus, FocusKind.Row, surface = Color.Transparent)
            .semantics(mergeDescendants = true) {}
            .focusable()
            .onKeyEvent { e ->
                val ok = e.nativeKeyEvent.keyCode == android.view.KeyEvent.KEYCODE_DPAD_CENTER ||
                    e.nativeKeyEvent.keyCode == android.view.KeyEvent.KEYCODE_ENTER
                if (ok && e.type == KeyEventType.KeyDown && e.nativeKeyEvent.repeatCount == 0) {
                    onOpen(); true
                } else ok
            }
            .clickable(onClick = onOpen)
            .padding(horizontal = 8.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // Its name and its value fg-2 at rest, fg on focus.
        Text(
            text = "Language",
            color = ChinoFocus.title(ChinoText, focus.focused),
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f),
        )
        Text(text = name, color = ChinoFocus.title(ChinoText, focus.focused))
        Icon(
            imageVector = Lucide.ChevronDown,
            contentDescription = null,
            tint = ChinoFocus.text(ChinoMuted, focus.focused),
            modifier = Modifier.size(18.dp),
        )
    }
}

/**
 * A language setting's menu of one choice (ChoiceMenu, the player's menus'
 * look): [choices] by name, the one set picked and focused first; OK picks
 * and closes, BACK closes.
 */
@Composable
internal fun LanguageMenu(
    header: String,
    choices: List<LanguageChoice>,
    value: String,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    BackHandler { onDismiss() }
    val picked = chosenLanguage(choices, value)?.code ?: choices.first().code
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focusRequester.requestFocus() } }
    Box(
        modifier = Modifier.fillMaxSize().scrim(),
        contentAlignment = Alignment.Center,
    ) {
        ChoiceMenu(header = header, minWidth = 360.dp, maxHeight = 440.dp) {
            choices.forEach { choice ->
                ChoiceRow(
                    label = choice.name,
                    selected = choice.code == picked,
                    focusRequester = focusRequester.takeIf { choice.code == picked },
                    onClick = { onPick(choice.code) },
                )
            }
        }
    }
}

/** A section's buttons, in a row: at the left edge every control of a
 *  section has, the row's padding, and 12 dp between a focused one's grown
 *  ring and the next. */
@Composable
internal fun SettingButtons(content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(ChinoFocus.ControlGap),
        content = content,
    )
}

/** A setting: its [title], its controls, and [subtitle], the text that
 *  explains them, under them - none where each control has its own line.
 *  A focused control brings that text into view along with itself where
 *  both fit - "Connected to …" under change server, the page's last line,
 *  never cut at the screen's bottom. [along] is more its controls bring
 *  along: the page's end, for the page's last section ([PageEnd]). */
@Composable
internal fun Section(
    title: String,
    subtitle: String?,
    along: FocusAlong? = null,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val bottom = remember { PartBottom() }
    val outer = LocalFocusAlong.current
    Column(
        modifier = modifier.fillMaxWidth(0.7f).partBottom(bottom),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
            color = ChinoFg,
        )
        // Not clipped: a focused row grows past the section's edge.
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface)
                .padding(vertical = 8.dp),
        ) { CompositionLocalProvider(LocalFocusAlong provides (outer and bottom and along)) { content() } }
        // What the setting does, under it: read after the choice it explains.
        if (subtitle != null) {
            Text(
                text = subtitle,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * What ends Settings, under its last controls: the group **addons**, which
 * holds nothing to press, so the focus never reaches it. The last section's
 * controls bring it into view along with themselves where both fit
 * ([bottom], placed on the group); DOWN on them, where nothing below takes
 * the focus, scrolls the page to its end ([onDown], on that section), so a
 * group taller than that room is seen whole too. [scroll] is the page's.
 */
@Stable
internal class PageEnd(private val scroll: ScrollState, private val scope: CoroutineScope) {
    val bottom = PartBottom()

    val onDown: Modifier = Modifier.onKeyEvent { e ->
        if (e.type == KeyEventType.KeyDown && e.key == Key.DirectionDown) {
            scope.launch { scroll.animateScrollTo(scroll.maxValue) }
        }
        // The focus goes where it would: nowhere below the last controls.
        false
    }
}

/** The line under Separate movies and shows (section 16.4.7). */
internal const val LISTS_BY_KIND_HINT = "Every list shows its movies in one row and its shows in another. " +
    "Your choice goes with your account, to every device you sign in on."

/** What a save of Separate movies and shows that failed says, before the
 *  cause's sentence. */
internal const val LISTS_BY_KIND_SAVE_FAILED = "Couldn't save the setting."

/**
 * The watchlist group (section 16.4.7): Separate movies and shows, its line
 * under it, the account's choice on its switch. While it is read or saved the
 * switch is busy: it shows the choice and takes no press. A save that failed
 * puts the switch back and says so in the error banner under it, by the
 * cause's sentence, until the switch is used again (section 16.8).
 * [modifier] is the switch's.
 */
@Composable
internal fun ListsByKindGroup(
    setting: ListsByKindSetting,
    onChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val shown = setting.shown ?: return
    Section(title = "watchlist", subtitle = null) {
        ToggleRow(
            label = "Separate movies and shows",
            help = LISTS_BY_KIND_HINT,
            value = shown,
            busy = setting.busy,
            onChange = onChange,
            modifier = modifier,
        )
        setting.failure?.let { failure -> SaveFailedBanner(failure) }
    }
}

/** The one line under the home group's heading (section 16.4.8). */
internal const val HOME_GROUP_LINE = "Choose which rows home shows. Your choice goes with your account, to every device you sign in on."

internal fun homeRowKey(row: HomeRow): String = "home:" + row.id

/**
 * The home group (change 16.C28): a switch for each row of home, named as the
 * row is, its line under it, all on at first. Busy while read or saved, a
 * failed save said under the group as the watchlist group says it.
 * [modifierOf] gives each switch's own modifier.
 */
@Composable
internal fun HomeRowsGroup(
    setting: HomeRowsSetting,
    onChange: (HomeRow, Boolean) -> Unit,
    modifierOf: (HomeRow) -> Modifier = { Modifier },
) {
    if (setting.hidden == null) return
    Section(title = "home", subtitle = HOME_GROUP_LINE) {
        HomeRow.entries.forEach { row ->
            ToggleRow(
                label = row.label,
                help = null,
                value = setting.shown(row),
                busy = setting.busy,
                onChange = { onChange(row, it) },
                modifier = modifierOf(row),
            )
        }
        setting.failure?.let { failure -> SaveFailedBanner(failure) }
    }
}

@Composable
private fun SaveFailedBanner(failure: LoadFailure) {
    val cause = causeSentence(failure)
    Text(
        text = listOfNotNull(LISTS_BY_KIND_SAVE_FAILED, cause).joinToString(" "),
        color = ChinoFg,
        modifier = Modifier
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .fillMaxWidth()
            .background(ChinoErrorBg)
            .border(1.dp, ChinoError, RectangleShape)
            .semantics { liveRegion = LiveRegionMode.Polite }
            .padding(horizontal = 14.dp, vertical = 10.dp),
    )
}

@Composable
private fun ToggleRow(
    label: String,
    help: String?,
    value: Boolean,
    onChange: (Boolean) -> Unit,
    /** On its on/off button. */
    modifier: Modifier = Modifier,
    /** Its choice is being read or saved: it shows it, and a press does
     *  nothing. */
    busy: Boolean = false,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = label, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Medium)
            if (help != null) Text(
                text = help,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        // A two-state pill: ON/OFF. Inactive uses surface tint, active uses
        // primary fill so the chip clearly reads as enabled; a filled one keeps
        // its fill on focus.
        // Never disabled while busy: a disabled button would drop the focus.
        ChinoButton(
            onClick = { if (!busy) onChange(!value) },
            modifier = modifier,
            container = if (value) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
            content = if (value) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
            filled = value,
        ) {
            Text(text = if (value) "on" else "off", fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun StepperRow(
    label: String,
    help: String,
    value: Int,
    suffix: String,
    min: Int,
    max: Int,
    onChange: (Int) -> Unit,
    /** On its − and its + buttons. */
    fewer: Modifier = Modifier,
    more: Modifier = Modifier,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = label, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Medium)
            Text(
                text = help,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            // Room for a focused button's grown ring beside the value.
            horizontalArrangement = Arrangement.spacedBy(ChinoFocus.ControlGap),
        ) {
            ChinoButton(onClick = { if (value > min) onChange(value - 1) }, modifier = fewer) { Text("−") }
            Box(
                modifier = Modifier
                    .width(72.dp)
                    .clip(RectangleShape)
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .border(
                        width = 1.dp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        shape = RectangleShape,
                    )
                    .padding(vertical = 8.dp),
            ) {
                Text(
                    text = "$value$suffix",
                    modifier = Modifier.fillMaxWidth(),
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
            }
            ChinoButton(onClick = { if (value < max) onChange(value + 1) }, modifier = more) { Text("+") }
        }
    }
}
