package cloud.nalet.chino.tv.ui.profile

import cloud.nalet.chino.tv.ui.theme.ChinoFg
import cloud.nalet.chino.tv.ui.theme.ChinoPage
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.RectangleShape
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
import cloud.nalet.chino.tv.ui.theme.ChinoBorder
import cloud.nalet.chino.tv.ui.theme.ChinoMuted
import cloud.nalet.chino.tv.ui.theme.ChinoSurface
import cloud.nalet.chino.tv.ui.theme.Shell

/**
 * The TV account page, reached from the Settings Account section. Integrated
 * into the standard app shell (rail + top bar) like every other destination.
 *
 * Renders the active account's identity (avatar + name + email from the OIDC
 * userinfo claims persisted on the [Account]). The watch history is not here
 * any more: it has a page of its own, opened from settings' account group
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
) {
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
                ReadyContent(activeAccount = activeAccount)
            }
        }
    }
}

@Composable
private fun ReadyContent(activeAccount: Account?) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(Shell.Gutter),
    ) {
        item {
            Text(
                text = "account",
                style = MaterialTheme.typography.headlineMedium,
                color = ChinoFg,
                fontSize = 34.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(bottom = 16.dp),
            )
            IdentityCard(
                displayName = activeAccount?.displayName ?: "Account",
                email = activeAccount?.email.orEmpty(),
            )
        }
    }
}

@Composable
private fun IdentityCard(displayName: String, email: String) {
    // Web/mobile identity card: #161B22 fill, #30363D hairline, avatar +
    // name/email. Read-only on TV — account switching lives in Settings.
    Row(
        modifier = Modifier
            .fillMaxWidth(0.7f)
            .clip(RectangleShape)
            .background(ChinoSurface)
            .border(width = 1.dp, color = ChinoBorder, shape = RectangleShape)
            .padding(20.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Avatar(displayName = displayName, email = email, size = 64.dp)
        Column(modifier = Modifier.weight(1f)) {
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
