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

enum class PlaybackField { Audio, Subtitles, SkipIntro, PlayNext, Countdown }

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
 *  16.C18): [tv]'s language where the server offers it - it names it, or it
 *  names none and every language is offered - else off. */
fun firstSubtitles(tv: String, serverLanguages: List<String>): String = when {
    tv.isEmpty() -> OFF
    serverLanguages.isEmpty() || serverLanguages.any { languageMatch(tv, languageTag(it)) != null } -> tv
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

    /** The accounts on the TV, [active] among them. The first time this is
     *  heard of, they are the ones that may take over the TV's earlier choice;
     *  where there is none then, the first to sign in is. */
    fun noteAccounts(ids: List<String>, active: String?) {
        val now = prefs.getStringSet(TAKE_OVER, null)
        val next = when {
            now == null -> if (ids.isEmpty()) setOf(FIRST) else ids.map(::digest).toSet()
            FIRST in now && ids.isNotEmpty() -> setOf(digest(active ?: ids.first()))
            else -> return
        }
        prefs.edit().putStringSet(TAKE_OVER, next).apply()
    }

    fun mayTakeOver(accountId: String): Boolean =
        prefs.getStringSet(TAKE_OVER, null)?.contains(digest(accountId)) == true

    /** [accountId] has taken over, or never will. */
    fun tookOver(accountId: String) {
        val now = prefs.getStringSet(TAKE_OVER, null) ?: return
        if (digest(accountId) !in now) return
        prefs.edit().putStringSet(TAKE_OVER, now - digest(accountId)).apply()
    }

    fun forget(accountId: String) {
        tookOver(accountId)
        prefs.edit().remove("known." + digest(accountId)).remove("waiting." + digest(accountId)).apply()
    }

    private companion object {
        const val TAKE_OVER = "take_over"
        const val FIRST = "first-to-sign-in"
    }
}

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
 * the choice made on this TV before, else the first value. Nothing waits for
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
        if (!offers) return own.settings
        val values = if (accountId == null) PlaybackChoices() else synchronized(lock) {
            val older = if (kept.mayTakeOver(accountId)) own.chosen else PlaybackChoices()
            kept.waiting(accountId).or(kept.known(accountId)).or(older)
        }
        return AppSettings(
            autoSkipIntro = values.skipIntro ?: true,
            // Kept on the TV until it goes (change 16.C4): no server field.
            autoSkipCredits = own.settings.autoSkipCredits,
            autoPlayNext = values.playNext ?: true,
            countdownSec = (values.countdown ?: 3).coerceIn(1, 15),
            preferredSubLang = values.subtitles
                ?.let { sentSubtitles(it) }
                ?: firstSubtitles(tvLanguage(), languages),
            preferredAudioLang = values.audio
                ?.let { if (it == ORIGINAL) APP_ORIGINAL else languageTag(it).ifEmpty { it } }
                ?: APP_ORIGINAL,
        )
    }

    /**
     * [change], made on the screen of [accountId]: kept for that account and
     * sent, where the server keeps the settings. False where it doesn't, or
     * nobody is signed in: the change is then the TV's own.
     */
    fun change(accountId: String?, change: PlaybackChoices): Boolean {
        if (accountId == null || !offeredNow.value) return false
        synchronized(lock) {
            kept.keepWaiting(accountId, change.or(kept.waiting(accountId)))
            _refused.update { it - accountId }
            changed.update { it + 1 }
        }
        sync(accountId)
        return true
    }

    /** Reads the active account's settings again, after sending what waits
     *  for it. */
    fun refresh(): Job = scope.launch {
        val (ids, active) = withContext(Dispatchers.IO) { accounts() }
        synchronized(lock) { kept.noteAccounts(ids, active) }
        if (active == null) return@launch
        launch { subtitleLanguages.value = runCatching { serverSubtitles() }.getOrDefault(emptyList()) }
        sync(active).join()
    }

    /** Notes who is on the TV ([KeptPlayback.noteAccounts]), asking nothing;
     *  blocking. */
    fun noteAccounts() {
        val (ids, active) = accounts()
        synchronized(lock) { kept.noteAccounts(ids, active) }
    }

    private fun sync(accountId: String): Job = scope.launch {
        turns.getOrPut(accountId) { Mutex() }.withLock {
            if (!offered()) return@withLock
            // What waits goes before the server's answer is taken up.
            send(accountId)
            val ask = asks.incrementAndGet()
            val answer = try {
                api.accountSettings(RequestAccount(accountId))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return@withLock
            }
            val own = device.first()
            synchronized(lock) {
                if (forgotten(accountId, ask)) return@withLock
                val known = answer.playbackChoices()
                kept.keepKnown(accountId, known)
                if (kept.mayTakeOver(accountId)) {
                    // The TV's earlier choice, once, for what the account has
                    // none of; a change made meanwhile is newer and stays.
                    val waiting = kept.waiting(accountId)
                    kept.keepWaiting(accountId, waiting.or(own.chosen.whereNone(known)))
                    kept.tookOver(accountId)
                }
                changed.update { it + 1 }
            }
            send(accountId)
        }
    }

    /** Sends what waits for [accountId], a field a request, until nothing
     *  does or the server doesn't answer. */
    private suspend fun send(accountId: String) {
        while (true) {
            val waiting = synchronized(lock) { kept.waiting(accountId) }
            val field = waiting.first() ?: return
            val sent = waiting.only(field)
            val ask = asks.incrementAndGet()
            var refusal: LoadFailure? = null
            val answer = try {
                api.changeAccountSettings(sent.toChange(), RequestAccount(accountId))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Refused: dropped, and said. Anything else waits.
                if (e !is HttpException || e.code() != 400) return
                refusal = loadFailureOf(e)
                null
            }
            synchronized(lock) {
                if (forgotten(accountId, ask)) return
                answer?.let { kept.keepKnown(accountId, it.playbackChoices()) }
                val now = kept.waiting(accountId)
                // A later change of the field stays waiting.
                if (now.value(field) == sent.value(field)) {
                    kept.keepWaiting(accountId, now.without(field))
                    refusal?.let { why -> _refused.update { it + (accountId to RefusedChange(field, why)) } }
                }
                changed.update { it + 1 }
            }
        }
    }

    private fun forgotten(accountId: String, ask: Long): Boolean = ask <= (forgottenAt[accountId] ?: 0L)

    /** [accountId] has left this TV: its values and what waits go. */
    fun forget(accountId: String) {
        synchronized(lock) {
            forgottenAt[accountId] = asks.incrementAndGet()
            kept.forget(accountId)
            _refused.update { it - accountId }
            changed.update { it + 1 }
        }
    }
}
