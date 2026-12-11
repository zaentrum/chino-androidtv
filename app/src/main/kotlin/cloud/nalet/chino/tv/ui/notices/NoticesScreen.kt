package cloud.nalet.chino.tv.ui.notices

import androidx.tv.material3.MaterialTheme
import cloud.nalet.chino.tv.ui.theme.ChinoFg
import cloud.nalet.chino.tv.ui.theme.ChinoPage
import cloud.nalet.chino.tv.ui.theme.rememberItemFocus
import cloud.nalet.chino.tv.ui.theme.focusStyle
import cloud.nalet.chino.tv.ui.theme.FocusKind
import cloud.nalet.chino.tv.ui.theme.ChinoFocus
import cloud.nalet.chino.tv.ui.theme.ChinoButton
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import cloud.nalet.chino.tv.data.Notice
import cloud.nalet.chino.tv.data.NoticeList
import cloud.nalet.chino.tv.data.ageText
import cloud.nalet.chino.tv.data.auth.Account
import cloud.nalet.chino.tv.data.fromText
import cloud.nalet.chino.tv.data.OPEN_PAGE
import cloud.nalet.chino.tv.data.addons.Leads
import cloud.nalet.chino.tv.data.noticeItemId
import cloud.nalet.chino.tv.data.noticePage
import cloud.nalet.chino.tv.data.plainText
import cloud.nalet.chino.tv.ui.addons.LocalAddonGo
import cloud.nalet.chino.tv.ui.addons.contributionsView
import cloud.nalet.chino.tv.ui.library.TvIconCell
import cloud.nalet.chino.tv.ui.library.TvSideRail
import cloud.nalet.chino.tv.ui.library.TvTopBar
import cloud.nalet.chino.tv.ui.theme.ChinoAccent
import cloud.nalet.chino.tv.ui.theme.ChinoMuted
import cloud.nalet.chino.tv.ui.theme.ChinoSurface
import cloud.nalet.chino.tv.ui.theme.ChinoText
import cloud.nalet.chino.tv.ui.theme.Shell
import com.composables.icons.lucide.CheckCheck
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.Trash2
import kotlinx.coroutines.delay

/** How often the ages ("now", "5m") move on while the screen is up. */
private const val AGE_TICK_MS = 30_000L

/** The rows' width, as on the profile's history. */
private const val ROW_WIDTH = 0.85f

/**
 * The Notices screen: what addons told the signed-in person, newest first —
 * whom each is from and when, its title and its body, as plain text with the
 * body's line breaks. Reached from the bell in the top bar, inside the app
 * shell (rail + top bar) like every other destination; its own bell keeps
 * asking, so a notice that comes in shows up here.
 *
 * D-pad: focus starts on the newest notice (back from a title, on the notice
 * that opened it); UP and DOWN move between notices, RIGHT reaches a notice's
 * Delete, UP from the first reaches Mark All Read. OK opens a notice: it is
 * read, and one about a title opens the title's detail screen; else one that
 * names a page of its addon's opens that page, under "open page", where the
 * person's list names it as a page for one thing (19.5.6) - one whose page
 * the server no longer offers is only read. A TV shows no web page, so a
 * notice's link is not followed — the text alone is shown.
 */
