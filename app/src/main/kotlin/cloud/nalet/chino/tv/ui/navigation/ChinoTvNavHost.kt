package cloud.nalet.chino.tv.ui.navigation

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NamedNavArgument
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import cloud.nalet.chino.tv.data.AppContainer
import cloud.nalet.chino.tv.data.auth.AccountStore
import cloud.nalet.chino.tv.ui.devices.LocalRemoteFrame
import cloud.nalet.chino.tv.ui.devices.RemoteFrame
import cloud.nalet.chino.tv.ui.devices.RemoteHost
import cloud.nalet.chino.tv.ui.theme.FocusMemory
import cloud.nalet.chino.tv.ui.theme.LocalFocusMemory
import cloud.nalet.chino.tv.ui.theme.LogoMark
import cloud.nalet.chino.tv.ui.theme.ChinoBg
import cloud.nalet.chino.tv.ui.theme.LocalSignIn
import cloud.nalet.chino.tv.ui.theme.ShellScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import android.net.Uri
import cloud.nalet.chino.tv.data.addons.AddonRoute
import cloud.nalet.chino.tv.data.addons.routeValues
import cloud.nalet.chino.tv.data.addons.valuesOfRoute
import cloud.nalet.chino.tv.ui.addons.AddonPageScreen
import cloud.nalet.chino.tv.ui.addons.AddonReads
import cloud.nalet.chino.tv.ui.addons.FrameNav
import cloud.nalet.chino.tv.ui.addons.LocalAddonMore
import cloud.nalet.chino.tv.ui.addons.MoreScreen
import cloud.nalet.chino.tv.ui.addons.ContributionsReading
import cloud.nalet.chino.tv.ui.addons.LocalAddonGo
import cloud.nalet.chino.tv.ui.addons.LocalAddonReads
import cloud.nalet.chino.tv.ui.addons.containerAddonReads
import cloud.nalet.chino.tv.ui.auth.AuthViewModel
import cloud.nalet.chino.tv.ui.auth.DeviceCodeScreen
import cloud.nalet.chino.tv.ui.detail.DetailScreen
import cloud.nalet.chino.tv.ui.detail.DetailViewModel
import cloud.nalet.chino.tv.ui.library.LibraryScreen
import cloud.nalet.chino.tv.ui.library.LibraryViewModel
import cloud.nalet.chino.tv.ui.notices.NoticesBell
import cloud.nalet.chino.tv.ui.notices.NoticesScreen
import cloud.nalet.chino.tv.ui.notices.NoticesViewModel
import cloud.nalet.chino.tv.ui.person.PersonScreen
import cloud.nalet.chino.tv.ui.person.PersonViewModel
import cloud.nalet.chino.tv.ui.player.PlayMode
import cloud.nalet.chino.tv.ui.search.SearchScreen
import cloud.nalet.chino.tv.ui.search.SearchViewModel
import cloud.nalet.chino.tv.ui.settings.SettingsScreen
import cloud.nalet.chino.tv.ui.settings.SettingsViewModel
import cloud.nalet.chino.tv.ui.watchlist.WatchlistScreen
import cloud.nalet.chino.tv.ui.watchlist.WatchlistViewModel

object Routes {
    const val SERVER = "server"
    /** Settings "Change server" — prefilled Add-Server that clears accounts
     *  and restarts the process on connect to a different server. */
    const val SERVER_CHANGE = "server_change"
    const val ZAP = "zap"
    const val AUTH = "auth"
    const val PICKER = "picker"
    const val LIBRARY = "library"
    const val MOVIES = "movies"
    const val SERIES = "series"
    const val SEARCH = "search"
    const val SETTINGS = "settings"
    /** Settings → Account → Delete Account: asks, then deletes the signed-in
     *  account on the server and signs it out here. */
    const val DELETE_ACCOUNT = "delete_account"
    const val PRIVACY = "privacy"
    const val PROFILE = "profile"
    /** The watch history on a page of its own, from settings' account group. */
    const val HISTORY = "history"
    const val WATCHLIST = "watchlist"
    /** What addons told the signed-in person — reached from the bell in
     *  every top bar. */
    const val NOTICES = "notices"
    const val DETAIL = "detail/{itemId}"
    /** Person / Filmography surface — reached from the Search people row and
     *  from tappable Detail cast chips. */
    const val PERSON = "person/{personId}"
    const val PLAYER = "player/{itemId}?fromStart={fromStart}&fromBinge={fromBinge}&resume={resume}&zap={zap}"
    /** A title's trailer from this server (one of its extras) — from
     *  Detail's Trailer button. The full player plays it, in extra mode
     *  (PlayMode.Extra), and closes; no progress. */
    const val TRAILER = "trailer/{itemId}/{extraId}"
    /** **more**, at the rail's foot: an addon's pages (docs/chino, addons in
     *  the apps, 19.5.5). */
    const val MORE = "more"
    /** An addon's page: its addon, its contribution, and the values that
     *  opened a page for one thing, form-encoded ([routeValues]). */
    const val ADDON_PAGE = "addon/{addon}/{key}?with={with}"
    fun detail(itemId: String) = "detail/$itemId"
    fun addonPage(route: AddonRoute) =
        "addon/${Uri.encode(route.addon)}/${Uri.encode(route.key)}?with=${Uri.encode(routeValues(route.values))}"
    fun person(personId: String) = "person/$personId"
    fun trailer(itemId: String, extraId: String) = "trailer/$itemId/$extraId"
    /** fromStart=true forces the player to ignore any saved resume
     *  position and start at 0:00 — used by the "Play from start" CTA on
     *  Detail. fromStart=false (default) honours the user's saved progress.
     *
     *  fromBinge=true tells PlayerViewModel.prepare() to pre-skip any intro
     *  segment beginning inside the first 60 s. Set only by the auto-play-
     *  next chain (PlayerScreen's PendingSkip.PlayNext fire path) so manual
     *  next/prev/detail entry still lets the user watch the intro. */
    fun player(
        itemId: String,
        fromStart: Boolean = false,
        fromBinge: Boolean = false,
        resumeSec: Int = 0,
        fromZap: Boolean = false,
    ) = "player/$itemId?fromStart=$fromStart&fromBinge=$fromBinge&resume=$resumeSec" +
        if (fromZap) "&zap=true" else ""
}

