package cloud.nalet.chino.tv.data

import android.content.SharedPreferences
import cloud.nalet.chino.tv.data.api.AccountSettingsChange
import cloud.nalet.chino.tv.data.api.AccountSettingsResponse
import cloud.nalet.chino.tv.data.api.ChinoApi
import cloud.nalet.chino.tv.data.api.LoadFailure
import cloud.nalet.chino.tv.data.api.RequestAccount
import cloud.nalet.chino.tv.data.api.loadFailureOf
import cloud.nalet.chino.tv.ui.player.languageMatch
import cloud.nalet.chino.tv.ui.player.languageTag
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import retrofit2.HttpException
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * The five settings an account keeps since change 16.C34, each in the form
 * the server takes it (section 16.4.9): [audio] "original" or a language
 * tag, [subtitles] "off" or a language tag, [countdown] 1 to 15. Null where
 * nothing was chosen - or, of a change, where the field is not part of it.
 */
@Serializable
data class PlaybackChoices(
    val audio: String? = null,
    val subtitles: String? = null,
    val skipIntro: Boolean? = null,
    val playNext: Boolean? = null,
    val countdown: Int? = null,
) {
    /** These, and [other]'s where nothing is chosen here. */
    fun or(other: PlaybackChoices) = PlaybackChoices(
        audio ?: other.audio,
        subtitles ?: other.subtitles,
        skipIntro ?: other.skipIntro,
        playNext ?: other.playNext,
        countdown ?: other.countdown,
    )

    /** Those of these that [other] has nothing chosen for. */
    fun whereNone(other: PlaybackChoices) = PlaybackChoices(
        audio.takeIf { other.audio == null },
        subtitles.takeIf { other.subtitles == null },
        skipIntro.takeIf { other.skipIntro == null },
        playNext.takeIf { other.playNext == null },
        countdown.takeIf { other.countdown == null },
    )

    /** The first field chosen here, alone; null where none is. */
    fun first(): PlaybackField? = PlaybackField.entries.firstOrNull { value(it) != null }

    fun value(field: PlaybackField): Any? = when (field) {
        PlaybackField.Audio -> audio
        PlaybackField.Subtitles -> subtitles
        PlaybackField.SkipIntro -> skipIntro
        PlaybackField.PlayNext -> playNext
        PlaybackField.Countdown -> countdown
    }

    fun only(field: PlaybackField) = PlaybackChoices(
        audio.takeIf { field == PlaybackField.Audio },
        subtitles.takeIf { field == PlaybackField.Subtitles },
        skipIntro.takeIf { field == PlaybackField.SkipIntro },
        playNext.takeIf { field == PlaybackField.PlayNext },
        countdown.takeIf { field == PlaybackField.Countdown },
    )

    fun without(field: PlaybackField) = PlaybackChoices(
        audio.takeUnless { field == PlaybackField.Audio },
        subtitles.takeUnless { field == PlaybackField.Subtitles },
        skipIntro.takeUnless { field == PlaybackField.SkipIntro },
        playNext.takeUnless { field == PlaybackField.PlayNext },
        countdown.takeUnless { field == PlaybackField.Countdown },
    )

    /** The PATCH that sets what is chosen here: a field left null is not sent. */
    fun toChange() = AccountSettingsChange(
        audioLanguage = audio,
        subtitleLanguage = subtitles,
        autoSkipIntro = skipIntro,
        autoPlayNext = playNext,
        countdownSeconds = countdown,
    )
}

/** One of the five settings, under the name the server takes it by. */
enum class PlaybackField(val wire: String) {
    Audio("audio_language"),
    Subtitles("subtitle_language"),
    SkipIntro("auto_skip_intro"),
    PlayNext("auto_play_next"),
    Countdown("countdown_seconds"),
}

internal fun AccountSettingsResponse.playbackChoices() =
    PlaybackChoices(audioLanguage, subtitleLanguage, autoSkipIntro, autoPlayNext, countdownSeconds)