@Composable
fun NoticesScreen(
    viewModel: NoticesViewModel,
    onItemSelected: (String) -> Unit,
    noticesBell: NoticesBell? = null,
    onHomeNav: () -> Unit = {},
    onMoviesNav: () -> Unit = {},
    onSeriesNav: () -> Unit = {},
    onSearch: () -> Unit = {},
    onSettings: () -> Unit = {},
    onWatchlist: () -> Unit = {},
    onZapNav: () -> Unit,
    onAccountClick: () -> Unit = {},
    activeAccount: Account? = null,
) {
    val state by viewModel.state.collectAsState()
    val account = activeAccount?.id
    // The pages a notice may open: the person's list, as the TV shows it.
    val pages = contributionsView().contributions
    val go = LocalAddonGo.current
    // The ages move on while the screen is up: "now" becomes "1m".
    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            delay(AGE_TICK_MS)
            value = System.currentTimeMillis()
        }
    }
    ChinoPage {
        Row(modifier = Modifier.fillMaxSize()) {
            TvSideRail(
                activeType = "notices", // non-matching → no rail item highlighted
                onHome = onHomeNav,
                onMovies = onMoviesNav,
                onSeries = onSeriesNav,
                onWatchlist = onWatchlist,
                onZap = onZapNav,
                onSettings = onSettings,
            )
            Column(modifier = Modifier.fillMaxHeight().weight(1f)) {
                TvTopBar(
                    onSearch = onSearch,
                    noticesBell = noticesBell,
                    activeAccount = activeAccount,
                    onAccountClick = onAccountClick,
                )
                // The signed-in person's notices only, once asked for them.
                NoticesList(
                    list = state.list.takeIf { account != null && state.isFor(account) },
                    now = now,
                    opensPage = { notice -> noticePage(notice, pages) != null && go != null },
                    onOpen = { notice ->
                        if (account != null) viewModel.open(account, notice)
                        // Its title first, else its page; else it is only read.
                        val item = noticeItemId(notice)
                        if (item != null) {
                            onItemSelected(item)
                        } else {
                            noticePage(notice, pages)?.let { Leads.Page(it) }?.takeIf { go?.goes(it) == true }?.let { go?.go(it) }
                        }
                    },
                    onReadAll = { if (account != null) viewModel.readAll(account) },
                    onDelete = { notice -> if (account != null) viewModel.delete(account, notice) },
                )
            }
        }
    }
}