/** The server's name, as sign in names it (3.C24): the host of its address,
 *  with its port where that isn't the default one - "media.example.com",
 *  "media.example.com:8443". */
internal fun serverName(baseUrl: String): String {
    val url = baseUrl.trim()
    val scheme = url.substringBefore("://", "").lowercase()
    val hostPort = url.substringAfter("://").substringBefore("/")
    val default = when (scheme) {
        "https" -> ":443"
        "http" -> ":80"
        else -> null
    }
    return if (default != null && hostPort.endsWith(default)) hostPort.removeSuffix(default) else hostPort
}

/**
 * Sign in's **change server** (sections 3.4.1 and 3.4.3): none where sign in
 * opened from who's watching to add an account, as BACK goes back there;
 * with an account on the device - one that must sign in again - settings'
 * change server, which removes the accounts of the server being left (3.C23);
 * with nobody signed in, connect to a server.
 */
internal fun signInChangeServer(nav: NavController, accountsOnDevice: Boolean): (() -> Unit)? = when {
    nav.previousBackStackEntry?.destination?.route == Routes.PICKER -> null
    accountsOnDevice -> { { nav.navigate(Routes.SERVER_CHANGE) } }
    else -> { { nav.navigate(Routes.SERVER) } }
}

/**
 * BACK on home's error screen: who's watching, alone on the back stack, as at
 * a start with several accounts - the account can be removed there, and another
 * one or another server chosen. Home has no other way there while it can't
 * load, as with a sign-in service that refuses the app (invalid_client), which
 * keeps the sign-in. BACK again leaves the app.
 */
internal fun homeErrorBack(nav: NavController): () -> Unit = { nav.startOverAt(Routes.PICKER, forAccount = null) }

/** The sign-in route: sign in with a code, its change server as the
 *  account store has it now - whether an account is on the TV follows the
 *  store, from [initial] on. */
@Composable
internal fun SignInRoute(
    nav: NavController,
    viewModel: AuthViewModel,
    accounts: AccountStore,
    initial: AccountStore.Snapshot,
    serverName: String,
    onAuthenticated: (accountId: String) -> Unit,
) {
    val now by accounts.snapshots.collectAsState(initial = initial)
    DeviceCodeScreen(
        viewModel = viewModel,
        onAuthenticated = onAuthenticated,
        serverName = serverName,
        onChangeServer = signInChangeServer(nav, accountsOnDevice = now.accounts.isNotEmpty()),
    )
}

/** Where a title page's play goes: the title (a series' episode) from
 *  [resumeSec], or from its beginning where that is 0 - start over, and a
 *  play with nothing to resume - never from a saved position the player
 *  would look up. */
internal fun detailPlayRoute(itemId: String, resumeSec: Int): String =
    Routes.player(itemId, fromStart = resumeSec <= 0, resumeSec = resumeSec.coerceAtLeast(0))

/**
 * Where the app starts, [snapshot] the accounts as it starts:
 *  - 0 accounts                              → AUTH (first-run sign-in)
 *  - active account exists but needs reauth  → AUTH (re-sign-in same user)
 *  - 2+ accounts (with or without active)    → PICKER ("who's watching?")
 *  - 1 account, healthy                      → LIBRARY (auto-select)
 *  - accounts left but nobody active         → PICKER: the active one was
 *    deleted (section 16.5.6), and another is not made active for it
 * Important: the 2+ branch goes ABOVE the "active != null" branch so the
 * picker always shows on launch when multiple profiles exist, even if
 * one is marked active. Matches the common pattern of TV apps + the user
 * expectation laid out when the feature was scoped.
 */
internal fun startDestination(serverConfigured: Boolean, snapshot: AccountStore.Snapshot): String = when {
    !serverConfigured -> Routes.SERVER
    snapshot.accounts.isEmpty() -> Routes.AUTH
    snapshot.activeAccount?.needsReauth() == true -> Routes.AUTH
    snapshot.accounts.size >= 2 -> Routes.PICKER
    snapshot.activeAccount != null -> Routes.LIBRARY
    else -> Routes.PICKER
}

/** Idle-reset threshold: backgrounded shorter than this resumes in place;
 *  longer (or equal) reopens at the Library root. 30 minutes. */
private const val IDLE_RESET_AFTER_MS = 30L * 60L * 1000L

/** Boot-time snapshot: the account state plus whether a server is configured
 *  (post-migration), resolved together off the main thread so the NavHost
 *  start destination is locked on the first real frame. */
private data class BootState(
    val accounts: AccountStore.Snapshot,
    val serverConfigured: Boolean,
)

