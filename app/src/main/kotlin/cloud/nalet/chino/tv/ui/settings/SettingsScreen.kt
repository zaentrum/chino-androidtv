package cloud.nalet.chino.tv.ui.settings

import androidx.compose.ui.focus.focusProperties
import androidx.compose.foundation.focusGroup
import cloud.nalet.chino.tv.data.HomeRow
import cloud.nalet.chino.tv.data.PlaybackField
import cloud.nalet.chino.tv.data.api.LoadFailure
import cloud.nalet.chino.tv.ui.theme.AsksSomething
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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.res.stringResource
import cloud.nalet.chino.tv.BuildConfig
import cloud.nalet.chino.tv.R
import cloud.nalet.chino.tv.ui.theme.Toast
import com.composables.icons.lucide.Bug
import androidx.compose.foundation.layout.size
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import cloud.nalet.chino.tv.ui.theme.ChinoText
import cloud.nalet.chino.tv.ui.theme.scrim
import com.composables.icons.lucide.Lucide

@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    /** Opens the account page (change 16.C13): the row of who is signed in,
     *  the account group's first. Null hides the row. */
    onProfile: (() -> Unit)? = null,
    /** Opens the watch history's page of its own (change 16.C29): the
     *  account group's second row. Null hides the row. */
    onHistory: (() -> Unit)? = null,
    /** Opens the prefilled Add-Server flow (clears accounts + restarts on
     *  connect to a different server). Null hides the server group. */
    onChangeServer: (() -> Unit)? = null,
    /** The connected server's address, the value of **Connected to**. */
    serverHost: String? = null,
    /** Opens the privacy policy's screen (section 16.4.6). */
    onPrivacy: () -> Unit = {},
    /** The app's version, under about. */
    version: String = BuildConfig.VERSION_NAME,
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
    val devicesShown by viewModel.devicesShown.collectAsState()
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
    // The select's list open, if one is.
    var openList by remember { mutableStateOf<ListFor?>(null) }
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
        "profile".takeIf { onProfile != null },
        "history".takeIf { onHistory != null },
        "audio", "subtitles", "intro", "next", "countdown",
        "kinds".takeIf { listsByKind.shown != null },
        *(if (homeRows.hidden != null) HomeRow.entries.map { homeRowKey(it) } else emptyList()).toTypedArray(),
        "devices".takeIf { devicesShown != null },
        "server".takeIf { onChangeServer != null },
        "report".takeIf { reportsTaken },
        "privacy",
    )
    val order = remember(keys) { ReadingOrder(keys, back::requester, start = railFocus, tracked = back::target) }
    val scroll = rememberScrollState()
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
    // A list or the report dialog that closes - a pick, BACK, close - takes
    // its focused row with it: the focus goes back to the row or the button
    // that opened it, never to the first item on the screen (the rail's
    // Home, where the next OK would leave Settings).
    val audioSelect = order["audio"]
    val subtitleSelect = order["subtitles"]
    val countdownSelect = order["countdown"]
    var opener by remember { mutableStateOf<FocusRequester?>(null) }
    val overlayOpen = openList != null || showReportPanel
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
    var toast by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(bugReport) {
        (bugReport as? BugReportState.Filed)?.let {
            toast = reportSentText(it.id, it.duplicate)
            showReportPanel = false
            viewModel.resetBugReport()
        }
    }
    val firstGroupAccount = onProfile != null || onHistory != null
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
            // The page's first control brings the page's top along with it.
            val withPageTop = pageTop and LocalFocusAlong.current
            val plain = LocalFocusAlong.current
            if (firstGroupAccount) {
                CompositionLocalProvider(LocalFocusAlong provides withPageTop) {
                    Section(title = "account") {
                        if (onProfile != null) {
                            AccountRow(
                                account = activeAccount,
                                onOpen = { back.opens("profile"); onProfile() },
                                modifier = Modifier.inReadingOrder(order, "profile"),
                            )
                        }
                        if (onHistory != null) {
                            LinkRow(
                                label = "watch history",
                                onOpen = { back.opens("history"); onHistory() },
                                modifier = Modifier.inReadingOrder(order, "history"),
                            )
                        }
                    }
                }
            }
            CompositionLocalProvider(LocalFocusAlong provides if (firstGroupAccount) plain else withPageTop) {
                Section(title = "language") {
                    SelectSetting(
                        label = "Audio",
                        value = settingName(audioChoices, s.preferredAudioLang),
                        onOpen = { opener = audioSelect; openList = ListFor.Audio },
                        modifier = Modifier.inReadingOrder(order, "audio"),
                    )
                    refused?.takeIf { it.field == PlaybackField.Audio }?.let { SaveFailedBanner(it.failure) }
                    SelectSetting(
                        label = "Subtitles",
                        value = settingName(subtitleChoices, s.preferredSubLang),
                        onOpen = { opener = subtitleSelect; openList = ListFor.Subtitles },
                        modifier = Modifier.inReadingOrder(order, "subtitles"),
                    )
                    refused?.takeIf { it.field == PlaybackField.Subtitles }?.let { SaveFailedBanner(it.failure) }
                }
            }
            Section(title = "binge watching") {
                SwitchRow(
                    label = "Auto-skip intros",
                    value = s.autoSkipIntro,
                    onChange = viewModel::setAutoSkipIntro,
                    modifier = Modifier.inReadingOrder(order, "intro"),
                )
                SwitchRow(
                    label = "Auto-play next episode",
                    value = s.autoPlayNext,
                    onChange = viewModel::setAutoPlayNext,
                    modifier = Modifier.inReadingOrder(order, "next"),
                )
                SelectSetting(
                    label = COUNTDOWN,
                    value = secondsText(s.countdownSec),
                    onOpen = { opener = countdownSelect; openList = ListFor.Countdown },
                    modifier = Modifier.inReadingOrder(order, "countdown"),
                    width = 160.dp,
                )
                refused
                    ?.takeIf { it.field != PlaybackField.Audio && it.field != PlaybackField.Subtitles }
                    ?.let { SaveFailedBanner(it.failure) }
            }
            // Only where the server keeps the setting and fills a list by
            // kind, and the account's choice is known.
            if (listsByKind.shown != null) {
                ListsByKindGroup(
                    setting = listsByKind,
                    onChange = viewModel::setListsByKind,
                    modifier = Modifier.inReadingOrder(order, "kinds"),
                )
            }
            // A switch for each row of home.
            if (homeRows.hidden != null) {
                HomeRowsGroup(
                    setting = homeRows,
                    onChange = viewModel::setHomeRow,
                    modifierOf = { row -> Modifier.inReadingOrder(order, homeRowKey(row)) },
                )
            }
            // Only where the server has a person's own devices.
            devicesShown?.let { shown ->
                Section(title = stringResource(R.string.devices_group)) {
                    SwitchRow(
                        label = stringResource(R.string.devices_shown),
                        value = shown,
                        onChange = viewModel::setShownOnDevices,
                        modifier = Modifier.inReadingOrder(order, "devices"),
                    )
                }
            }
            if (onChangeServer != null) {
                Section(title = "server") {
                    ValueRow(name = "Connected to", value = serverHost.orEmpty())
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
            // Only where the server takes reports (features.feedback in
            // /api/config). DPAD-only, so no free text: OK opens the list of
            // what can be wrong, and one more OK sends the report.
            if (reportsTaken) Section(title = "feedback") {
                SettingButtons {
                    ChinoButton(
                        onClick = {
                            viewModel.resetBugReport()
                            opener = order["report"]
                            showReportPanel = true
                        },
                        modifier = Modifier.inReadingOrder(order, "report"),
                    ) {
                        Icon(imageVector = Lucide.Bug, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(REPORT_A_BUG)
                    }
                }
            }
            // What the server's addons add, while the person's list names any.
            AddonsGroup()
            Section(title = "about") {
                ValueRow(name = "Version", value = version)
                LinkRow(
                    label = PRIVACY_POLICY,
                    onOpen = { back.opens("privacy"); onPrivacy() },
                    modifier = Modifier.inReadingOrder(order, "privacy"),
                )
            }
                }
                }
            }
        }
        when (openList) {
            ListFor.Audio -> SelectList(
                header = "audio",
                choices = audioChoices,
                value = s.preferredAudioLang,
                onPick = { code -> viewModel.setPreferredAudioLang(code); openList = null },
                onDismiss = { openList = null },
            )
            ListFor.Subtitles -> SelectList(
                header = "subtitles",
                choices = subtitleChoices,
                value = s.preferredSubLang,
                onPick = { code -> viewModel.setPreferredSubLang(code); openList = null },
                onDismiss = { openList = null },
            )
            ListFor.Countdown -> SelectList(
                header = COUNTDOWN.lowercase(),
                choices = COUNTDOWN_CHOICES,
                value = s.countdownSec.toString(),
                onPick = { code -> viewModel.setCountdownSec(code.toInt()); openList = null },
                onDismiss = { openList = null },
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
        toast?.let { Toast(text = it, modifier = Modifier.align(Alignment.BottomCenter)) { toast = null } }
    }
}