@Composable
private fun NoticesList(
    list: NoticeList?,
    now: Long,
    opensPage: (Notice) -> Boolean,
    onOpen: (Notice) -> Unit,
    onReadAll: () -> Unit,
    onDelete: (Notice) -> Unit,
) {
    val notices = list?.notices.orEmpty()
    val unread = list?.unread ?: 0
    val listState = rememberLazyListState()
    // One requester per notice, so focus can be put on any of them.
    val requesters = remember { mutableMapOf<String, FocusRequester>() }
    fun focusOf(id: String) = requesters.getOrPut(id) { FocusRequester() }
    suspend fun focusNotice(index: Int) {
        val target = notices.getOrNull(index) ?: return
        // The header is the list's first item.
        listState.scrollToItem(index + 1)
        withFrameNanos { }
        runCatching { focusOf(target.id).requestFocus() }
    }

    // On entry, focus the notice last opened from here (BACK from its title
    // lands on it), else the newest.
    var lastOpened by rememberSaveable { mutableStateOf<String?>(null) }
    var entered by remember { mutableStateOf(false) }
    LaunchedEffect(notices.isNotEmpty()) {
        if (entered || notices.isEmpty()) return@LaunchedEffect
        entered = true
        focusNotice(notices.indexOfFirst { it.id == lastOpened }.coerceAtLeast(0))
    }
    // A notice deleted from here: once it is gone, focus the one in its place.
    var deleted by remember { mutableStateOf<Pair<String, Int>?>(null) }
    LaunchedEffect(notices) {
        val (id, index) = deleted ?: return@LaunchedEffect
        if (notices.any { it.id == id }) return@LaunchedEffect
        deleted = null
        focusNotice(minOf(index, notices.lastIndex))
    }
    // Mark All Read leaves with the last unread notice: focus the newest.
    var readAllPressed by remember { mutableStateOf(false) }
    LaunchedEffect(unread) {
        if (!readAllPressed || unread > 0) return@LaunchedEffect
        readAllPressed = false
        focusNotice(0)
    }

    // From the rail's line and the top bar's to the screen's right and bottom
    // edges; the notices a gutter in from each, as chino-web's page.
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(Shell.Gutter),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item(key = "header") {
            Row(
                modifier = Modifier.fillMaxWidth(ROW_WIDTH).padding(bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "notices",
                    style = MaterialTheme.typography.headlineMedium,
                    color = ChinoFg,
                    fontSize = 34.sp,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(modifier = Modifier.weight(1f))
                if (unread > 0) {
                    ChinoButton(
                        onClick = {
                            readAllPressed = true
                            onReadAll()
                        },
                    ) {
                        Icon(Lucide.CheckCheck, contentDescription = null, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(text = "mark all read")
                    }
                }
            }
        }
        // Not asked for this person yet: nothing until the bell's answer.
        // portal-api not answering: what was listed stays, or nothing.
        if (list != null && list.available && notices.isEmpty()) {
            item(key = "empty") {
                Text(
                    text = "No notices. An addon you use can tell you something here.",
                    color = ChinoMuted,
                    fontSize = 15.sp,
                )
            }
        }
        itemsIndexed(notices, key = { _, notice -> notice.id }) { index, notice ->
            NoticeRow(
                notice = notice,
                now = now,
                opensPage = opensPage(notice),
                focusRequester = focusOf(notice.id),
                // Either is the person's next step: a Mark All Read that did
                // not go through moves focus no more.
                onOpen = {
                    readAllPressed = false
                    lastOpened = notice.id
                    onOpen(notice)
                },
                onDelete = {
                    readAllPressed = false
                    deleted = notice.id to index
                    onDelete(notice)
                },
            )
        }
    }
}

/**
 * One notice: a focusable card — an accent mark while unread, whom it is
 * from and when, its title and body as plain text, and "Open" when it is
 * about a title, else "open page" where it opens a page of its addon's
 * ([opensPage]) — with its Delete to the right. OK opens it; an OK held
 * opens it once.
 */
@Composable
private fun NoticeRow(
    notice: Notice,
    now: Long,
    opensPage: Boolean,
    focusRequester: FocusRequester,
    onOpen: () -> Unit,
    onDelete: () -> Unit,
) {
    val unread = notice.isUnread
    val title = plainText(notice.title, lines = false)
    val body = plainText(notice.body, lines = true)
    val age = ageText(notice.createdAt, now)
    // The notice is a row in the focus style; its Delete beside it a button.
    val focus = rememberItemFocus()
    val focused = focus.focused
    Row(
        modifier = Modifier.fillMaxWidth(ROW_WIDTH),
        verticalAlignment = Alignment.CenterVertically,
        // Room for the row's growth beside its Delete, and for the Delete's
        // grown ring.
        horizontalArrangement = Arrangement.spacedBy(ChinoFocus.ControlGap),
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .focusRequester(focusRequester)
                .focusStyle(focus, FocusKind.Row, surface = ChinoSurface)
                .focusable()
                .onKeyEvent { e ->
                    val ok = e.nativeKeyEvent.keyCode == android.view.KeyEvent.KEYCODE_DPAD_CENTER ||
                        e.nativeKeyEvent.keyCode == android.view.KeyEvent.KEYCODE_ENTER
                    // A held OK's repeats open nothing more: a page opened
                    // twice would be two steps back.
                    if (ok && e.type == KeyEventType.KeyDown && e.nativeKeyEvent.repeatCount == 0) {
                        onOpen(); true
                    } else ok && e.type == KeyEventType.KeyDown
                }
                .clickable(onClick = onOpen)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (unread) {
                    Box(modifier = Modifier.size(8.dp).background(ChinoAccent))
                }
                val meta = ChinoFocus.text(ChinoMuted, focused)
                Text(
                    text = plainText(fromText(notice), lines = false),
                    color = meta,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (age.isNotEmpty()) {
                    Text(text = "·", color = meta, fontSize = 13.sp)
                    Text(text = age, color = meta, fontSize = 13.sp, maxLines = 1)
                }
                // Where it leads: its title first, else its page.
                val leads = when {
                    noticeItemId(notice) != null -> "Open"
                    opensPage -> OPEN_PAGE
                    else -> null
                }
                if (leads != null) {
                    Spacer(modifier = Modifier.weight(1f))
                    Text(text = leads, color = ChinoAccent, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                }
            }
            Text(
                text = title,
                color = if (unread) ChinoFg else ChinoFocus.title(ChinoText, focused),
                fontSize = 17.sp,
                fontWeight = if (unread) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (body.isNotEmpty()) {
                Text(text = body, color = if (unread) ChinoText else ChinoFocus.text(ChinoMuted, focused), fontSize = 14.sp)
            }
        }
        TvIconCell(icon = Lucide.Trash2, contentDescription = "Delete notice: $title", onClick = onDelete)
    }
}