/** What the server calls the original audio, and what this app does. */
private const val ORIGINAL = "original"
private const val APP_ORIGINAL = "orig"
private const val OFF = "off"

/** [code], an audio setting as this app keeps it, as it is sent: "orig" is
 *  "original", a language its shortest tag; null where it names none. */
fun sentAudio(code: String): String? =
    if (code.equals(APP_ORIGINAL, ignoreCase = true)) ORIGINAL else sentLanguage(code)

/** [code], a subtitle setting, as it is sent: "off", or the language's
 *  shortest tag; null where it names none. */
fun sentSubtitles(code: String): String? =
    if (code.equals(OFF, ignoreCase = true)) OFF else sentLanguage(code)

private fun sentLanguage(code: String): String? =
    languageTag(code).takeIf { it.isNotEmpty() && it.length <= 35 }

/** The first subtitle setting on a server that keeps the settings (change
 *  16.C18): [tv]'s language where the server names it, else off - also where
 *  its list is empty or could not be read: never a guess. */
fun firstSubtitles(tv: String, serverLanguages: List<String>): String = when {
    tv.isEmpty() -> OFF
    serverLanguages.any { languageMatch(tv, languageTag(it)) != null } -> tv
    else -> OFF
}

/**
 * What the TV keeps of the five settings, by account (section 16.4.9): the
 * values last known from the server, the changes still waiting to be sent,
 * and which accounts may yet take over the choice made on this TV before.
 * Accounts are kept under a digest of their id.
 */
class KeptPlayback(private val prefs: SharedPreferences) {
    private val json = Json { ignoreUnknownKeys = true }

    private fun digest(accountId: String): String = MessageDigest.getInstance("SHA-256")
        .digest(accountId.toByteArray()).joinToString("") { "%02x".format(it) }

    private fun read(key: String): PlaybackChoices = prefs.getString(key, null)
        ?.let { runCatching { json.decodeFromString(PlaybackChoices.serializer(), it) }.getOrNull() }
        ?: PlaybackChoices()

    private fun write(key: String, choices: PlaybackChoices) {
        prefs.edit().putString(key, json.encodeToString(PlaybackChoices.serializer(), choices)).apply()
    }

    fun known(accountId: String): PlaybackChoices = read("known." + digest(accountId))
    fun keepKnown(accountId: String, choices: PlaybackChoices) = write("known." + digest(accountId), choices)
    fun waiting(accountId: String): PlaybackChoices = read("waiting." + digest(accountId))
    fun keepWaiting(accountId: String, choices: PlaybackChoices) = write("waiting." + digest(accountId), choices)

    /** The fields of the earlier choice that are settled for [accountId]:
     *  sent, or replaced by a change the person made since. */
    fun settled(accountId: String): Set<PlaybackField> =
        prefs.getStringSet("settled." + digest(accountId), null).orEmpty()
            .mapNotNull { name -> PlaybackField.entries.firstOrNull { it.wire == name } }.toSet()

    fun settle(accountId: String, fields: Collection<PlaybackField>) {
        val all = settled(accountId) + fields
        prefs.edit().putStringSet("settled." + digest(accountId), all.map { it.wire }.toSet()).apply()
    }

    /** Accounts whose claim on the earlier choice has ended. */
    private fun done(): Set<String> = prefs.getStringSet(DONE, null).orEmpty()

    /** Whether it is still open who may take over the TV's earlier choice. */
    fun toNote(): Boolean = prefs.getStringSet(TAKE_OVER, null)?.contains(FIRST) != false

    /**
     * The accounts on the TV, [active] among them, heard of while the server
     * keeps the settings: the first time, they are the ones that may take over
     * the TV's earlier choice; where there is none then, the first to sign in
     * is. True where this decided something.
     */
    fun noteAccounts(ids: List<String>, active: String?): Boolean {
        val now = prefs.getStringSet(TAKE_OVER, null)
        val open = ids.map(::digest) - done()
        val next = when {
            now == null -> if (open.isEmpty()) setOf(FIRST) else open.toSet()
            FIRST in now && open.isNotEmpty() ->
                setOf(active?.let(::digest)?.takeIf { it in open } ?: open.first())
            else -> return false
        }
        prefs.edit().putStringSet(TAKE_OVER, next).apply()
        return true
    }

