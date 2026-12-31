package cloud.nalet.chino.tv.data

import cloud.nalet.chino.tv.data.api.ChinoApi
import cloud.nalet.chino.tv.data.api.ServerConfigResponse
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonPrimitive
import retrofit2.HttpException

/** The request [ServerFeatures.datedViewings] hears the server by: the months
 *  of the watch history, in a zone every server knows. */
suspend fun ChinoApi.askForViewingMonths() {
    viewingMonths("all", "UTC")
}

/**
 * What the connected server offers that the app shows only where it does
 * (GET /api/config, its features, [fetch]): bug reports, which go to the
 * people who run the server only where it is set up to take them - a row
 * that offers to send one promises a recipient - and lists by kind, which
 * the account's Separate movies and shows asks for. Asked once a session:
 * the first answer holds until the app restarts, which a change of server
 * does (but for the no of [mostWatched],
 * [historyMostWatched] and [datedViewings]). A server that does not say (older than the field) offers none; a
 * request that fails is none for now, and is asked again next time.
 *
 * Lists by kind are known from the start: [kept] is what the server said of
 * them the last time it answered, kept on this device with the server, and
 * held until it answers in this session - before it does, and where its
 * answer fails; every answer is kept again through [keep].
 */
class ServerFeatures(
    /** features.watchlist_kinds as the server said it the last time it
     *  answered, kept on this device with the server; null where it never
     *  did. */
    kept: Boolean?,
    /** Keeps features.watchlist_kinds as the server says it now. */
    private val keep: suspend (Boolean) -> Unit,
    /** features.home_rows as the server said it the last time, as [kept]. */
    keptHomeRows: Boolean? = null,
    private val keepHomeRows: suspend (Boolean) -> Unit = {},
    /** Asks the server for the months of the watch history
     *  ([askForViewingMonths]): what [datedViewings] hears it by. */
    private val probeViewings: suspend () -> Unit = { throw UnsupportedOperationException("nothing to ask") },
    /** features.playback_settings as the server said it the last time, as
     *  [kept]. */
    keptPlayback: Boolean? = null,
    private val keepPlayback: suspend (Boolean) -> Unit = {},
    private val fetch: suspend () -> ServerConfigResponse.Features,
) {
    private val mutex = Mutex()
    private val viewingsMutex = Mutex()

    @Volatile
    private var viewings: Boolean? = null

    /**
     * Whether the server keeps dated viewings (changes 16.C29 to 16.C31): the
     * watch history by month, a mark for a chosen day, another viewing of a
     * marked title, a viewing moved or deleted. /api/config says nothing of
     * it, so the route of the months is asked: an answer is yes, a 404 is no.
     * A yes holds until the app starts again; a no doesn't - the server is
     * asked again the next time, as [mostWatched] is, as it may have been
     * updated since (an app on a TV runs for days), and stands where that ask
     * fails. Before a first answer, anything else says neither: it is thrown,
     * and the next call asks again.
     */
    suspend fun datedViewings(): Boolean = if (viewings == true) true else viewingsMutex.withLock {
        if (viewings == true) return@withLock true
        try {
            answersViewings().also { viewings = it }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            viewings ?: throw e
        }
    }

    private suspend fun answersViewings(): Boolean = try {
        probeViewings()
        true
    } catch (e: HttpException) {
        if (e.code() != 404) throw e
        false
    }

    /** [datedViewings] as far as is known now, asking nothing: false until
     *  the server has answered, so that nothing is offered that could lose
     *  the date of a viewing on a server without them. */
    fun datedViewingsNow(): Boolean = viewings == true

    @Volatile
    private var features: ServerConfigResponse.Features? = null

    /** What is kept on this device of features.watchlist_kinds. */
    @Volatile
    private var keptKinds: Boolean? = kept

    private val _watchlistKindsNow = MutableStateFlow(kept ?: false)

    @Volatile
    private var keptRows: Boolean? = keptHomeRows
    private val _homeRowsNow = MutableStateFlow(keptHomeRows ?: false)

    @Volatile
    private var keptPlaybackSettings: Boolean? = keptPlayback
    private val _playbackSettingsNow = MutableStateFlow(keptPlayback ?: false)

    /** Whether the server keeps the playback settings with the account, as
     *  far as is known, and as it changes. */
    val playbackSettingsNow: StateFlow<Boolean> = _playbackSettingsNow.asStateFlow()

    /** Whether the server keeps the playback settings with the account
     *  (features.playback_settings, change 16.C33): a yes holds for the
     *  session, a no is asked again, as the server may keep them since;
     *  where the ask fails, as it said before. */
    suspend fun playbackSettings(): Boolean {
        val held = features
        val answer = when {
            held == null -> features()
            held.playbackSettings -> held
            else -> try {
                fetch()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
        } ?: return keptPlaybackSettings ?: false
        if (answer.playbackSettings && held != null) mutex.withLock { features = features?.copy(playbackSettings = true) }
        keepPlaybackSaid(answer.playbackSettings)
        return answer.playbackSettings
    }

    /** Asks anew whether the server keeps the playback settings: it answered
     *  as one that doesn't, so a yes held for the session may be out of date.
     *  Nothing changes where this ask fails too. */
    suspend fun askPlaybackSettingsAgain() {
        val answer = try {
            fetch()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return
        }
        mutex.withLock { features = features?.copy(playbackSettings = answer.playbackSettings) }
        keepPlaybackSaid(answer.playbackSettings)
    }

    private suspend fun keepPlaybackSaid(on: Boolean) {
        _playbackSettingsNow.value = on
        if (keptPlaybackSettings == on) return
        try {
            keepPlayback(on)
            keptPlaybackSettings = on
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Unit
        }
    }

    /** [homeRowsNow] as it changes. */
    val homeRowsChanges: StateFlow<Boolean> = _homeRowsNow.asStateFlow()

    /** [watchlistKindsNow] as it changes: the server's answer where it
     *  differs from what was kept. */
    val watchlistKindsChanges: StateFlow<Boolean> = _watchlistKindsNow.asStateFlow()

    private suspend fun features(): ServerConfigResponse.Features? {
        features?.let { return it }
        return mutex.withLock {
            features?.let { return@withLock it }
            val answer = try {
                fetch().also { features = it }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            answer?.let {
                _devicesNow.value = it.devices
                keepKinds(it.watchlistKinds); keepRows(it.homeRows); keepPlaybackSaid(it.playbackSettings)
            }
            answer
        }
    }

    /** [on], the server's answer, followed and kept on this device where it
     *  isn't yet. The copy is a convenience: the answer stands without it. */
    private suspend fun keepKinds(on: Boolean) {
        _watchlistKindsNow.value = on
        if (keptKinds == on) return
        try {
            keep(on)
            keptKinds = on
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Unit
        }
    }

    private suspend fun keepRows(on: Boolean) {
        _homeRowsNow.value = on
        if (keptRows == on) return
        try {
            keepHomeRows(on)
            keptRows = on
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Unit
        }
    }

    /** Whether the server keeps which rows of home are shown
     *  (features.home_rows, change 16.C28): asked where it hasn't answered in
     *  this session; where that fails, as it said before. */
    suspend fun homeRows(): Boolean = features()?.homeRows ?: keptRows ?: false

    /** [homeRows] as far as is known now, asking nothing. */
    fun homeRowsNow(): Boolean = _homeRowsNow.value

    /** Whether the server offers the sorts by how often a title was watched
     *  (features.most_watched, change 5.C23). A yes holds for the session; a
     *  no doesn't - the server is asked again the next time, as it may offer
     *  them since. Off where the ask fails. Nothing is kept of it on this
     *  device. */
    suspend fun mostWatched(): Boolean =
        yesHolds({ it.mostWatched }) { it.copy(mostWatched = true) }

    /** Whether the server ranks the watch history by how often each title was
     *  watched (features.history_most_watched, change 16.C32), held and asked
     *  again as [mostWatched] is. */
    suspend fun historyMostWatched(): Boolean =
        yesHolds({ it.historyMostWatched }) { it.copy(historyMostWatched = true) }

    /** Whether the server takes a person's word that a title is the wrong one
     *  (features.wrongTitle, change 6.C31), held and asked again as
     *  [mostWatched] is. */
    suspend fun wrongTitle(): Boolean =
        yesHolds({ it.wrongTitle }) { it.copy(wrongTitleSaid = JsonPrimitive(true)) }

    /** [wrongTitle] as far as is known now, asking nothing. */
    fun wrongTitleNow(): Boolean = features?.wrongTitle == true

    /** A feature whose yes holds for the session and whose no is asked again:
     *  [said] reads it from an answer, [keepYes] adds a later yes to the
     *  session's first answer. */
    private suspend fun yesHolds(
        said: (ServerConfigResponse.Features) -> Boolean,
        keepYes: (ServerConfigResponse.Features) -> ServerConfigResponse.Features,
    ): Boolean {
        val held = features ?: return features()?.let(said) ?: false
        if (said(held)) return true
        val on = try {
            said(fetch())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            false
        }
        // The rest of the session's first answer stays as it was.
        if (on) mutex.withLock { features = features?.let(keepYes) }
        return on
    }

    private val _devicesNow = MutableStateFlow(false)

    /** [devices] as far as is known now, and as it changes: off until the
     *  server has said so, as an older one refuses what it brings. Nothing is
     *  kept of it on this device. */
    val devicesNow: StateFlow<Boolean> = _devicesNow.asStateFlow()

    /** Whether a title is started on a device, and moved there
     *  (features.device_moves), as far as is known: as the answer [devices]
     *  holds says it. */
    fun deviceMovesNow(): Boolean = features?.let { it.devices && it.deviceMoves } == true

    /** Whether the account's devices know each other (features.devices,
     *  section 14.7), held and asked again as [mostWatched] is; null where
     *  the server couldn't be asked at all. */
    suspend fun devices(): Boolean? {
        if (features == null) return features()?.devices
        val on = yesHolds({ it.devices }) { it.copy(devices = true) }
        if (on) _devicesNow.value = true
        return on
    }

    /** Whether the server takes bug reports (features.feedback). */
    suspend fun feedback(): Boolean = features()?.feedback ?: false

    /** Whether the server keeps Separate movies and shows for an account and
     *  answers a list by kind (features.watchlist_kinds): asked where it
     *  hasn't answered in this session; where that ask fails, as it said
     *  before, kept on this device. */
    suspend fun watchlistKinds(): Boolean = features()?.watchlistKinds ?: keptKinds ?: false

    /** [watchlistKinds] as far as is known now, asking nothing: the server's
     *  answer in this session, else what it said before, kept on this
     *  device; off where it never said. */
    fun watchlistKindsNow(): Boolean = _watchlistKindsNow.value

    /** Whether the server serves what its addons add to the app
     *  (features.extensions), asking nothing: true where it said so in this
     *  session, false where it answered without it, null where it hasn't
     *  answered in this session yet - nothing is kept of it on this device. */
    fun extensionsNow(): Boolean? = features?.extensions

    /** [extensionsNow], asked where the server hasn't answered in this
     *  session; null where that ask fails. Never throws but for
     *  cancellation. */
    suspend fun extensions(): Boolean? = features()?.extensions
}
