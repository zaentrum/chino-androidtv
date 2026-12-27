package cloud.nalet.chino.tv.ui.profile

import cloud.nalet.chino.tv.ui.theme.ChinoFg
import cloud.nalet.chino.tv.ui.theme.ChinoPage
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.tv.material3.Icon
import cloud.nalet.chino.tv.ui.theme.ChinoButton
import cloud.nalet.chino.tv.ui.theme.ChinoDangerButton
import cloud.nalet.chino.tv.ui.theme.ChinoFocus
import cloud.nalet.chino.tv.ui.theme.ReturnFocus
import cloud.nalet.chino.tv.ui.theme.rememberReturnFocus
import cloud.nalet.chino.tv.ui.theme.requestSoon
import com.composables.icons.lucide.LogOut
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.Trash2
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import cloud.nalet.chino.tv.data.auth.Account
import cloud.nalet.chino.tv.ui.auth.Avatar
import cloud.nalet.chino.tv.ui.library.TvSideRail
import cloud.nalet.chino.tv.ui.library.TvTopBar
import cloud.nalet.chino.tv.ui.theme.ChinoMuted
import cloud.nalet.chino.tv.ui.theme.Shell

/**
 * The TV account page (change 16.C13, figure 16.16), reached from the row of
 * who is signed in, settings' first. Integrated into the standard app shell
 * (rail + top bar) like every other destination.
 *
 * Who is signed in (avatar, name, email from the OIDC userinfo claims kept on
 * the [Account]), then **sign out**, which has the focus when the page opens,
 * and **delete account**. The watch history is not here: it has a page of its own, opened from settings' account group
 * (change 16.C29, [cloud.nalet.chino.tv.ui.history.HistoryScreen]).
 */
@Composable
fun ProfileScreen(
    onHomeNav: () -> Unit = {},
    onMoviesNav: () -> Unit = {},
    onSeriesNav: () -> Unit = {},
    onSearch: () -> Unit = {},
    onSettings: () -> Unit = {},
    onWatchlist: () -> Unit = {},
    onZapNav: () -> Unit,
    onAccountClick: () -> Unit = {},
    noticesBell: cloud.nalet.chino.tv.ui.notices.NoticesBell? = null,
    activeAccount: Account? = null,
    onSignOut: () -> Unit = {},
    onDeleteAccount: () -> Unit = {},
) {
    // Opened, the focus is on sign out; back from delete account, on it.
    val back = rememberReturnFocus()
    LaunchedEffect(Unit) { if (!back.restore()) requestSoon(back.requester("sign-out")) }
    ChinoPage {
        Row(modifier = Modifier.fillMaxSize()) {
            TvSideRail(
                activeType = null,
                settingsActive = true,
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
                ReadyContent(
                    activeAccount = activeAccount,
                    back = back,
                    onSignOut = onSignOut,
                    onDeleteAccount = onDeleteAccount,
                )
            }
        }
    }
}

@Composable
private fun ReadyContent(
    activeAccount: Account?,
    back: ReturnFocus,
    onSignOut: () -> Unit,
    onDeleteAccount: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxSize().padding(Shell.Gutter),
        verticalArrangement = Arrangement.spacedBy(24.dp),
    ) {
        Text(
            text = "account",
            style = MaterialTheme.typography.headlineMedium,
            color = ChinoFg,
            fontSize = 34.sp,
            fontWeight = FontWeight.Bold,
        )
        // Signed out, the page goes at once: nothing of nobody is drawn.
        if (activeAccount == null) return@Column
        Identity(displayName = activeAccount.displayName, email = activeAccount.email)
        Row(
            modifier = Modifier.padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(ChinoFocus.ControlGap),
        ) {
            ChinoButton(
                onClick = onSignOut,
                modifier = Modifier.focusRequester(back.requester("sign-out")),
            ) {
                Icon(imageVector = Lucide.LogOut, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(8.dp))
                Text("sign out")
            }
            ChinoDangerButton(
                onClick = { back.opens("delete"); onDeleteAccount() },
                modifier = Modifier.focusRequester(back.requester("delete")),
            ) {
                Icon(imageVector = Lucide.Trash2, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(8.dp))
                Text("delete account")
            }
        }
    }
}

@Composable
private fun Identity(displayName: String, email: String) {
    Row(
        modifier = Modifier.padding(horizontal = 16.dp).semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Box(Modifier.clearAndSetSemantics {}) { Avatar(displayName = displayName, email = email, size = 64.dp) }
        Column {
            Text(
                text = displayName,
                color = ChinoFg,
                fontSize = 20.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (email.isNotBlank() && email != displayName) {
                Text(
                    text = email,
                    color = ChinoMuted,
                    fontSize = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