    fun mayTakeOver(accountId: String): Boolean =
        prefs.getStringSet(TAKE_OVER, null)?.contains(digest(accountId)) == true

    /** [accountId] has taken over, or never will. */
    fun tookOver(accountId: String) {
        val edit = prefs.edit().putStringSet(DONE, done() + digest(accountId))
        prefs.getStringSet(TAKE_OVER, null)?.let { edit.putStringSet(TAKE_OVER, it - digest(accountId)) }
        edit.apply()
    }

    /** An account has taken the earlier choice over: the server kept a value
     *  of it, or the account was read and left with nothing to be sent. */
    fun markTaken() {
        prefs.edit().putBoolean(TAKEN, true).apply()
    }

    /**
     * [accountId] has left the TV: its values go. Its claim on the earlier
     * choice ends, and no other account's. While no account has taken the
     * choice over, a sign-out from a server that doesn't keep the settings
     * ([keeping] false, not [deleted]) uses nothing up: who may take over is
     * open again, for the accounts signed in when a server next keeps them.
     */
    fun forget(accountId: String, keeping: Boolean, deleted: Boolean) {
        val edit = prefs.edit()
        if (keeping || deleted) tookOver(accountId)
        else if (mayTakeOver(accountId)) {
            if (prefs.getBoolean(TAKEN, false)) {
                val others = prefs.getStringSet(TAKE_OVER, null).orEmpty() - digest(accountId)
                edit.putStringSet(TAKE_OVER, others)
            } else edit.remove(TAKE_OVER)
        }
        edit.remove("known." + digest(accountId)).remove("waiting." + digest(accountId))
            .remove("settled." + digest(accountId)).apply()
    }

    private companion object {
        const val TAKE_OVER = "take_over"
        const val DONE = "take_over_done"
        const val TAKEN = "take_over_taken"
        const val FIRST = "first-to-sign-in"
    }
}

/** What became of one field sent. */
private sealed interface Sent {
    /** Kept: what the server answers it keeps now. */
    data class Kept(val values: PlaybackChoices) : Sent

    /** 400 `<field>_invalid`: this value is refused. */
    data class Refused(val why: LoadFailure) : Sent

    /** This server does not keep the settings: it was rolled back. */
    data object NotKept : Sent

    /** No answer, or a failure that says neither: another time. */
    data object Unsent : Sent
}

/** A 4xx that says nothing about whether the route is there: sign-in, a
 *  timeout, a busy server. */
private val PASSING = setOf(401, 408, 429)

/** The `error` of a refusal's body; null where it has none. */
private fun errorCode(e: HttpException): String? = runCatching {
    Json.parseToJsonElement(e.response()?.errorBody()?.string().orEmpty())
        .jsonObject["error"]?.jsonPrimitive?.content
}.getOrNull()

/** A change the server refused: the field's setting went back. */
data class RefusedChange(val field: PlaybackField, val failure: LoadFailure)

/**
 * Audio, subtitles, auto-skip intros, auto-play next and the countdown, kept
 * with the account (change 16.C34, section 16.4.9), on a server that says
 * features.playback_settings; on any other they are the TV's own, as [device]
 * holds them.
 *
 * An account's value is the change still waiting to be sent, else what the
 * server last answered, else - for an account that may still take it over -
 * the choice made on this TV before, else the first value. That earlier
 * choice is no change of the person's: it is sent only right after a read
 * that has none of its field, and after a failure it is read again first.
 *
 * A server that answers without the five settings, or refuses one as anything
 * but `<field>_invalid`, was rolled back: nothing is dropped or overwritten,
 * and it is asked again whether it keeps them. Nothing waits for
 * the server: a change applies at once and is sent after, and every request
 * carries the account it is of ([RequestAccount]), so two accounts never mix.
 */