@Composable
fun ChinoTvNavHost(
    container: AppContainer,
    /** Which page shows; a test hands its own in, to send the app to one. */
    navController: NavHostController = rememberNavController(),
) {
    // Boot snapshot resolved off the main thread. accountStore is `by lazy`
    // inside AppContainer, so its first access materialises both the
    // MasterKey + the EncryptedSharedPreferences — operations that round-
    // trip through AndroidKeyStore and can stall multiple seconds. Running
    // them on Dispatchers.IO keeps the main thread responsive while the
    // splash below is visible. NavHost composition itself is deferred until
    // `boot.value` is non-null so startDestination is locked at the correct
    // value on the first real frame (the cold-flow `initial = …` trick we
    // used to rely on can't help us until the snapshot exists).
    val boot by produceState<BootState?>(initialValue = null) {
        value = withContext(Dispatchers.IO) {
            val accts = container.accountStore.snapshotBlocking()
            var configured = container.serverConfigStore.current()?.isConfigured == true
            // Migrate pre-ServerConfig installs: an existing user (has accounts)
            // with no stored server is seeded from the build-flavor default so
            // they land in the library, not the Add-Server screen. Fresh installs
            // (no accounts, no server) fall through to Routes.SERVER.
            if (!configured && accts.accounts.isNotEmpty()) {
                container.serverConfigStore.save(container.buildDefaultServerConfig())
                configured = true
            }
            // Whether the server fills lists by kind and the account's choice,
            // as this TV knows them: on settings' and the watchlist's first
            // frame, wherever the start lands.
            // Who is on the TV as it starts, also with nobody active: the
            // accounts that may take over its earlier playback choice.
            if (configured) {
                try {
                    container.holdPlaybackSettings()
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Unit
                }
            }
            if (configured && accts.activeAccount != null) {
                try {
                    container.holdListsByKind()
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Unit
                }
            }
            BootState(accts, configured)
        }
    }
    val bootState = boot ?: run {
        BootSplash()
        return
    }
    val snapshot = bootState.accounts
    // Settings opened from home's manage home: at the group home, with the focus on it.
    var settingsAtHome by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    // The bell in every top bar: the person's notices, and the way to them.
    // Building it builds no API client (AppContainer.notices) — only the
    // bell, on the screens that exist once signed in, asks for notices.
    val noticesBell = remember(navController) {
        NoticesBell(container.notices) {
            navController.navigate(Routes.NOTICES) { launchSingleTop = true }
        }
    }
    val accounts by container.accountStore.accounts.collectAsState(initial = snapshot.accounts)
    val activeAccount by container.accountStore.activeAccount.collectAsState(initial = snapshot.activeAccount)
    // What the server's addons add (docs/chino, addons in the apps): the
    // list, asked while the app is in front and somebody is active, and the
    // places that show it, built off the main thread - the store reads what
    // this TV keeps.
    val accountNow by rememberUpdatedState(activeAccount?.id)
    val addonReads by produceState<AddonReads?>(initialValue = null, bootState.serverConfigured) {
        if (!bootState.serverConfigured) return@produceState
        value = withContext(Dispatchers.IO) {
            runCatching { containerAddonReads(container) { accountNow } }.getOrNull()
        }
    }
    if (addonReads != null) ContributionsReading(store = { container.contributions }, account = activeAccount?.id)

    // ── Idle reset to Home ────────────────────────────────────────────────
    // Android restores the task wherever it was, so reopening the app hours
    // later would land on the last-watched title's screen. Standard TV-app
    // behavior instead: stamp a monotonic clock when the activity leaves the
    // foreground; on ON_START, if the app sat in the background for >= 30
    // minutes, reset navigation to the LIBRARY root (back stack cleared) so
    // the session starts fresh at home — the Library's own ON_RESUME
    // continue-watching refresh then repopulates the rows. Deliberately NOT
    // clearTaskOnLaunch (that resets even on a 30-second hop away).
    // ON_START-only means a foregrounded app is never interrupted; short hops
    // (quick HOME press, assistant overlay) stay under the threshold and
    // resume exactly where the user was. elapsedRealtime, not
    // currentTimeMillis: monotonic + counts device sleep, immune to
    // NTP/wall-clock jumps overnight.
    //
    // The stamp lives in rememberSaveable, NOT a plain remember: on a long
    // idle Android usually KILLS the process and later recreates the activity
    // while restoring the nav stack from saved instance state — the most
    // common case this reset exists for. An in-memory stamp comes back null
    // there and the reset silently no-ops; saving it keeps the stamp paired
    // with the very nav state it guards (on recreation the restored stamp is
    // delivered to the observer via the synthetic catch-up ON_START). Saved
    // instance state does NOT survive a reboot, so a post-reboot
    // elapsedRealtime restarting at zero can never meet a stale stamp — no
    // false resets. A null stamp still doubles as the first-launch guard.
    //
    // Stamped on ON_PAUSE *and* ON_STOP (not ON_STOP alone): rememberSaveable
    // values are captured at onSaveInstanceState time, and on pre-API-28
    // devices that runs BEFORE/at onStop — an ON_STOP-only write could miss
    // the bundle in exactly the scenario we save it for. onPause always
    // precedes the state save, so the ON_PAUSE write guarantees the bundle
    // carries the stamp; the ON_STOP write merely refreshes it on API 28+
    // where saving happens after stop. Safe: every ON_START is preceded by a
    // fresh ON_PAUSE/ON_STOP rewrite, and a pause-only blip that resumes
    // without stopping never reaches the ON_START check at all.
    val backgroundedAtMs = androidx.compose.runtime.saveable.rememberSaveable {
        androidx.compose.runtime.mutableStateOf<Long?>(null)
    }
    val activityLifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    androidx.compose.runtime.DisposableEffect(activityLifecycleOwner, navController) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            when (event) {
                androidx.lifecycle.Lifecycle.Event.ON_PAUSE,
                androidx.lifecycle.Lifecycle.Event.ON_STOP ->
                    backgroundedAtMs.value = android.os.SystemClock.elapsedRealtime()
                androidx.lifecycle.Lifecycle.Event.ON_START -> {
                    val since = backgroundedAtMs.value
                    backgroundedAtMs.value = null
                    if (since != null &&
                        android.os.SystemClock.elapsedRealtime() - since >= IDLE_RESET_AFTER_MS
                    ) {
                        val route = navController.currentDestination?.route
                        // Never reset out of the onboarding/identity surfaces —
                        // kicking a user parked on server-setup / sign-in / the
                        // profile picker over to LIBRARY would skip required
                        // steps. Already at the Library root → nothing to do
                        // (avoids a pointless pop+recreate flash).
                        val onOnboarding = route == Routes.SERVER || route == Routes.SERVER_CHANGE ||
                            route == Routes.AUTH || route == Routes.PICKER
                        val atHomeRoot = route == Routes.LIBRARY &&
                            navController.previousBackStackEntry == null
                        if (route != null && !onOnboarding && !atHomeRoot) {
                            navController.navigate(Routes.LIBRARY) {
                                popUpTo(0) // wipe the entire back stack — fresh session
                                launchSingleTop = true
                            }
                        }
                    }
                }
                else -> Unit
            }
        }
        activityLifecycleOwner.lifecycle.addObserver(observer)
        onDispose { activityLifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Back in front: the settings may have been changed on another device.
    // Not on who's watching or sign-in, where no account's settings apply.
    if (bootState.serverConfigured) {
        OnReturnToFront {
            val at = navController.currentDestination?.route
            if (at != null && at != Routes.PICKER && at != Routes.AUTH) container.refreshPlaybackSettings()
        }
    }

    val start = startDestination(bootState.serverConfigured, snapshot)

    // A sign-in that no longer holds after the silent refresh (SignInLapses):
    // no error screen - straight to sign-in, for the account chosen. The
    // error screens' own "sign in" (LocalSignIn, where a screen could not be
    // spared) goes the same way.
    val goToSignIn: () -> Unit = { navController.startOverAt(Routes.AUTH, forAccount = null) }
    LaunchedEffect(Unit) {
        container.signInLapses.lapses.collect { goToSignIn() }
    }

    // Where an addon's card goes: a library title's page, or a page of the
    // same addon. **more**, at the rail's foot, opens the addon's pages: from
    // a page, back to it.
    val addonGo = remember(navController) { NavigationGo(navController) }
    val openMore: () -> Unit = remember(navController) {
        {
            navController.navigate(Routes.MORE) {
                popUpTo(Routes.MORE)
                launchSingleTop = true
            }
        }
    }
    // The frame of more and of a page: where the rail's and the top bar's
    // items go, as from the notices.
    val frameNav = remember(navController, noticesBell) {
        FrameNav(
            onHome = { navController.navigate(Routes.LIBRARY) { popUpTo(Routes.LIBRARY) { inclusive = true } } },
            onMovies = { navController.navigate(Routes.MOVIES) },
            onSeries = { navController.navigate(Routes.SERIES) },
            onWatchlist = { navController.navigate(Routes.WATCHLIST) { launchSingleTop = true } },
            onZap = { navController.navigate(Routes.ZAP) },
            onSettings = { navController.navigate(Routes.SETTINGS) },
            onSearch = { navController.navigate(Routes.SEARCH) },
            onAccountClick = { navController.navigate(Routes.PICKER) { popUpTo(Routes.LIBRARY) { inclusive = false } } },
            noticesBell = noticesBell,
        )
    }
    // This TV as the remote of the person's other devices: the button in the
    // top bar of every page, and the full controls over it.
    val remoteFrame = remember { RemoteFrame() }
    val focusMemory = remember { FocusMemory() }
    // Where a title another device starts is opened (DeviceStarts.kt).
    val shownReturns = remember { cloud.nalet.chino.tv.ui.theme.ShownReturns() }
    androidx.compose.runtime.DisposableEffect(navController) {
        val pages = NavStartPages(navController, container.startOpenings, shownReturns)
        container.askedPlayers.pages = pages
        onDispose { if (container.askedPlayers.pages === pages) container.askedPlayers.pages = null }
    }
    CompositionLocalProvider(
        LocalSignIn provides goToSignIn,
        LocalAddonReads provides addonReads,
        LocalAddonGo provides addonGo,
        LocalAddonMore provides openMore,
        LocalRemoteFrame provides remoteFrame,
        LocalFocusMemory provides focusMemory,
        cloud.nalet.chino.tv.ui.theme.LocalShownReturns provides shownReturns,
    ) {
        androidx.compose.foundation.layout.Box(modifier = Modifier.fillMaxSize()) {
        // Another account active - chosen, added, or the active one removed -
        // starts over, whichever screen changed it and even where that screen
        // is gone by then; and where the active account becomes unusable while
        // the user is somewhere in the navigation stack (token revoked
        // server-side, offline session idle, refresh failed), sign-in, for the
        // same user. Without the latter they'd hit a wall of API 401s and a
        // black library. Who's watching is among AccountNavHost's own routes.
        // An account the server deleted is signed out with the toast
        // "Account deleted" (DeletedAccounts). And AccountNavHost sees every
        // press of OK: it does nothing on a screen it opened (OkPress).
        AccountNavHost(
            navController,
            container.accountStore,
            snapshot,
            start,
            forgetAccount = container::forgetAccount,
            deleted = container.deletedAccounts.signedOut,
        ) {
            screen(Routes.SERVER) {
                val vm: cloud.nalet.chino.tv.ui.onboarding.ServerSetupViewModel =
                    viewModel(factory = cloud.nalet.chino.tv.ui.onboarding.ServerSetupViewModel.factory(container))
                val appCtx = androidx.compose.ui.platform.LocalContext.current.applicationContext
                cloud.nalet.chino.tv.ui.onboarding.ServerSetupScreen(
                    viewModel = vm,
                    onConnected = {
                        // The AppContainer's lazy clients (OIDC/Retrofit) were built from
                        // the previous (default) server config; save() doesn't rebuild
                        // them. Restart the process so the graph re-reads the just-saved
                        // server — the boot gate then routes to AUTH on the new server.
                        restartApp(appCtx)
                    },
                )
            }
            screen(Routes.SERVER_CHANGE) {
                val vm: cloud.nalet.chino.tv.ui.onboarding.ServerSetupViewModel =
                    viewModel(factory = cloud.nalet.chino.tv.ui.onboarding.ServerSetupViewModel.changeServerFactory(container))
                val appCtx = androidx.compose.ui.platform.LocalContext.current.applicationContext
                cloud.nalet.chino.tv.ui.onboarding.ServerSetupScreen(
                    viewModel = vm,
                    onConnected = {
                        // Same restart path as the first-run SERVER route: the lazy
                        // OIDC/Retrofit clients were built from the OLD server config,
                        // and save() (plus the account wipe the VM just did) doesn't
                        // rebuild them. Restart the process so the graph re-reads the
                        // just-saved server; the boot gate then routes to AUTH because
                        // accounts were cleared.
                        restartApp(appCtx)
                    },
                    onCancel = { navController.popBackStack() },
                )
            }
            composable(Routes.ZAP) {
                // Full-screen channel-surf — no rail / top bar (unlike every other
                // destination). BACK returns home; CENTER expands into the real
                // player at the current scene via ?resume=.
                val vm: cloud.nalet.chino.tv.ui.zap.ZapViewModel =
                    viewModel(factory = cloud.nalet.chino.tv.ui.zap.ZapViewModel.factory(container))
                cloud.nalet.chino.tv.ui.zap.ZapScreen(
                    viewModel = vm,
                    onExpand = { id, resume -> navController.navigate(Routes.player(id, resumeSec = resume, fromZap = true)) },
                    onHome = {
                        navController.navigate(Routes.LIBRARY) { popUpTo(Routes.LIBRARY) { inclusive = true } }
                    },
                )
            }
            screen(Routes.AUTH) {
                val vm: AuthViewModel = viewModel(factory = AuthViewModel.factory(container))
                SignInRoute(
                    nav = navController,
                    viewModel = vm,
                    accounts = container.accountStore,
                    initial = snapshot,
                    serverName = serverName(container.serverConfig.baseUrl),
                    onAuthenticated = { accountId -> navController.startOverAt(Routes.LIBRARY, accountId) },
                )
            }
            screen(Routes.LIBRARY) {
                val vm: LibraryViewModel = viewModel(factory = LibraryViewModel.factory(container))
                // APP-START warm: prefetch the first upcoming Zap card so opening
                // Zap is instant. Once per account (guarded inside the
                // container) and fully off the main thread — a cold home never
                // waits on it.
                LaunchedEffect(Unit) { container.warmFirstZapCard() }
                // Beside it, the server's features and the account's
                // Separate movies and shows: settings and the watchlist draw
                // them from their first frame.
                LaunchedEffect(Unit) { container.warmListsByKind() }
                // Drain crash reports a previous process wrote on its way down.
                // The library only mounts once an account is active, so the
                // bearer the submit needs is available (chino-mobile drains from
                // its signed-in shell the same way). Idempotent per process —
                // BugReporter guards internally, so re-entering home doesn't
                // re-walk the directory.
                LaunchedEffect(Unit) { container.bugReporter.flushPending() }
                LibraryScreen(
                    viewModel = vm,
                    onItemSelected = { itemId -> navController.navigate(Routes.detail(itemId)) },
                    onHeroPlay = { itemId -> navController.navigate(Routes.player(itemId)) { launchSingleTop = true } },
                    onPlayCard = { itemId, resumeSec ->
                        navController.navigate(Routes.player(itemId, resumeSec = resumeSec)) { launchSingleTop = true }
                    },
                    onSearch = { navController.navigate(Routes.SEARCH) },
                    onSettings = { navController.navigate(Routes.SETTINGS) },
                    onManageHome = {
                        settingsAtHome = true
                        navController.navigate(Routes.SETTINGS)
                    },
                    // launchSingleTop: the rail Watchlist button routes here from
                    // every screen — re-pressing it while the hub is already on
                    // top must not stack a second copy.
                    onWatchlist = { navController.navigate(Routes.WATCHLIST) { launchSingleTop = true } },
                    onAccountClick = {
                        navController.navigate(Routes.PICKER) {
                            popUpTo(Routes.LIBRARY) { inclusive = false }
                        }
                    },
                    onMoviesNav = { navController.navigate(Routes.MOVIES) },
                    onSeriesNav = { navController.navigate(Routes.SERIES) },
                    onZap = { navController.navigate(Routes.ZAP) },
                    onErrorBack = homeErrorBack(navController),
                    noticesBell = noticesBell,
                    activeAccount = activeAccount,
                )
            }
            screen(Routes.MOVIES) {
                val vm: cloud.nalet.chino.tv.ui.browse.BrowseViewModel =
                    viewModel(factory = cloud.nalet.chino.tv.ui.browse.BrowseViewModel.factory(container, "movie"), key = "browse/movie")
                cloud.nalet.chino.tv.ui.browse.BrowseScreen(
                    viewModel = vm,
                    pageTitle = "Movies",
                    type = "movie",
                    onItemSelected = { id -> navController.navigate(Routes.detail(id)) },
                    onPlay = { id -> navController.navigate(Routes.player(id)) { launchSingleTop = true } },
                    onHomeNav = { navController.navigate(Routes.LIBRARY) { popUpTo(Routes.LIBRARY) { inclusive = true } } },
                    onMoviesNav = {},
                    onSeriesNav = { navController.navigate(Routes.SERIES) { popUpTo(Routes.MOVIES) { inclusive = true } } },
                    onSearch = { navController.navigate(Routes.SEARCH) },
                    onSettings = { navController.navigate(Routes.SETTINGS) },
                    // launchSingleTop: the rail Watchlist button routes here from
                    // every screen — re-pressing it while the hub is already on
                    // top must not stack a second copy.
                    onWatchlist = { navController.navigate(Routes.WATCHLIST) { launchSingleTop = true } },
                    onZapNav = { navController.navigate(Routes.ZAP) },
                    onAccountClick = {
                        navController.navigate(Routes.PICKER) { popUpTo(Routes.LIBRARY) { inclusive = false } }
                    },
                    noticesBell = noticesBell,
                    activeAccount = activeAccount,
                )
            }
            screen(Routes.SERIES) {
                val vm: cloud.nalet.chino.tv.ui.browse.BrowseViewModel =
                    viewModel(factory = cloud.nalet.chino.tv.ui.browse.BrowseViewModel.factory(container, "series"), key = "browse/series")
                cloud.nalet.chino.tv.ui.browse.BrowseScreen(
                    viewModel = vm,
                    pageTitle = "Shows",
                    type = "series",
                    onItemSelected = { id -> navController.navigate(Routes.detail(id)) },
                    onHomeNav = { navController.navigate(Routes.LIBRARY) { popUpTo(Routes.LIBRARY) { inclusive = true } } },
                    onMoviesNav = { navController.navigate(Routes.MOVIES) { popUpTo(Routes.SERIES) { inclusive = true } } },
                    onSeriesNav = {},
                    onSearch = { navController.navigate(Routes.SEARCH) },
                    onSettings = { navController.navigate(Routes.SETTINGS) },
                    // launchSingleTop: the rail Watchlist button routes here from
                    // every screen — re-pressing it while the hub is already on
                    // top must not stack a second copy.
                    onWatchlist = { navController.navigate(Routes.WATCHLIST) { launchSingleTop = true } },
                    onZapNav = { navController.navigate(Routes.ZAP) },
                    onAccountClick = {
                        navController.navigate(Routes.PICKER) { popUpTo(Routes.LIBRARY) { inclusive = false } }
                    },
                    noticesBell = noticesBell,
                    activeAccount = activeAccount,
                )
            }
            screen(Routes.WATCHLIST) {
                val vm: WatchlistViewModel = viewModel(factory = WatchlistViewModel.factory(container))
                WatchlistScreen(
                    viewModel = vm,
                    onItemSelected = { id -> navController.navigate(Routes.detail(id)) },
                    onHomeNav = { navController.navigate(Routes.LIBRARY) { popUpTo(Routes.LIBRARY) { inclusive = true } } },
                    onMoviesNav = { navController.navigate(Routes.MOVIES) },
                    onSeriesNav = { navController.navigate(Routes.SERIES) },
                    onSearch = { navController.navigate(Routes.SEARCH) },
                    onSettings = { navController.navigate(Routes.SETTINGS) },
                    // launchSingleTop: the rail Watchlist button routes here from
                    // every screen — re-pressing it while the hub is already on
                    // top must not stack a second copy.
                    onWatchlist = { navController.navigate(Routes.WATCHLIST) { launchSingleTop = true } },
                    onZapNav = { navController.navigate(Routes.ZAP) },
                    onAccountClick = {
                        navController.navigate(Routes.PICKER) { popUpTo(Routes.LIBRARY) { inclusive = false } }
                    },
                    noticesBell = noticesBell,
                    activeAccount = activeAccount,
                )
            }
            screen(Routes.NOTICES) {
                val vm: NoticesViewModel = viewModel(factory = NoticesViewModel.factory(container))
                NoticesScreen(
                    viewModel = vm,
                    // A notice about a title opens its detail screen. launchSingleTop:
                    // a remote can deliver one OK twice.
                    onItemSelected = { id -> navController.navigate(Routes.detail(id)) { launchSingleTop = true } },
                    noticesBell = noticesBell,
                    onHomeNav = { navController.navigate(Routes.LIBRARY) { popUpTo(Routes.LIBRARY) { inclusive = true } } },
                    onMoviesNav = { navController.navigate(Routes.MOVIES) },
                    onSeriesNav = { navController.navigate(Routes.SERIES) },
                    onSearch = { navController.navigate(Routes.SEARCH) },
                    onSettings = { navController.navigate(Routes.SETTINGS) },
                    onWatchlist = { navController.navigate(Routes.WATCHLIST) { launchSingleTop = true } },
                    onZapNav = { navController.navigate(Routes.ZAP) },
                    onAccountClick = {
                        navController.navigate(Routes.PICKER) { popUpTo(Routes.LIBRARY) { inclusive = false } }
                    },
                    activeAccount = activeAccount,
                )
            }
            screen(Routes.MORE) {
                MoreScreen(
                    nav = frameNav,
                    activeAccount = activeAccount,
                    onOpen = { c -> navController.navigate(Routes.addonPage(AddonRoute(c.addon, c.key))) { launchSingleTop = true } },
                    onGone = { navController.popBackStack() },
                )
            }
            screen(
                route = Routes.ADDON_PAGE,
                arguments = listOf(
                    navArgument("addon") { type = NavType.StringType },
                    navArgument("key") { type = NavType.StringType },
                    navArgument("with") {
                        type = NavType.StringType
                        defaultValue = ""
                    },
                ),
            ) { entry ->
                val args = entry.arguments
                AddonPageScreen(
                    route = AddonRoute(
                        addon = args?.getString("addon").orEmpty(),
                        key = args?.getString("key").orEmpty(),
                        values = valuesOfRoute(args?.getString("with").orEmpty()),
                    ),
                    nav = frameNav,
                    activeAccount = activeAccount,
                    onBack = { navController.popBackStack() },
                )
            }
            screen(Routes.SETTINGS) {
                val vm: SettingsViewModel = viewModel(factory = SettingsViewModel.factory(container))
                SettingsScreen(
                    viewModel = vm,
                    focusHomeGroup = settingsAtHome,
                    onHomeGroupFocused = { settingsAtHome = false },
                    // The account page and the watch history, from the account
                    // group. launchSingleTop so re-pressing a row doesn't
                    // stack copies.
                    onProfile = { navController.navigate(Routes.PROFILE) { launchSingleTop = true } },
                    onHistory = { navController.navigate(Routes.HISTORY) { launchSingleTop = true } },
                    onChangeServer = { navController.navigate(Routes.SERVER_CHANGE) },
                    serverHost = container.serverConfig.baseUrl
                        .substringAfter("://")
                        .substringBefore("/")
                        .takeIf { it.isNotBlank() },
                    onPrivacy = { navController.navigate(Routes.PRIVACY) { launchSingleTop = true } },
                    onHomeNav = { navController.navigate(Routes.LIBRARY) { popUpTo(Routes.LIBRARY) { inclusive = true } } },
                    onMoviesNav = { navController.navigate(Routes.MOVIES) },
                    onSeriesNav = { navController.navigate(Routes.SERIES) },
                    onSearch = { navController.navigate(Routes.SEARCH) },
                    // launchSingleTop: the rail Watchlist button routes here from
                    // every screen — re-pressing it while the hub is already on
                    // top must not stack a second copy.
                    onWatchlist = { navController.navigate(Routes.WATCHLIST) { launchSingleTop = true } },
                    onZapNav = { navController.navigate(Routes.ZAP) },
                    onAccountClick = {
                        navController.navigate(Routes.PICKER) { popUpTo(Routes.LIBRARY) { inclusive = false } }
                    },
                    noticesBell = noticesBell,
                    activeAccount = activeAccount,
                )
            }
            deleteAccountScreen(navController, deletedHere = container.deletedAccounts::deletedHere) {
                viewModel(factory = cloud.nalet.chino.tv.ui.settings.DeleteAccountViewModel.factory(container))
            }
            screen(Routes.PROFILE) {
                // The account page: who is signed in. Its view model only
                // counts the screen view.
                viewModel<cloud.nalet.chino.tv.ui.profile.ProfileViewModel>(
                    factory = cloud.nalet.chino.tv.ui.profile.ProfileViewModel.factory(container),
                )
                cloud.nalet.chino.tv.ui.profile.ProfileScreen(
                    onHomeNav = { navController.navigate(Routes.LIBRARY) { popUpTo(Routes.LIBRARY) { inclusive = true } } },
                    onMoviesNav = { navController.navigate(Routes.MOVIES) },
                    onSeriesNav = { navController.navigate(Routes.SERIES) },
                    onSearch = { navController.navigate(Routes.SEARCH) },
                    onSettings = { navController.navigate(Routes.SETTINGS) { launchSingleTop = true } },
                    onWatchlist = { navController.navigate(Routes.WATCHLIST) { launchSingleTop = true } },
                    onZapNav = { navController.navigate(Routes.ZAP) },
                    onAccountClick = {
                        navController.navigate(Routes.PICKER) { popUpTo(Routes.LIBRARY) { inclusive = false } }
                    },
                    noticesBell = noticesBell,
                    activeAccount = activeAccount,
                    onSignOut = { activeAccount?.id?.let { container.signOut(it) } },
                    onDeleteAccount = { navController.navigate(Routes.DELETE_ACCOUNT) { launchSingleTop = true } },
                )
            }
            screen(Routes.PRIVACY) { cloud.nalet.chino.tv.ui.settings.PrivacyScreen() }
            screen(Routes.HISTORY) {
                val vm: cloud.nalet.chino.tv.ui.history.HistoryViewModel =
                    viewModel(factory = cloud.nalet.chino.tv.ui.history.HistoryViewModel.factory(container))
                cloud.nalet.chino.tv.ui.history.HistoryScreen(
                    viewModel = vm,
                    onItemSelected = { id -> navController.navigate(Routes.detail(id)) },
                    onHomeNav = { navController.navigate(Routes.LIBRARY) { popUpTo(Routes.LIBRARY) { inclusive = true } } },
                    onMoviesNav = { navController.navigate(Routes.MOVIES) },
                    onSeriesNav = { navController.navigate(Routes.SERIES) },
                    onSearch = { navController.navigate(Routes.SEARCH) },
                    onSettings = { navController.navigate(Routes.SETTINGS) { launchSingleTop = true } },
                    onWatchlist = { navController.navigate(Routes.WATCHLIST) { launchSingleTop = true } },
                    onZapNav = { navController.navigate(Routes.ZAP) },
                    onAccountClick = {
                        navController.navigate(Routes.PICKER) { popUpTo(Routes.LIBRARY) { inclusive = false } }
                    },
                    noticesBell = noticesBell,
                    activeAccount = activeAccount,
                )
            }
            screen(Routes.SEARCH) {
                val vm: SearchViewModel = viewModel(factory = SearchViewModel.factory(container))
                SearchScreen(
                    viewModel = vm,
                    onItemSelected = { itemId -> navController.navigate(Routes.detail(itemId)) },
                    onPersonSelected = { personId -> navController.navigate(Routes.person(personId)) },
                    onHomeNav = { navController.navigate(Routes.LIBRARY) { popUpTo(Routes.LIBRARY) { inclusive = true } } },
                    onMoviesNav = { navController.navigate(Routes.MOVIES) },
                    onSeriesNav = { navController.navigate(Routes.SERIES) },
                    onSettings = { navController.navigate(Routes.SETTINGS) },
                    // launchSingleTop: the rail Watchlist button routes here from
                    // every screen — re-pressing it while the hub is already on
                    // top must not stack a second copy.
                    onWatchlist = { navController.navigate(Routes.WATCHLIST) { launchSingleTop = true } },
                    onZapNav = { navController.navigate(Routes.ZAP) },
                    onAccountClick = {
                        navController.navigate(Routes.PICKER) { popUpTo(Routes.LIBRARY) { inclusive = false } }
                    },
                    noticesBell = noticesBell,
                    activeAccount = activeAccount,
                )
            }
            screen(
                route = Routes.DETAIL,
                arguments = listOf(navArgument("itemId") { type = NavType.StringType }),
            ) { backStackEntry ->
                val itemId = backStackEntry.arguments?.getString("itemId").orEmpty()
                val vm: DetailViewModel = viewModel(
                    factory = DetailViewModel.factory(container, itemId),
                    key = "detail/$itemId",
                )
                DetailScreen(
                    viewModel = vm,
                    onPlay = { id, resumeSec ->
                        // launchSingleTop: the Detail Play button is a tv-material3
                        // Button that fires onClick on DPAD_CENTER key-UP; the BRAVIA
                        // remote can deliver that activation twice, which without this
                        // guard pushes a SECOND player/{id} entry. The duplicate
                        // DETAIL/PLAYER pair is what makes BACK loop back into the
                        // player instead of reaching home (Stube #151).
                        navController.navigate(detailPlayRoute(id, resumeSec)) {
                            launchSingleTop = true
                        }
                    },
                    onPlayEpisode = { episodeId ->
                        navController.navigate(Routes.player(episodeId)) { launchSingleTop = true }
                    },
                    // launchSingleTop: a doubled DPAD_CENTER must not stack two.
                    onPlayTrailer = { id, extraId ->
                        navController.navigate(Routes.trailer(id, extraId)) { launchSingleTop = true }
                    },
                    onSimilarSelected = { id -> navController.navigate(Routes.detail(id)) },
                    onPersonSelected = { personId -> navController.navigate(Routes.person(personId)) },
                    onBack = { navController.popBackStack() },
                )
            }
            composable(
                route = Routes.TRAILER,
                arguments = listOf(
                    navArgument("itemId") { type = NavType.StringType },
                    navArgument("extraId") { type = NavType.StringType },
                ),
            ) { backStackEntry ->
                val itemId = backStackEntry.arguments?.getString("itemId").orEmpty()
                val extraId = backStackEntry.arguments?.getString("extraId").orEmpty()
                // The full player, in extra mode: what it asks the server for is
                // the title's detail alone (PlayMode.Extra).
                OpenedPlayerRoute(navController, backStackEntry, container.startOpenings) { opening ->
                    viewModel(
                        factory = cloud.nalet.chino.tv.ui.player.PlayerViewModel.factory(
                            container,
                            PlayMode.Extra(itemId, extraId),
                            opening?.order,
                            opening?.again,
                            opening?.paused == true,
                        ),
                        key = "trailer/$itemId/$extraId",
                    )
                }
            }
            screen(
                route = Routes.PERSON,
                arguments = listOf(navArgument("personId") { type = NavType.StringType }),
            ) { backStackEntry ->
                val personId = backStackEntry.arguments?.getString("personId").orEmpty()
                val vm: PersonViewModel = viewModel(
                    factory = PersonViewModel.factory(container, personId),
                    key = "person/$personId",
                )
                PersonScreen(
                    viewModel = vm,
                    onItemSelected = { id -> navController.navigate(Routes.detail(id)) },
                    onHomeNav = { navController.navigate(Routes.LIBRARY) { popUpTo(Routes.LIBRARY) { inclusive = true } } },
                    onMoviesNav = { navController.navigate(Routes.MOVIES) },
                    onSeriesNav = { navController.navigate(Routes.SERIES) },
                    onSearch = { navController.navigate(Routes.SEARCH) },
                    onSettings = { navController.navigate(Routes.SETTINGS) },
                    onWatchlist = { navController.navigate(Routes.WATCHLIST) { launchSingleTop = true } },
                    onZapNav = { navController.navigate(Routes.ZAP) },
                    onAccountClick = {
                        navController.navigate(Routes.PICKER) { popUpTo(Routes.LIBRARY) { inclusive = false } }
                    },
                    noticesBell = noticesBell,
                    activeAccount = activeAccount,
                    onBack = { navController.popBackStack() },
                )
            }
            composable(
                route = Routes.PLAYER,
                arguments = listOf(
                    navArgument("itemId") { type = NavType.StringType },
                    navArgument("fromStart") { type = NavType.BoolType; defaultValue = false },
                    navArgument("fromBinge") { type = NavType.BoolType; defaultValue = false },
                    navArgument("resume") { type = NavType.IntType; defaultValue = 0 },
                    navArgument("zap") { type = NavType.BoolType; defaultValue = false },
                ),
            ) { backStackEntry ->
                val itemId = backStackEntry.arguments?.getString("itemId").orEmpty()
                val fromStart = backStackEntry.arguments?.getBoolean("fromStart") ?: false
                val fromBinge = backStackEntry.arguments?.getBoolean("fromBinge") ?: false
                // Zap hands off with ?resume=<scene sec> so the full player resumes
                // at the channel-surf playhead, not the saved progress (0 for a
                // never-watched teaser). >0 wins over the server progress lookup.
                val resume = backStackEntry.arguments?.getInt("resume") ?: 0
                val fromZap = backStackEntry.arguments?.getBoolean("zap") ?: false
                OpenedPlayerRoute(navController, backStackEntry, container.startOpenings) { opening ->
                    viewModel(
                        factory = cloud.nalet.chino.tv.ui.player.PlayerViewModel.factory(
                            container,
                            PlayMode.Title(itemId, fromStart, fromBinge, resume, fromZap),
                            opening?.order,
                            opening?.again,
                            opening?.paused == true,
                        ),
                        // Include fromStart + fromBinge in the key so navigating
                        // to the SAME episode with a different entry mode (Resume
                        // → Play from start, or manual Next → auto-play-next)
                        // rebuilds the VM and re-runs prepare() with the new flags
                        // instead of reusing the cached Ready state.
                        key = "player/$itemId/fromStart=$fromStart/fromBinge=$fromBinge/resume=$resume/zap=$fromZap",
                    )
                }
            }
        }
        // Over the frame: the player, a trailer and Zap are this app's own
        // playing, and who's watching and sign-in have no account to steer
        // for.
        val page = navController.currentBackStackEntryAsState().value?.destination?.route
        RemoteOverlay(container, remoteFrame, focusMemory, activeAccount?.id, page)
        }
    }
}