/** What the player's stop page says under a filed report's number. */
internal const val REPORT_SENT = "Sent to the people who run this server."

private const val REPORT_A_BUG = "report a bug"

/** Where a report goes, above the choices, read before OK sends anything. */
internal const val REPORT_GOES_TO = "Goes to: the people who run this server"

internal const val PRIVACY_POLICY = "Privacy policy"

internal const val COUNTDOWN = "Countdown before skip or next episode"

internal fun secondsText(seconds: Int): String = "$seconds s"

private val COUNTDOWN_CHOICES = (1..15).map { LanguageChoice(it.toString(), secondsText(it)) }

/** The toast after a report went (figure 16.23). */
internal fun reportSentText(id: Long, duplicate: Boolean): String =
    if (duplicate) "Already reported as #$id, your details added" else "Report sent as #$id"

/** What can be wrong: DPAD-only, so a list to pick from instead of free text.
 *  The one picked is the report's title. */
private val REPORT_CATEGORIES = listOf(
    "playback won't start",
    "video stutters or freezes",
    "audio out of sync",
    "subtitles wrong or missing",
    "the app is slow",
    "something else",
)

/**
 * The report dialog on a TV (section 16.4.5): where the report goes, then
 * what can be wrong, first row focused; OK on one sends it, BACK closes. A
 * report that couldn't be sent says why over the rows, which stay.
 */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun ReportProblemDialog(
    state: BugReportState,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    AsksSomething()
    BackHandler { onDismiss() }
    val firstRow = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { firstRow.requestFocus() } }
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
                // The focus stays on the rows until BACK closes the dialog,
                // as in every menu (ChoiceMenu).
                .focusProperties { exit = { FocusRequester.Cancel } }
                .focusGroup()
                .width(440.dp)
                .background(ChinoSurface)
                .border(1.dp, ChinoBorder, RectangleShape)
                .padding(vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = REPORT_A_BUG,
                style = MaterialTheme.typography.titleSmall,
                color = ChinoMuted,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
            )
            Text(
                text = REPORT_GOES_TO,
                color = ChinoFg,
                fontSize = 13.sp,
                modifier = Modifier.padding(horizontal = 20.dp),
            )
            val failed = state as? BugReportState.Failed
            val why = failed?.failure?.let { causeSentence(it) }
            Text(
                text = when {
                    failed != null -> listOfNotNull(failed.message, why).joinToString(" ")
                    state is BugReportState.Sending -> "Sending the report…"
                    else -> "What's going wrong? Pick the closest match."
                },
                color = if (failed != null) ChinoError else ChinoMuted,
                fontSize = 13.sp,
                modifier = Modifier
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 4.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite },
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
    // OK sends on its release: sent, the dialog closes and the focus goes
    // back to the button that opened it, which would take a release left
    // over for a press of its own and open the dialog again.
    var down by remember { mutableStateOf(false) }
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
                val ok = e.nativeKeyEvent.keyCode == android.view.KeyEvent.KEYCODE_DPAD_CENTER ||
                    e.nativeKeyEvent.keyCode == android.view.KeyEvent.KEYCODE_ENTER
                if (!ok) return@onKeyEvent false
                if (e.type == KeyEventType.KeyDown) {
                    if (e.nativeKeyEvent.repeatCount == 0) down = true
                } else if (e.type == KeyEventType.KeyUp && down) {
                    down = false
                    onClick()
                }
                true
            }
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // A row rests in fg-2 and turns fg on focus.
        Text(text = label, color = ChinoFocus.title(ChinoText, focus.focused), fontSize = 15.sp)
    }
}