class PlaybackSettings(
    private val api: ChinoApi,
    private val kept: KeptPlayback,
    /** The TV's own settings, and which of them were chosen
     *  ([SettingsStore.kept]). */
    private val device: Flow<DeviceSettings>,
    /** Where requests run: the app's, so a screen left doesn't stop them. */
    private val scope: CoroutineScope,
    /** Whether the server keeps the settings, asked where need be. */
    private val offered: suspend () -> Boolean,
    /** Asks the server anew whether it keeps them: it answered as one that
     *  doesn't. */
    private val askAgain: suspend () -> Unit = {},
    /** The same as far as is known, and as it changes. */
    private val offeredNow: StateFlow<Boolean>,
    /** The accounts on the TV and the active one; blocking. */
    private val accounts: () -> Pair<List<String>, String?>,
    /** The active account, as it changes. */
    private val activeAccounts: Flow<String?>,
    private val serverSubtitles: suspend () -> List<String>,
    /** The TV's language, as a tag; "" for none. */
    private val tvLanguage: () -> String,
) {
    /** Held by every change of what is kept, never across a request. */
    private val lock = Any()

    /** One account's requests in turn. */
    private val turns = ConcurrentHashMap<String, Mutex>()
    private val asks = AtomicLong()
    private val forgottenAt = ConcurrentHashMap<String, Long>()

    /** Counts what is kept anew. */
    private val changed = MutableStateFlow(0L)
    private val subtitleLanguages = MutableStateFlow<List<String>>(emptyList())

    private val _refused = MutableStateFlow<Map<String, RefusedChange>>(emptyMap())

    /** By account, the change the server refused last, until that account
     *  changes a setting again. */
    val refused: StateFlow<Map<String, RefusedChange>> = _refused.asStateFlow()

    /** What applies for [accountId], as it changes. */
    fun of(accountId: String?): Flow<AppSettings> = combine(
        device, offeredNow, changed, subtitleLanguages,
    ) { own, offers, _, languages -> resolve(accountId, own, offers, languages) }
        .distinctUntilChanged()
        .flowOn(Dispatchers.IO)

    /** The active account and what applies for it: another account chosen
     *  brings its own at once. */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val active: Flow<Pair<String?, AppSettings>>
        get() = activeAccounts.distinctUntilChanged()
            .flatMapLatest { id -> of(id).map { id to it } }

    /** What applies for [accountId] now, asking the server nothing: what a
     *  play goes by. [languages] are the server's subtitle languages. */
    suspend fun now(accountId: String?, languages: List<String>): AppSettings {
        val own = device.first()
        return withContext(Dispatchers.IO) { resolve(accountId, own, offeredNow.value, languages) }
    }

    private fun resolve(
        accountId: String?,
        own: DeviceSettings,
        offers: Boolean,
        languages: List<String>,
    ): AppSettings {
        // Nobody's: the TV's own, so that a press shows.
        if (accountId == null) return own.settings
        // A server that stopped keeping them: a change still waiting for it
        // stays on screen.
        if (!offers) return own.settings.with(synchronized(lock) { kept.waiting(accountId) })
        val values = synchronized(lock) {
            kept.waiting(accountId).or(kept.known(accountId)).or(earlier(accountId, own.chosen))
        }
        // The first values, under what is chosen. Auto-skip credits stays the
        // TV's (change 16.C4): no server field.
        return AppSettings(
            autoSkipIntro = true,
            autoSkipCredits = own.settings.autoSkipCredits,
            autoPlayNext = true,
            countdownSec = 3,
            preferredSubLang = firstSubtitles(tvLanguage(), languages),
            preferredAudioLang = APP_ORIGINAL,
        ).with(values)
    }

    /** These, with what [values] chooses, as this app keeps it. */
    private fun AppSettings.with(values: PlaybackChoices) = copy(
        autoSkipIntro = values.skipIntro ?: autoSkipIntro,
        autoPlayNext = values.playNext ?: autoPlayNext,
        countdownSec = values.countdown?.coerceIn(1, 15) ?: countdownSec,
        preferredSubLang = values.subtitles?.let { sentSubtitles(it) } ?: preferredSubLang,
        preferredAudioLang = values.audio
            ?.let { if (it == ORIGINAL) APP_ORIGINAL else languageTag(it).ifEmpty { it } }
            ?: preferredAudioLang,
    )

    /** What [accountId] may still take over of [chosen], the choice made on
     *  this TV before. */
    private fun earlier(accountId: String, chosen: PlaybackChoices): PlaybackChoices =
        if (!kept.mayTakeOver(accountId)) PlaybackChoices()
        else kept.settled(accountId).fold(chosen) { left, field -> left.without(field) }

    /**
     * [change], made on the screen of [accountId]: kept for that account and
     * sent, where the server keeps the settings. False where it doesn't, or
     * nobody is signed in: the change is then the TV's own.
     */
    fun change(accountId: String?, change: PlaybackChoices): Boolean {
        // Signed out meanwhile: the press is the TV's.
        if (accountId == null || accountId !in accounts().first) return false
        if (!offeredNow.value) {
            synchronized(lock) {
                // A change still waiting for this account: the newer press is
                // the one to send, and the one shown.
                val waiting = kept.waiting(accountId)
                val replaced = PlaybackField.entries
                    .filter { waiting.value(it) == null }
                    .fold(change) { left, field -> left.without(field) }
                if (replaced != PlaybackChoices()) {
                    kept.keepWaiting(accountId, replaced.or(waiting))
                    changed.update { it + 1 }
                }
            }
            return false
        }
        synchronized(lock) {
            kept.keepWaiting(accountId, change.or(kept.waiting(accountId)))
            // Newer than what was chosen on this TV before.
            if (kept.mayTakeOver(accountId)) {
                kept.settle(accountId, PlaybackField.entries.filter { change.value(it) != null })
            }
            _refused.update { it - accountId }
            changed.update { it + 1 }
        }
        sync(accountId)
        return true
    }

    /** Reads the active account's settings again, after sending what waits
     *  for it. */
    fun refresh(): Job = scope.launch {
        val (_, active) = withContext(Dispatchers.IO) { accounts() }
        if (offered()) note()
        if (active == null) return@launch
        launch { subtitleLanguages.value = runCatching { serverSubtitles() }.getOrDefault(emptyList()) }
        sync(active).join()
    }

    /** The app started: who is on the TV is noted, at once where the server
     *  is known to keep the settings, else once it says so. Blocking. */
    fun noteAtStart() {
        if (offeredNow.value) note() else scope.launch { if (offered()) note() }
    }

    /** [KeptPlayback.noteAccounts], where it is still open who may take over. */
    private fun note() {
        if (!synchronized(lock) { kept.toNote() }) return
        val (ids, active) = accounts()
        synchronized(lock) { if (kept.noteAccounts(ids, active)) changed.update { it + 1 } }
    }

    private fun sync(accountId: String): Job = scope.launch {
        turns.getOrPut(accountId) { Mutex() }.withLock {
            if (!offered()) return@withLock
            note()
            // What waits goes before the server's answer is taken up.
            if (!send(accountId)) return@withLock
            val ask = asks.incrementAndGet()
            val answer = try {
                api.accountSettings(RequestAccount(accountId))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (meansNotKept(e)) askAgain()
                return@withLock
            }
            // Without the five: what was last known stays.
            if (!answer.keepsPlayback) {
                askAgain()
                return@withLock
            }
            synchronized(lock) {
                if (forgotten(accountId, ask)) return@withLock
                kept.keepKnown(accountId, answer.playbackChoices())
                changed.update { it + 1 }
            }
            if (takeOver(accountId)) send(accountId)
        }
    }

    /** Sends what waits for [accountId], a field a request, until nothing
     *  does or the server doesn't answer. False where the server does not
     *  keep the settings. */
    private suspend fun send(accountId: String): Boolean {
        while (true) {
            val waiting = synchronized(lock) { kept.waiting(accountId) }
            val field = waiting.first() ?: return true
            val sent = waiting.only(field)
            val ask = asks.incrementAndGet()
            val outcome = patch(accountId, field, sent)
            if (outcome == Sent.Unsent) return true
            if (outcome == Sent.NotKept) {
                askAgain()
                return false
            }
            synchronized(lock) {
                if (forgotten(accountId, ask)) return false
                if (outcome is Sent.Kept) kept.keepKnown(accountId, outcome.values)
                val now = kept.waiting(accountId)
                // A later change of the field stays waiting.
                if (now.value(field) == sent.value(field)) {
                    kept.keepWaiting(accountId, now.without(field))
                    // Refused: dropped, and said.
                    if (outcome is Sent.Refused) {
                        _refused.update { it + (accountId to RefusedChange(field, outcome.why)) }
                    }
                }
                changed.update { it + 1 }
            }
        }
    }

    /**
     * The choice made on this TV before, for what the account was just read
     * to have none of, a field a request. It is not kept as a change waiting:
     * a request that fails ends it until the account has been read again. A
     * value refused is left out, without a word: nobody pressed anything.
     * False where it did not get to the end.
     */
    private suspend fun takeOver(accountId: String): Boolean {
        val chosen = device.first().chosen
        while (true) {
            var field: PlaybackField? = null
            var offer = PlaybackChoices()
            synchronized(lock) {
                if (!kept.mayTakeOver(accountId)) return true
                offer = earlier(accountId, chosen).whereNone(kept.known(accountId))
                field = offer.first()
                if (field == null) {
                    kept.markTaken()
                    kept.tookOver(accountId)
                    changed.update { it + 1 }
                }
            }
            val next = field ?: return true
            val ask = asks.incrementAndGet()
            val outcome = patch(accountId, next, offer.only(next))
            if (outcome == Sent.Unsent) return false
            if (outcome == Sent.NotKept) {
                askAgain()
                return false
            }
            synchronized(lock) {
                // Kept by the server, also where the account has left since.
                if (outcome is Sent.Kept) kept.markTaken()
                if (forgotten(accountId, ask)) return false
                if (outcome is Sent.Kept) kept.keepKnown(accountId, outcome.values)
                kept.settle(accountId, listOf(next))
                changed.update { it + 1 }
            }
        }
    }

    /** One field, [sent], with the bearer of [accountId]. */
    private suspend fun patch(accountId: String, field: PlaybackField, sent: PlaybackChoices): Sent = try {
        val answer = api.changeAccountSettings(sent.toChange(), RequestAccount(accountId))
        if (answer.keepsPlayback) Sent.Kept(answer.playbackChoices()) else Sent.NotKept
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        when {
            e is HttpException && e.code() == 400 && errorCode(e) == "${field.wire}_invalid" ->
                Sent.Refused(loadFailureOf(e))
            meansNotKept(e) -> Sent.NotKept
            else -> Sent.Unsent
        }
    }

    private fun meansNotKept(e: Exception): Boolean =
        e is HttpException && e.code() in 400..499 && e.code() !in PASSING

    private fun forgotten(accountId: String, ask: Long): Boolean = ask <= (forgottenAt[accountId] ?: 0L)

    /** [accountId] has left this TV, signed out or [deleted]: its values and
     *  what waits go. */
    fun forget(accountId: String, deleted: Boolean = false) {
        synchronized(lock) {
            forgottenAt[accountId] = asks.incrementAndGet()
            kept.forget(accountId, keeping = offeredNow.value, deleted = deleted)
            _refused.update { it - accountId }
            changed.update { it + 1 }
        }
    }
}