/** The routes whose screens have no frame, or play something of this TV's
 *  own: the full controls close there. */
private val NO_REMOTE = setOf(Routes.PLAYER, Routes.TRAILER, Routes.ZAP, Routes.PICKER, Routes.AUTH, Routes.SERVER, Routes.SERVER_CHANGE)

@Composable
private fun RemoteOverlay(
    container: AppContainer,
    frame: RemoteFrame,
    memory: FocusMemory,
    account: String?,
    page: String?,
) {
    if (page == null) return
    RemoteHost(container, frame, memory, account, page, covered = page in NO_REMOTE)
}

/**
 * A destination of the shell: its screen edge to edge on the canvas, as
 * chino-web's ([ShellScreen]), the one place the shell lays it out. The
 * player, a trailer and Zap are pictures to the screen's edges and put
 * their own controls inside the TV's safe area.
 */
private fun NavGraphBuilder.screen(
    route: String,
    arguments: List<NamedNavArgument> = emptyList(),
    content: @Composable (NavBackStackEntry) -> Unit,
) = composable(route = route, arguments = arguments) { entry -> ShellScreen { content(entry) } }

/**
 * Delete Account, from the account page, with [model]'s view model. Deleted and
 * signed out: back to the start, the back stack gone with the account — who's
 * watching when others are signed in on this TV, else sign-in — with the toast
 * "Account deleted" ([deletedHere]), as for an account the server deleted.
 */
