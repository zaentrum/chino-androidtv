package cloud.nalet.chino.tv.data.play

import android.content.Context
import android.os.Build
import android.provider.Settings
import cloud.nalet.chino.tv.data.api.ChinoApi
import cloud.nalet.chino.tv.data.api.RequestAccount
import kotlinx.coroutines.CoroutineScope
import retrofit2.HttpException
import retrofit2.Response

/** Which server is known to keep play sessions, as an opening showed it. */
interface KeptSessionServer {
    fun read(): String?
    fun write(server: String?)
}

/** [KeptSessionServer] in the app's preferences. */
class KeptSessionServerOnDevice(context: Context) : KeptSessionServer {
    private val prefs by lazy { context.getSharedPreferences("play_sessions", Context.MODE_PRIVATE) }

    override fun read(): String? = prefs.getString(KEY, null)

    override fun write(server: String?) = prefs.edit().putString(KEY, server).apply()

    private companion object {
        const val KEY = "server"
    }
}

/** What this TV calls itself: the name its owner gave it, else its model. */
fun tvName(context: Context): String =
    // Settings.Global.DEVICE_NAME, by its name: it is from API 25 on.
    runCatching { Settings.Global.getString(context.contentResolver, "device_name") }.getOrNull()
        ?.takeIf { it.isNotBlank() }
        ?: Build.MODEL.orEmpty().ifBlank { "TV" }

/**
 * The app's play sessions (the specification's "A play session"): one for a
 * player with a title or one of its extras, one for a visit to Zap. Each is
 * for the account it was made under, whoever is active later.
 */
class PlaySessions(
    private val api: ChinoApi,
    /** The app's scope: a session ends also where its screen is gone. */
    private val scope: CoroutineScope,
    /** This TV, as its sessions name it. Blocking. */
    private val device: suspend () -> PlayDevice,
    /** "chino-androidtv " and the app's version. */
    private val client: String,
    /** The server connected. */
    private val server: () -> String,
    private val kept: KeptSessionServer,
    /** A clock that runs on while the TV sleeps. */
    private val now: () -> Long,
    /** Whether the server has `features.devices`, as far as is known. */
    private val devices: () -> Boolean = { false },
) {
    private val openings = PlayOpenings()

    /** The session of a player that went on to the next title, until that
     *  title's player takes it. */
    private var handed: PlaySession? = null

    /** [hidden]: the player asking is not shown; it opens as it is. [from]:
     *  the session of another device it is to take over. */
    fun play(
        itemId: String,
        extraId: String?,
        hidden: Boolean = false,
        from: String? = null,
        account: suspend () -> RequestAccount?,
    ): PlaySession = session("play", itemId, extraId, account, hidden, from)

    fun zap(itemId: String, hidden: Boolean = false, account: suspend () -> RequestAccount?): PlaySession =
        session("zap", itemId, null, account, hidden)

    /** Whether the server has kept sessions before: then nothing is asked of
     *  a play route ahead of a session. */
    fun serverKeepsSessions(): Boolean = kept.read() == server()

    @Synchronized
    fun handOn(session: PlaySession) {
        handed?.takeIf { it !== session }?.close()
        handed = session
    }

    @Synchronized
    fun takeHanded(): PlaySession? = handed.also { handed = null }

    private fun session(
        kind: String,
        itemId: String,
        extraId: String?,
        account: suspend () -> RequestAccount?,
        hidden: Boolean,
        from: String? = null,
    ) = PlaySession(
        port = AccountSessions(api, account),
        kind = kind,
        device = device,
        client = client,
        scope = scope,
        openings = openings,
        now = now,
        serverKeeps = ::keeps,
        known = ::serverKeepsSessions,
        itemId = itemId,
        extraId = extraId,
        startParked = hidden,
        // Zap is not among what the other devices show or steer (14.7): it
        // says what it always did.
        tellsMore = if (kind == "play") devices else { { false } },
        from = from,
    )

    private fun keeps(yes: Boolean) {
        if (yes) kept.write(server()) else if (serverKeepsSessions()) kept.write(null)
    }
}

/** One account's requests: each with that account's sign-in. */
private class AccountSessions(
    private val api: ChinoApi,
    private val account: suspend () -> RequestAccount?,
) : PlaySessionPort {
    /** Read once, as the session opens: its beats and its end go out as its
     *  opening did. */
    private var held: RequestAccount? = null

    private suspend fun account(): RequestAccount? = held ?: account.invoke().also { held = it }

    override suspend fun open(body: OpenPlaySession): OpenedPlaySession = api.openPlaySession(body, account())

    override suspend fun beat(id: String, body: PlayBeat) = api.beatPlaySession(id, body, account()).orThrow()

    override suspend fun end(id: String) = api.endPlaySession(id, account()).orThrow()

    override suspend fun take(old: String, session: String): TookPlaySession =
        api.takePlaySession(old, TakePlaySession(session), account())

    private fun Response<Unit>.orThrow() {
        if (!isSuccessful) throw HttpException(this)
    }
}