/** Which select's list is open. */
private enum class ListFor { Audio, Subtitles, Countdown }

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

/**
 * A group of settings: its name as the heading, its rows under it, no card
 * round them and no text explaining them (change 16.C36). A focused control
 * brings the rest of its group into view where both fit.
 */
@Composable
internal fun Section(
    title: String,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val bottom = remember { PartBottom() }
    val outer = LocalFocusAlong.current
    Column(
        modifier = modifier.fillMaxWidth(0.7f).partBottom(bottom),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
            color = ChinoFg,
        )
        // Not clipped: a focused row grows past the section's edge.
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) { CompositionLocalProvider(LocalFocusAlong provides (outer and bottom)) { content() } }
    }
}

/** What a save of Separate movies and shows that failed says, before the
 *  cause's sentence. */
internal const val LISTS_BY_KIND_SAVE_FAILED = "Couldn't save the setting."

/**
 * The watchlist group (section 16.4.7): Separate movies and shows, the
 * account's choice on its switch. While it is read or saved the switch is
 * busy: it shows the choice and takes no press. A save that failed puts the
 * switch back and says so in the error banner under it, by the cause's
 * sentence, until the switch is used again (section 16.8). [modifier] is the
 * switch's.
 */
@Composable
internal fun ListsByKindGroup(
    setting: ListsByKindSetting,
    onChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val shown = setting.shown ?: return
    Section(title = "watchlist") {
        SwitchRow(
            label = "Separate movies and shows",
            value = shown,
            busy = setting.busy,
            onChange = onChange,
            modifier = modifier,
        )
        setting.failure?.let { failure -> SaveFailedBanner(failure) }
    }
}

internal fun homeRowKey(row: HomeRow): String = "home:" + row.id

/**
 * The home rows group (change 16.C28): a switch for each row of home, named
 * as the row is, all on at first. Busy while read or saved, a failed save
 * said under the group as the watchlist group says it. [modifierOf] gives
 * each switch's own modifier.
 */
@Composable
internal fun HomeRowsGroup(
    setting: HomeRowsSetting,
    onChange: (HomeRow, Boolean) -> Unit,
    modifierOf: (HomeRow) -> Modifier = { Modifier },
) {
    if (setting.hidden == null) return
    Section(title = "home rows") {
        HomeRow.entries.forEach { row ->
            SwitchRow(
                label = row.label,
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