internal fun NavGraphBuilder.deleteAccountScreen(
    nav: NavHostController,
    deletedHere: (accountId: String) -> Unit,
    model: @Composable () -> cloud.nalet.chino.tv.ui.settings.DeleteAccountViewModel,
) = screen(Routes.DELETE_ACCOUNT) {
    val vm = model()
    cloud.nalet.chino.tv.ui.settings.DeleteAccountScreen(
        viewModel = vm,
        onCancel = { nav.popBackStack() },
        onSignedOut = { othersRemain ->
            vm.account?.id?.let(deletedHere)
            nav.startOverAt(if (othersRemain) Routes.PICKER else Routes.AUTH, forAccount = null)
        },
    )
}

/** Brand-coloured cold-launch splash. Shows for the duration of the
 *  AccountStore EncryptedSharedPreferences open + decrypt — typically
 *  <300 ms on real Bravia hardware, 1-3 s on AOSP x86 emulators where
 *  AndroidKeyStore is software-emulated. The same `>c` logo we render in
 *  the LibraryScreen top bar, centered on the dark canvas, so the
 *  transition into the library feels like the logo "finds its place"
 *  rather than the screen flashing through a blank intermediate state. */
@Composable
private fun BootSplash() {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(ChinoBg),
        contentAlignment = Alignment.Center,
    ) {
        LogoMark(sizeDp = 64)
    }
}
