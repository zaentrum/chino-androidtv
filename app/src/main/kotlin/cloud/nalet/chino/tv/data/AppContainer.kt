package cloud.nalet.chino.tv.data

import android.content.Context
import cloud.nalet.chino.tv.BuildConfig
import cloud.nalet.chino.tv.data.addons.ContributionsHttp
import cloud.nalet.chino.tv.data.addons.ContributionsParts
import cloud.nalet.chino.tv.data.addons.ContributionsStore
import cloud.nalet.chino.tv.data.addons.KeptList
import cloud.nalet.chino.tv.data.addons.KeptLists
import cloud.nalet.chino.tv.data.addons.ListAnswer
import cloud.nalet.chino.tv.data.addons.ListSubject
import cloud.nalet.chino.tv.data.api.AccountBearers
import cloud.nalet.chino.tv.data.api.ChinoApi
import cloud.nalet.chino.tv.data.api.RetrofitFactory
import cloud.nalet.chino.tv.data.api.readableRetryAfter
import cloud.nalet.chino.tv.data.auth.AccountStore
import cloud.nalet.chino.tv.data.auth.DeletedAccounts
import cloud.nalet.chino.tv.data.auth.OidcDeviceClient
import cloud.nalet.chino.tv.data.auth.Removal
import cloud.nalet.chino.tv.data.auth.SignInLapses
import cloud.nalet.chino.tv.data.auth.StreamTokenManager
import cloud.nalet.chino.tv.data.auth.TokenManager
import cloud.nalet.chino.tv.data.auth.TokenStore
import cloud.nalet.chino.tv.ui.person.acceptLanguage
import cloud.nalet.chino.tv.ui.person.deviceLanguageTags
import cloud.nalet.chino.tv.ui.player.deviceLanguage
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

/**
 * Hand-rolled DI container. We don't pull in Hilt/Koin for a project this small —
 * a single object graph built in [ChinoTvApp.onCreate] is easier to reason about
 * than annotations + generated code, and survives configuration changes because
 * the Application instance does.
 */
class AppContainer internal constructor(
    context: Context,
    /** The accounts signed in on this TV, where a test brings its own; null
     *  for the app's, kept encrypted ([AccountStore]). */
    private val accounts: AccountStore?,
) {
    constructor(context: Context) : this(context, accounts = null)

    private val appCtx = context.applicationContext

    /** Application-lifetime CoroutineScope for fire-and-forget POSTs that
     *  must outlive a ViewModel's onCleared — terminal progress/watched
     *  saves when the user backs out of the player race against the player
     *  VM's viewModelScope cancellation, dropping the request before OkHttp
     *  sees it. SupervisorJob so one failure doesn't poison the scope. */
    val appScope: kotlinx.coroutines.CoroutineScope =
        kotlinx.coroutines.CoroutineScope(
            kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO,
        )

    /** The player's progress saves on their way: the title page, back from
     *  the player, reads the position once they are answered. */
    val progressSaves = ProgressSaves()

    /** The app's one player at a time: the player, a trailer and Zap build
     *  theirs through it, so none is built while another still holds the
     *  TV's decoders. */
    val onePlayer = cloud.nalet.chino.tv.ui.player.OnePlayer()

    // Legacy single-account store, kept only so AccountStore can migrate
    // any in-place v0 tokens on first launch. Once the migration runs,
    // nothing reads from this any more — all auth state lives in
    // AccountStore.
    //
    // Lazy because TokenStore's constructor instantiates a MasterKey + opens
    // EncryptedSharedPreferences — both round-trip through AndroidKeyStore,
    // which on AOSP x86 emulators can take 5-10 s and triggers an ANR if it
    // runs on the main thread. Lazy + first-access-from-IO (see
    // ChinoTvNavHost's produceState) keeps Application.onCreate cheap.
    val tokenStore: TokenStore by lazy { TokenStore(appCtx) }

    val accountStore: AccountStore by lazy {
        (accounts ?: AccountStore(appCtx).also { it.migrateFromTokenStoreIfPresent(tokenStore) }).also { store ->
            // Keep telemetry's account snapshot in sync with whatever's
            // active in AccountStore. Hot-collected on a long-lived
            // application-scoped coroutine so events fired off any thread
            // see the latest id without explicit plumbing through every VM.
            // Wired here (rather than a free-standing init block) so the
            // collector is registered exactly once, the first time someone
            // touches accountStore — same lifecycle as the store itself.
            kotlinx.coroutines.CoroutineScope(
                kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default,
            ).launch {
                store.activeAccountId.collect { id ->
                    accountSeen = id
                    telemetry.setActiveAccount(id)
                }
            }
        }
    }

    /** Persisted server config (URL + OIDC issuer/client + discovered
     *  endpoints). Plain DataStore — not secret; tokens stay in AccountStore. */
    val serverConfigStore: ServerConfigStore by lazy { ServerConfigStore(appCtx) }

    /** Build-flavor defaults — the Add-Server preset + an in-memory fallback
     *  if config is somehow read before a server is connected (no API calls
     *  happen on that path, so it's purely defensive; the NavHost boot seeds
     *  existing installs and routes fresh ones to Add-Server). */
    fun buildDefaultServerConfig() = ServerConfig(
        baseUrl = BuildConfig.API_BASE_URL,
        issuer = BuildConfig.OIDC_ISSUER,
        clientId = BuildConfig.OIDC_CLIENT_ID,
    )

    /**
     * The server this client is pointed at, resolved once off the main thread
     * from the persisted config; falls back to the build-flavor default in
     * memory (not persisted) when nothing is stored yet.
     */
    val serverConfig: ServerConfig by lazy {
        (serverConfigStore.currentBlocking() ?: buildDefaultServerConfig()).also { configSeen = it }
    }

    val oidcDeviceClient: OidcDeviceClient by lazy {
        val sc = serverConfig
        if (sc.deviceAuthEndpoint != null && sc.tokenEndpoint != null && sc.userinfoEndpoint != null) {
            OidcDeviceClient(
                deviceAuthEndpoint = sc.deviceAuthEndpoint,
                tokenEndpoint = sc.tokenEndpoint,
                userinfoEndpoint = sc.userinfoEndpoint,
                clientId = sc.clientId,
            )
        } else {
            // No discovered metadata yet → fall back to the Keycloak path layout.
            OidcDeviceClient(issuer = sc.issuer, clientId = sc.clientId)
        }
    }

    /** An account's sign-in that no longer holds, after the silent refresh:
     *  the NavHost goes to sign-in for it. */
    val signInLapses = SignInLapses()

    val tokenManager: TokenManager by lazy {
        TokenManager(accountStore, oidcDeviceClient, onLapsed = signInLapses::lapsed)
    }

    /** Accounts chino-api answered deleted: each signed out on this TV
     *  ([signOutDeleted]), and said once, for the toast. */
    val deletedAccounts: DeletedAccounts by lazy { DeletedAccounts(appScope, ::signOutDeleted) }

    private val retrofit by lazy {
        RetrofitFactory.create(
            baseUrl = serverConfig.baseUrl,
            tokenProvider = tokenManager::validAccessTokenBlocking,
            forceRefresh = tokenManager::forceRefreshBlocking,
            onRefusedAfterRefresh = tokenManager::refusedBearer,
            // A request made under an account (a press, the player's saves)
            // goes out with that account's bearer; one chino-api answers
            // deleted signs that account out.
            accounts = object : AccountBearers by tokenManager {
                override fun deleted(accountId: String) = deletedAccounts.deleted(accountId)
            },
            // A request that carries no account, answered deleted: the
            // account whose bearer it went out with is signed out. None
            // where no account holds that bearer any more.
            onAccountDeleted = { bearer ->
                accountStore.snapshotBlocking().accounts.firstOrNull { it.accessToken == bearer }
                    ?.let { deletedAccounts.deleted(it.id) }
            },
        )
    }

    val chinoApi: ChinoApi by lazy { retrofit.create(ChinoApi::class.java) }

    /**
     * One stream token, the active account's, for every poster/backdrop/play URL.
     * It outlives the sign-in's silent renewals, so <img src> and <video src> URLs
     * don't churn while the account stays active: the same URL stays valid for 6 h,
     * then [StreamTokenManager] mints anew. Another account chosen on who's
     * watching gets a token of its own on the next URL built.
     */
    val streamTokenManager: StreamTokenManager by lazy {
        StreamTokenManager(chinoApi) { accountStore.activeChoiceBlocking() }
    }

    private val userFlagsLazy = lazy {
        UserFlagsRepository(chinoApi, activeChanges = accountStore::activeChangesNow) { accountStore.activeChoiceBlocking() }.also { followActiveAccount }
    }

    /** Shared watchlist + likes cache across DetailScreen and any future surfaces:
     *  the active account's, and nobody else's. */
    val userFlags: UserFlagsRepository by userFlagsLazy

    /** Each account's Separate movies and shows as last known on this TV. */
    private val lastKnownChoices: LastKnownChoices by lazy {
        LastKnownOnDevice(appCtx.getSharedPreferences("account_settings", Context.MODE_PRIVATE))
    }

    private val accountSettingsLazy = lazy {
        AccountSettings(
            chinoApi,
            // A save runs where the player's saves do: leaving settings
            // doesn't take it with it.
            scope = appScope,
            activeChanges = accountStore::activeChangesNow,
            activeChoice = { accountStore.activeChoiceBlocking() },
            lastKnown = lastKnownChoices,
        ).also { followActiveAccount }
    }

    /** The settings the active account keeps on the server - Separate movies
     *  and shows - and nobody else's. */
    val accountSettings: AccountSettings by accountSettingsLazy

    /** [accountId] has left this TV - removed on who's watching, deleted, or
     *  cleared by Change server: what the TV keeps of its settings goes with
     *  it. Builds no API client where nothing has asked for one yet.
     *  [deleted]: the account itself is gone, not only signed out here. */
    fun forgetAccount(accountId: String, deleted: Boolean = false) {
        keptPlayback.forget(accountId, keeping = serverFeatures.playbackSettingsNow.value, deleted = deleted)
        if (playbackSettingsLazy.isInitialized()) playbackSettings.forget(accountId, deleted)
        if (accountSettingsLazy.isInitialized()) accountSettings.forget(accountId)
        else lastKnownChoices.forget(accountId)
        // The reports kept for it.
        appScope.launch { runCatching { pendingReports.forget(accountId) } }
        // Its list of what the addons add, held and kept; where nothing
        // holds it in this process, the copy kept on this TV.
        appScope.launch {
            try {
                if (contributionsLazy.isInitialized()) {
                    contributions.forget(accountId)
                } else if (serverConfigStore.contributionsBlocking()?.accountId == accountId) {
                    serverConfigStore.saveContributions(null)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Unit
            }
        }
    }

    /** [accountId], which the server has deleted, signed out on this TV as
     *  delete account signs one out: its tokens leave the account store and
     *  what the TV keeps of its settings goes; where it was the active
     *  account, nobody is active after it - its screens, up until the app
     *  starts over, send nothing more as another account - and the stream
     *  token, lists, likes and notices held for it go too. False where it
     *  was not signed in here (any more). */
    private suspend fun signOutDeleted(accountId: String): Boolean = takeOff(accountId, deleted = true)

    /** **sign out** on the account page (change 16.C13): [accountId] leaves
     *  this TV as remove account takes one off it, and nobody is active
     *  after it, so the app opens who's watching where other accounts are
     *  signed in and sign in where none is (section 16.5.5). On the app's
     *  own scope: the page it was pressed on goes while it runs. */
    fun signOut(accountId: String): kotlinx.coroutines.Job = appScope.launch { takeOff(accountId, deleted = false) }

    private suspend fun takeOff(accountId: String, deleted: Boolean): Boolean {
        val removal = accountStore.remove(accountId, nextActive = false)
        if (removal == Removal.NOT_HERE) return false
        forgetAccount(accountId, deleted = deleted)
        if (removal == Removal.ACTIVE) {
            streamTokenManager.clear()
            if (userFlagsLazy.isInitialized()) userFlags.clear()
            notices.clear()
        }
        return true
    }

    /**
     * Another account chosen, added or removed: what was kept or started for
     * the one before goes at once, before any screen of the new one asks - its
     * lists and likes, the settings it keeps, and the Zap warm with its
     * downloads. Started by the first of them, so nothing reads the account
     * store before something needs it; each compares the account it holds
     * with the active one, so the first value, the account active then,
     * changes nothing.
     */
    private val followActiveAccount: kotlinx.coroutines.Job by lazy {
        appScope.launch {
            accountStore.activeAccountId.distinctUntilChanged().collect { id ->
                zapWarm.activeIs(id)
                if (userFlagsLazy.isInitialized()) userFlags.activeIs(id)
                if (accountSettingsLazy.isInitialized()) accountSettings.activeIs(id)
                if (contributionsLazy.isInitialized()) {
                    try {
                        contributions.accountChanged()
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Unit
                    }
                }
            }
        }
    }

    /** The server's subtitle languages, asked once a session: the subtitle
     *  menu lists them first. Built by the player, once signed in. */
    val subtitleLanguages: SubtitleLanguages by lazy {
        SubtitleLanguages { chinoApi.subtitleLanguages().languages }
    }

    /** What the server offers that the app shows only where it does - bug
     *  reports, lists by kind, dated viewings - asked once a session; whether
     *  it fills lists by kind known from the start, from what it said before,
     *  kept on this TV with the server. */
    val serverFeatures: ServerFeatures by lazy {
        ServerFeatures(
            kept = serverConfigStore.watchlistKindsBlocking(baseUrl),
            keep = { serverConfigStore.saveWatchlistKinds(baseUrl, it) },
            keptHomeRows = serverConfigStore.homeRowsBlocking(baseUrl),
            keepHomeRows = { serverConfigStore.saveHomeRows(baseUrl, it) },
            keptPlayback = serverConfigStore.playbackSettingsBlocking(baseUrl),
            keepPlayback = { serverConfigStore.savePlaybackSettings(baseUrl, it) },
            probeViewings = { chinoApi.askForViewingMonths() },
        ) { chinoApi.serverConfig().features }
    }

    /** Whether every list is drawn by kind for the active account: the server
     *  fills lists by kind and the account's Separate movies and shows is on.
     *  Off where either can't be said (section 8.8.1). */
    val listsByKind: ListsByKind by lazy { ListsByKind(serverFeatures, accountSettings) }

    /** The app started, with a server and somebody signed in: what the
     *  server said before of lists by kind and the active account's choice
     *  as last known on this TV are held now, asking nothing, so that
     *  settings and the watchlist know both from their first frame after any
     *  start - one restored straight into settings too. Off the main thread:
     *  both read what this TV keeps. */
    suspend fun holdListsByKind() {
        // Built here, off the main thread: it reads what this TV kept.
        serverFeatures.watchlistKindsNow()
        serverFeatures.homeRowsNow()
        accountSettings.holdActive()
    }

    /** Home opened: the server's features and the active account's choice
     *  are asked now, beside the Zap warm, so that settings and the
     *  watchlist have both at their first frame. Fire-and-forget; a failure
     *  leaves them to ask again as they open. */
    fun warmListsByKind() {
        refreshPlaybackSettings()
        appScope.launch {
            runCatching { listsByKind.ask(fresh = false) }
        }
    }

    /** Sends the actions addons put in a UI slot: a POST with the bearer that
     *  follows no redirect (see [SlotActions]). Built on first use, by the
     *  Search screen — which only exists once an account is signed in. */
    val slotActions: SlotActions by lazy {
        SlotActions(
            RetrofitFactory.actionClient(
                tokenProvider = tokenManager::validAccessTokenBlocking,
                forceRefresh = tokenManager::forceRefreshBlocking,
                // An action goes out with the bearer of the account it was
                // pressed under.
                accounts = tokenManager,
            ),
        )
    }

    /** portal-api's contribution routes on this server's origin: each call
     *  with the bearer of the account it is asked for, and the device's
     *  languages; no redirect followed (see [ContributionsHttp]). */
    val contributionsHttp: ContributionsHttp by lazy {
        ContributionsHttp(baseUrl, accounts = tokenManager) { acceptLanguage(deviceLanguageTags()) }
    }

    private val contributionsLazy = lazy {
        val server = baseUrl
        ContributionsStore(
            object : ContributionsParts {
                override fun offered(): Boolean? = runCatching { serverFeatures.extensionsNow() }.getOrNull()

                override suspend fun learnOffered() {
                    serverFeatures.extensions()
                }

                override fun subject(): ListSubject? =
                    runCatching { accountStore.snapshotBlocking().activeAccount?.id }.getOrNull()?.let { ListSubject(server, it) }

                override suspend fun fetch(account: String, tag: String?): ListAnswer = contributionsHttp.list(account, tag)

                override val kept: KeptLists = object : KeptLists {
                    override fun read(): KeptList? =
                        serverConfigStore.contributionsBlocking()?.let { KeptList(it.baseUrl, it.accountId, it.tag, it.body) }

                    override suspend fun keep(copy: KeptList) =
                        serverConfigStore.saveContributions(KeptContributions(copy.server, copy.account, copy.tag, copy.body))

                    override suspend fun drop(subject: ListSubject) {
                        if (read()?.subject == subject) serverConfigStore.saveContributions(null)
                    }

                    override suspend fun dropAllBut(subject: ListSubject?) {
                        val kept = read() ?: return
                        if (kept.subject != subject) serverConfigStore.saveContributions(null)
                    }
                }
            },
        ).also { followActiveAccount }
    }

    /**
     * What the server's addons add, for the account active (19.8): the list
     * of this server and that account, kept on this TV with them and dropped
     * when either changes; nothing while the server can't be reached. Asked
     * by [cloud.nalet.chino.tv.ui.addons.ContributionsReading], off the main
     * thread: it reads what this TV keeps.
     */
    val contributions: ContributionsStore by contributionsLazy

    /** The signed-in person's notices — what addons told them — for the bell
     *  in every top bar and the Notices screen. Like [telemetry] it gets the
     *  API only [onceConnected], and only the bell, on screens that exist once
     *  signed in, asks it for notices: building it (the NavHost hands it to
     *  the bell at the first frame, a fresh install included) builds no API
     *  client. */
    val notices: NoticesRepository by lazy {
        NoticesRepository(
            api = { onceConnected(serverConfigStore::current) { chinoApi } },
            activeAccount = { accountStore.snapshotBlocking().activeAccount?.id },
        )
    }

    /** This TV's own playback settings: what applies on a server that keeps
     *  none of them with the account. */
    val settings: SettingsStore by lazy { SettingsStore(appCtx) }

    /** What the TV keeps of the playback settings, by account. */
    private val keptPlayback: KeptPlayback by lazy {
        KeptPlayback(appCtx.getSharedPreferences("playback_settings", Context.MODE_PRIVATE))
    }

    private val playbackSettingsLazy = lazy {
        PlaybackSettings(
            api = chinoApi,
            kept = keptPlayback,
            device = settings.kept,
            scope = appScope,
            offered = { serverFeatures.playbackSettings() },
            askAgain = { serverFeatures.askPlaybackSettingsAgain() },
            offeredNow = serverFeatures.playbackSettingsNow,
            accounts = {
                val now = accountStore.snapshotBlocking()
                now.accounts.map { it.id } to now.activeAccount?.id
            },
            activeAccounts = accountStore.activeAccountId,
            serverSubtitles = { subtitleLanguages.get() },
            tvLanguage = { deviceLanguage(appCtx.resources.configuration.locales[0]) },
        ).also { playback ->
            // Signed in, or another account chosen: its playback settings
            // are read, and what waits for it is sent. Not for the one
            // active as this is built: at a start that may be behind who's
            // watching.
            appScope.launch {
                accountStore.activeAccountId.distinctUntilChanged().drop(1).collect { playback.refresh() }
            }
        }
    }

    /** Audio, subtitles, auto-skip intros, auto-play next and the countdown,
     *  kept with the account where the server keeps them (change 16.C34). */
    val playbackSettings: PlaybackSettings by playbackSettingsLazy

    /** Reads the active account's playback settings again: after a start,
     *  back in front, home opened. Off the main thread, fire-and-forget. */
    fun refreshPlaybackSettings() {
        appScope.launch { runCatching { playbackSettings.refresh() } }
    }

    /** The app started: who is on the TV is noted for the choice made before
     *  (section 16.4.9), and the server's word as last heard is held, so the
     *  first play and settings go by the account's values. Blocking. */
    fun holdPlaybackSettings() {
        serverFeatures.playbackSettingsNow
        playbackSettings.noteAtStart()
    }

    /** Process-wide telemetry funnel — auto-attaches device/app/session/network context.
     *  It reaches chinoApi only once a server is connected. Before Add-Server
     *  the API client cannot be built (no address), and touching it would
     *  also pin the empty serverConfig for the rest of the process; the
     *  accountStore collector above touches telemetry at the very first boot. */
    val telemetry: cloud.nalet.chino.tv.data.telemetry.Telemetry by lazy {
        cloud.nalet.chino.tv.data.telemetry.Telemetry(appCtx) {
            onceConnected(serverConfigStore::current) { chinoApi }
        }
    }

    /** Crash-report queue at filesDir/bug_reports — written SYNCHRONOUSLY by
     *  ChinoTvApp's uncaught-exception handler while the process dies, drained
     *  by [bugReporter]'s flushPending on the next signed-in launch (the
     *  LIBRARY route fires it). Cheap to build (just a File wrapper), so the
     *  crash handler touching this lazy never wakes the heavy graph. */
    val pendingReports: cloud.nalet.chino.tv.feedback.FilePendingReportStore by lazy {
        cloud.nalet.chino.tv.feedback.FilePendingReportStore(
            java.io.File(appCtx.filesDir, "bug_reports"),
            // Asked by a dying process: what is in memory, nothing built.
            hosts = { listOfNotNull(configSeen?.baseUrl, configSeen?.issuer).mapNotNull { android.net.Uri.parse(it).host } },
            crashOwner = { cloud.nalet.chino.tv.feedback.ReportOwner(configSeen?.baseUrl, accountSeen) },
        )
    }

    /** The server and the account last read, for [pendingReports]. */
    @Volatile private var configSeen: ServerConfig? = null
    @Volatile private var accountSeen: String? = null

    /** One funnel for bug reports — POST /v1/feedback. Auto reports (crash /
     *  player) are fire-and-forget + silent, the Settings category picker
     *  goes through reportManual. Stamps the same static device/app context
     *  Telemetry puts on events. */
    val bugReporter: cloud.nalet.chino.tv.feedback.BugReporter by lazy {
        cloud.nalet.chino.tv.feedback.BugReporter(
            api = chinoApi,
            staticContext = cloud.nalet.chino.tv.feedback.deviceStaticContext(),
            pendingStore = pendingReports,
            owner = {
                cloud.nalet.chino.tv.feedback.ReportOwner(serverConfig.baseUrl, accountStore.snapshotBlocking().activeAccount?.id)
            },
        )
    }

    val baseUrl: String by lazy { serverConfig.baseUrl.trimEnd('/') }

    /** The caps a play sends, as the TV's audio output is routed now
     *  ([CodecCaps.play]). Reads the route: not on the main thread. */
    fun playCaps(): PlayCaps = CodecCaps.play(appCtx)

    /**
     * Dedicated OkHttp client for ExoPlayer's data source. Sharing a Call.Factory
     * (rather than DefaultHttpDataSource's per-request HttpURLConnection) means:
     *  - Connection pool reused across master.m3u8 + each .m4s segment fetch
     *    (TLS handshakes amortized; matters on TV where the first segment used
     *    to take 200-400ms just to set up the connection)
     *  - The OkHttp logging interceptor surfaces every segment URL + response
     *    code in logcat, so chino-stream 404s are immediately visible during
     *    debug instead of hidden behind ExoPlayer's internal HttpDataSource
     *  - No OIDC Authorization header needed — chino-stream URLs already carry
     *    the `?stream=<token>` token in the query string
     *
     * Read timeout is LONG (120s): cold ffmpeg invocations take >20s, AND under
     * read contention on the server's network storage a single packaged /seg-N.m4s can stall far
     * past 45s (metadata GETATTR stalls were measured at ~18-38s and worse) —
     * the old 45s timeout ABORTED those fetches (SocketTimeoutException), so the
     * buffer could never fill and playback rebuffered. With a long timeout the
     * slow segment still completes and the big LoadControl buffer rides it out.
     */
    val streamHttpClient: okhttp3.OkHttpClient by lazy {
        okhttp3.OkHttpClient.Builder()
            .connectTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(120, java.util.concurrent.TimeUnit.SECONDS)
            .readableRetryAfter()
            .addInterceptor(RetrofitFactory.playLogging())
            .build()
    }

    /** The app's installation id, kept in the files no backup takes. */
    private val installationId = cloud.nalet.chino.tv.data.play.InstallationId { appCtx.noBackupFilesDir }

    /** The play sessions of the players and of Zap. */
    val playSessions: cloud.nalet.chino.tv.data.play.PlaySessions by lazy {
        cloud.nalet.chino.tv.data.play.PlaySessions(
            api = chinoApi,
            scope = appScope,
            device = {
                cloud.nalet.chino.tv.data.play.PlayDevice(installationId.value(), cloud.nalet.chino.tv.data.play.tvName(appCtx), "tv")
            },
            client = "chino-androidtv ${BuildConfig.VERSION_NAME}",
            server = { baseUrl },
            kept = cloud.nalet.chino.tv.data.play.KeptSessionServerOnDevice(appCtx),
            now = android.os.SystemClock::elapsedRealtime,
            devices = { serverFeatures.devicesNow.value },
        )
    }

    /** Whether the TV's app can be seen and used just now. */
    val front = cloud.nalet.chino.tv.data.devices.TvFront {
        (appCtx.getSystemService(Context.POWER_SERVICE) as android.os.PowerManager).isInteractive
    }

    /** The players on the screen that do what another device asks, and the
     *  starts of titles from them. */
    val askedPlayers = cloud.nalet.chino.tv.data.devices.AskedPlayers(
        now = android.os.SystemClock::elapsedRealtime,
        mayStart = ::mayStart,
        look = { wish -> whyNotToStart(wish) },
        handedOver = { remoteDevices.handedOver(it) },
    )

    /** How the players opened for a start were opened. */
    val startOpenings = cloud.nalet.chino.tv.ui.navigation.StartOpenings()

    /** Whether a title may be started here now for [account]: the server does
     *  that, the app is in front and asks nothing, and the account is the
     *  one signed in. */
    private fun mayStart(account: String): Boolean =
        serverFeatures.deviceMovesNow() &&
            front.canStart() &&
            !cloud.nalet.chino.tv.data.devices.AskingDialogs.up &&
            accountStore.snapshotBlocking().activeAccount?.id == account

    /** Why the account can't have what is to be started; null where it can. */
    private suspend fun whyNotToStart(wish: cloud.nalet.chino.tv.data.devices.StartWish): String? = try {
        val item = chinoApi.getItem(wish.itemId)
        if (wish.extraId == null || item.extras.any { it.id == wish.extraId }) null else "title_not_found"
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        if ((e as? retrofit2.HttpException)?.code() in listOf(400, 404)) "title_not_found" else "not_now"
    }

    /** Whether the app is in front: its connection stands only then. A player
     *  left behind is paused, so nothing plays while it isn't. */
    private val inFront = kotlinx.coroutines.flow.MutableStateFlow(false)

    /** The main thread's scope of [remoteDevices]. */
    private val mainScope by lazy {
        kotlinx.coroutines.CoroutineScope(
            kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main.immediate,
        )
    }

    /** This TV as the remote of the person's other devices: what the frame's
     *  button and the full controls show and ask. Building it asks nothing. */
    internal val remoteDevices: cloud.nalet.chino.tv.data.devices.RemoteDevices by lazy {
        cloud.nalet.chino.tv.data.devices.RemoteDevices(
            scope = mainScope,
            now = android.os.SystemClock::elapsedRealtime,
            asker = { account, ref, by, ask -> deviceAsks().ask(account, ref, by, ask) },
            moving = { serverFeatures.deviceMovesNow() },
            starter = { account, ref, by, wish -> deviceAsks().start(account, ref, by, wish) },
            // A title moved to this TV on it: null where the person ended it.
            here = { wish ->
                val account = accountStore.snapshotBlocking().activeAccount?.id
                if (account == null) cloud.nalet.chino.tv.data.devices.AskAnswer.NOT_NOW else askedPlayers.startHere(wish, account)
            },
        )
    }

    private fun deviceAsks() =
        cloud.nalet.chino.tv.data.devices.HttpDeviceAsker(retrofit.callFactory() as okhttp3.OkHttpClient, baseUrl)

    /** The app's activity is closed for good. On the main thread. */
    fun appIsClosing() {
        remoteDevices.closing()
    }

    /** The app's one connection to the person's other devices, started the
     *  first time the app is in front and kept by [appScope] from then on. It
     *  builds nothing until an account is signed in, and nothing waits for
     *  it. */
    private val devices: kotlinx.coroutines.Job by lazy {
        // Another account: nothing of the one before stays on the screen.
        // The account store is read off the main thread.
        appScope.launch {
            accountStore.activeAccountId.collect { id -> mainScope.launch { remoteDevices.account(id) } }
        }
        appScope.launch {
            cloud.nalet.chino.tv.data.devices.Devices(
                inFront = inFront,
                account = { accountStore.activeAccountId },
                shown = { settings.shownOnDevices },
                offered = { serverFeatures.devices() },
                keep = ::keepDeviceConnection,
            ).run()
        }
    }

    /** The app's activity started, or stopped. On the main thread. */
    fun appIsInFront(front: Boolean) {
        inFront.value = front
        if (front) {
            devices
            remoteDevices.inFront()
        } else {
            askedPlayers.putAway()
            remoteDevices.putAway()
        }
    }

    private suspend fun keepDeviceConnection(account: String, shown: Boolean) {
        suspend fun expiresAt() =
            accountStore.snapshotBlocking().accounts.firstOrNull { it.id == account }?.expiresAtEpochMillis
        // Before the first word of this connection, so that none is dropped.
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main.immediate) { remoteDevices.account(account) }
        cloud.nalet.chino.tv.data.devices.DeviceConnection(
            transport = cloud.nalet.chino.tv.data.devices.HttpDeviceTransport(
                client = retrofit.callFactory() as okhttp3.OkHttpClient,
                baseUrl = baseUrl,
                account = account,
                now = android.os.SystemClock::elapsedRealtime,
                scope = appScope,
            ),
            players = askedPlayers,
            heard = remoteDevices.heardFor(account),
            account = account,
            outlives = appScope,
            now = android.os.SystemClock::elapsedRealtime,
            main = kotlinx.coroutines.Dispatchers.Main.immediate,
            awaitNewBearer = {
                cloud.nalet.chino.tv.data.devices.awaitNewBearer(
                    expiresAt = ::expiresAt,
                    // Renews it: it is about to run out.
                    renew = { tokenManager.tokenOf(account) },
                    wallClock = System::currentTimeMillis,
                )
            },
        ).run(
            cloud.nalet.chino.tv.data.devices.ConnectDevice(
                device = cloud.nalet.chino.tv.data.play.PlayDevice(
                    installationId.value(), cloud.nalet.chino.tv.data.play.tvName(appCtx), "tv",
                ),
                client = "chino-androidtv ${BuildConfig.VERSION_NAME}",
                shown = shown,
                can = cloud.nalet.chino.tv.data.devices.deviceCan(moves = serverFeatures.deviceMovesNow()),
            ),
        )
    }

    /**
     * Process-wide Zap segment prefetcher. Warms the shared on-disk [ZapCache]
     * for upcoming Zap cards (and the first upcoming card at app start) so
     * swiping to the next card / opening Zap begins instantly. Shares the
     * stream OkHttp client (connection pool reuse) and the same cache the
     * ZapScreen player reads from. Lazy so it only materialises when Zap (or
     * the app-start warm) first touches it.
     */
    private val zapPrefetcherLazy = lazy { cloud.nalet.chino.tv.ui.zap.ZapPrefetcher(appCtx, streamHttpClient) }
    val zapPrefetcher: cloud.nalet.chino.tv.ui.zap.ZapPrefetcher by zapPrefetcherLazy

    /**
     * Eagerly materialise the shared Zap [SimpleCache][cloud.nalet.chino.tv.ui.zap.ZapCache]
     * OFF the main thread at app init. [ZapCache.get] lazily opens the SimpleCache
     * (StandaloneDatabaseProvider + on-disk index scan) on its FIRST caller's
     * thread; without this that first caller is the ZapScreen LaunchedEffect on
     * the MAIN thread, so the disk I/O can ANR. Building it here on [appScope]
     * (Dispatchers.IO) means the main-thread player path always hits an
     * already-constructed cache. Fire-and-forget; idempotent (ZapCache is a
     * process-wide singleton, double-checked). Safe to call once per process.
     */
    fun warmZapCacheOffMainThread() {
        appScope.launch {
            runCatching { cloud.nalet.chino.tv.ui.zap.ZapCache.get(appCtx) }
        }
    }

    /**
     * The app-start Zap warm, once per account. Another account active stops
     * it, the prefetcher's downloads included; that also forgets which titles
     * were warmed, so the next account's first card is warmed even where it is
     * the same title.
     */
    private val zapWarm = AccountWarm(
        scope = appScope,
        activeAccount = { accountStore.snapshotBlocking().activeAccount?.id },
        stopHandedOn = { if (zapPrefetcherLazy.isInitialized()) zapPrefetcher.cancelAll() },
    )

    /**
     * APP-START warm: when home first loads, kick a lightweight prefetch of just
     * the FIRST upcoming Zap card so opening Zap is instant. Builds a minimal Zap
     * feed off the IO scope and warms the DETERMINISTIC card[0] — the top-ranked
     * packaged candidate at the fixed [DETERMINISTIC_FIRST_CARD_RATIO] seek. The
     * Zap screen's ViewModel computes the SAME card[0] from the same candidate
     * source + the same shared stream token, so the bytes warmed here are exactly
     * the master → variant → init → seek-window the screen plays first (no miss
     * from an independent random first card). Fire-and-forget and failure-
     * tolerant — a cold home must never block on this. Once per account: the
     * card is handed to the prefetcher only while the account it was read for
     * is still the active one. Left out where the server keeps play sessions
     * ([cloud.nalet.chino.tv.data.play.PlaySessions.serverKeepsSessions]).
     */
    fun warmFirstZapCard() {
        followActiveAccount
        zapWarm.start { handOver ->
            // A server that keeps play sessions is asked for no stream ahead
            // of one: a Zap visit opens its own.
            if (playSessions.serverKeepsSessions()) return@start
            val token = streamTokenManager.valid()
            if (token.isEmpty()) return@start
            val feed = cloud.nalet.chino.tv.ui.zap.ZapFeed(api = chinoApi)
            feed.load()
            // DETERMINISTIC card[0]: top-ranked packaged candidate (not the
            // shuffled/epsilon-sampled queue head) at the fixed seek ratio —
            // identical to the Zap screen's first card.
            val first = feed.topCandidate() ?: return@start
            val seekSec = cloud.nalet.chino.tv.ui.zap.deterministicFirstCardSeekSec(first.durationMs)
            val caps = CodecCaps.zapQuery
            val masterUrl = buildString {
                append("$baseUrl/v1/items/${first.id}/play/master.m3u8?stream=$token")
                if (caps.isNotEmpty()) append("&caps=$caps")
                append("&q=medium")
            }
            handOver {
                zapPrefetcher.prefetch(
                    listOf(
                        cloud.nalet.chino.tv.ui.zap.ZapPrefetchTarget(
                            itemId = first.id,
                            masterUrl = masterUrl,
                            seekSec = seekSec,
                        ),
                    ),
                )
            }
        }
    }
}
