package cloud.nalet.chino.tv.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.test.core.app.ApplicationProvider
import cloud.nalet.chino.tv.data.api.AccountSettingsChange
import cloud.nalet.chino.tv.data.api.AccountSettingsResponse
import cloud.nalet.chino.tv.data.api.ChinoApi
import cloud.nalet.chino.tv.data.api.RequestAccount
import cloud.nalet.chino.tv.data.api.RetrofitFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import retrofit2.HttpException
import retrofit2.Response
import java.io.IOException
import kotlin.coroutines.Continuation
import kotlin.coroutines.intrinsics.COROUTINE_SUSPENDED
import kotlin.coroutines.resume

/**
 * The five settings an account keeps (change 16.C34, section 16.4.9), against
 * a server that answers in the test.
 */
@RunWith(RobolectricTestRunner::class)
class PlaybackSettingsTest {
    private val ctx = ApplicationProvider.getApplicationContext<Context>()
    private val prefs = ctx.getSharedPreferences("playback-test", Context.MODE_PRIVATE)
        .also { it.edit().clear().commit() }

    /** What the server keeps, by account. */
    private val server = mutableMapOf<String, PlaybackChoices>()

    /** The server can't be reached. */
    private var offline = false

    /** The status a change is refused with. */
    private var refuse: Int? = null

    /** The body of that refusal. */
    private var refusal = "{}"

    /** Every change sent: the account and the request's body. */
    private val patches = mutableListOf<Pair<String, String>>()

    /** While true, a change waits for [answerChange]; the server has it then. */
    private var holdChanges = false
    private val held = mutableListOf<() -> Unit>()

    /** Rolled back: its answers lack the five settings. */
    private var rolledBack = false

    /** How often it was asked anew whether it keeps them. */
    private var askedAgain = 0

    /** Asked anew, the server says no. */
    private var noWhenAsked = false

    /** The accounts read. */
    private val reads = mutableListOf<String>()

    /** While true, reads wait for [answer]. */
    private var hold = false
    private var waiting: Pair<Continuation<Any?>, String>? = null

    private var offers = true
    private val offeredNow = MutableStateFlow(true)
    private var onTv = listOf("anna", "ben")
    private val active = MutableStateFlow<String?>("anna")
    private var serverSubtitles = listOf("en", "de")
    private var tv = "de"

    /** The TV's own store: nothing chosen. */
    private val device = MutableStateFlow(deviceWith())

    private fun deviceWith(chosen: PlaybackChoices = PlaybackChoices(), credits: Boolean = true) =
        DeviceSettings(
            AppSettings(
                autoSkipCredits = credits,
                countdownSec = chosen.countdown ?: 5,
                preferredSubLang = chosen.subtitles ?: "off",
                preferredAudioLang = chosen.audio ?: "en",
            ),
            chosen,
        )

    private val api = java.lang.reflect.Proxy.newProxyInstance(
        ChinoApi::class.java.classLoader, arrayOf(ChinoApi::class.java),
    ) { _, method, args ->
        when (method.name) {
            "accountSettings" -> {
                val account = (args!![0] as RequestAccount).accountId
                if (offline) throw IOException("no route")
                reads += account
                if (hold) {
                    @Suppress("UNCHECKED_CAST")
                    waiting = (args.last() as Continuation<Any?>) to account
                    COROUTINE_SUSPENDED
                } else {
                    answerFor(account)
                }
            }
            "changeAccountSettings" -> {
                val change = args!![0] as AccountSettingsChange
                val account = (args[1] as RequestAccount).accountId
                if (offline) throw IOException("no route")
                patches += account to RetrofitFactory.json.encodeToString(AccountSettingsChange.serializer(), change)
                refuse?.let { throw HttpException(Response.error<Any>(it, refusal.toResponseBody())) }
                val sent = PlaybackChoices(
                    change.audioLanguage, change.subtitleLanguage, change.autoSkipIntro,
                    change.autoPlayNext, change.countdownSeconds,
                )
                fun keep(): AccountSettingsResponse {
                    server[account] = sent.or(server[account] ?: PlaybackChoices())
                    return answerFor(account)
                }
                if (holdChanges) {
                    @Suppress("UNCHECKED_CAST")
                    val continuation = args.last() as Continuation<Any?>
                    held += { continuation.resume(keep()) }
                    COROUTINE_SUSPENDED
                } else {
                    keep()
                }
            }
            "hashCode" -> 0
            "equals" -> false
            "toString" -> "the server"
            else -> throw IllegalStateException("not asked here")
        }
    } as ChinoApi

    private fun answerChange() = held.removeAt(0).invoke()

    private fun answerFor(account: String): AccountSettingsResponse {
        if (rolledBack) return AccountSettingsResponse(keepsPlayback = false)
        val kept = server[account] ?: PlaybackChoices()
        return AccountSettingsResponse(
            audioLanguage = kept.audio,
            subtitleLanguage = kept.subtitles,
            autoSkipIntro = kept.skipIntro,
            autoPlayNext = kept.playNext,
            countdownSeconds = kept.countdown,
        )
    }

    private fun settings() = PlaybackSettings(
        api = api,
        kept = KeptPlayback(prefs),
        device = device,
        scope = CoroutineScope(Dispatchers.Unconfined),
        offered = { offers },
        askAgain = {
            askedAgain++
            if (noWhenAsked) offeredNow.value = false
        },
        offeredNow = offeredNow,
        accounts = { onTv to active.value },
        activeAccounts = active,
        serverSubtitles = { serverSubtitles },
        tvLanguage = { tv },
    )

    private val playback by lazy { settings() }

    private fun refresh(of: PlaybackSettings = playback) = runBlocking { of.refresh().join() }

    private fun now(account: String? = "anna", of: PlaybackSettings = playback) =
        runBlocking { of.now(account, serverSubtitles) }

    private fun answer() {
        val (continuation, account) = waiting!!
        waiting = null
        continuation.resume(answerFor(account))
    }

    @Test
    fun `the first values, with the TV's language where the server offers it`() {
        refresh()
        val s = now()
        assertEquals("orig", s.preferredAudioLang)
        assertEquals("de", s.preferredSubLang)
        assertTrue(s.autoSkipIntro)
        assertTrue(s.autoPlayNext)
        assertEquals(3, s.countdownSec)
        serverSubtitles = listOf("en")
        assertEquals("off", now().preferredSubLang)
        // An empty list, or none read: not offered, never a guess.
        serverSubtitles = emptyList()
        assertEquals("off", now().preferredSubLang)
        playback.change("anna", PlaybackChoices(subtitles = "de"))
        assertEquals("a choice stays", "de", now().preferredSubLang)
        patches.clear()
        assertEquals("a first value is never sent", emptyList<Any>(), patches)
    }

    @Test
    fun `a change made elsewhere shows after the next read`() {
        refresh()
        server["anna"] = PlaybackChoices("ja", "off", false, false, 9)
        refresh()
        val s = now()
        assertEquals("ja", s.preferredAudioLang)
        assertEquals("off", s.preferredSubLang)
        assertEquals(false, s.autoSkipIntro)
        assertEquals(false, s.autoPlayNext)
        assertEquals(9, s.countdownSec)
    }

    @Test
    fun `the server's words and spellings are read as the app's`() {
        server["anna"] = PlaybackChoices(audio = "original", subtitles = "zh-hans")
        refresh()
        assertEquals("orig", now().preferredAudioLang)
        assertEquals("zh-Hans", now().preferredSubLang)
        server["anna"] = PlaybackChoices(audio = "ger")
        refresh()
        assertEquals("de", now().preferredAudioLang)
    }

    @Test
    fun `a change applies at once and sends its field alone, a whole number as one`() {
        refresh()
        assertTrue(playback.change("anna", PlaybackChoices(countdown = 7)))
        assertEquals(7, now().countdownSec)
        playback.change("anna", PlaybackChoices(skipIntro = false))
        playback.change("anna", PlaybackChoices(audio = sentAudio("orig")))
        playback.change("anna", PlaybackChoices(subtitles = sentSubtitles("ger")))
        assertEquals(
            listOf(
                "anna" to """{"countdown_seconds":7}""",
                "anna" to """{"auto_skip_intro":false}""",
                "anna" to """{"audio_language":"original"}""",
                "anna" to """{"subtitle_language":"de"}""",
            ),
            patches,
        )
    }

    @Test
    fun `languages are sent in their shortest form`() {
        assertEquals("original", sentAudio("orig"))
        assertEquals("en", sentAudio("eng"))
        assertEquals("zh-Hans", sentAudio("zh-hans"))
        assertEquals("off", sentSubtitles("OFF"))
        assertNull(sentAudio(""))
    }

    @Test
    fun `each account has its own, also when one is chosen while the other's read is out`() {
        server["anna"] = PlaybackChoices(audio = "ja", countdown = 9)
        server["ben"] = PlaybackChoices(audio = "fr")
        hold = true
        playback.refresh()
        waitFor { waiting != null }
        hold = false
        active.value = "ben"
        refresh()
        assertEquals("fr", now("ben").preferredAudioLang)
        answer()
        assertEquals("fr", now("ben").preferredAudioLang)
        assertEquals(3, now("ben").countdownSec)
        assertEquals("ja", now("anna").preferredAudioLang)
        assertEquals(9, now("anna").countdownSec)
        val shown = runBlocking { playback.active.first() }
        assertEquals("ben", shown.first)
        assertEquals("fr", shown.second.preferredAudioLang)
    }

    @Test
    fun `without a connection the last known values apply, and a change waits for its account`() {
        server["anna"] = PlaybackChoices(audio = "ja", countdown = 9)
        refresh()
        offline = true
        playback.change("anna", PlaybackChoices(countdown = 4))
        // Another start, still without the server.
        val next = settings()
        assertEquals("ja", now(of = next).preferredAudioLang)
        assertEquals(4, now(of = next).countdownSec)
        active.value = "ben"
        refresh(next)
        assertEquals(3, now("ben", next).countdownSec)
        // Elsewhere it was changed meanwhile: what was sent late wins.
        server["anna"] = PlaybackChoices(audio = "ja", countdown = 12)
        offline = false
        active.value = "anna"
        reads.clear()
        refresh(next)
        assertEquals(listOf("anna" to """{"countdown_seconds":4}"""), patches)
        assertEquals(4, now(of = next).countdownSec)
        assertEquals(4, server["anna"]!!.countdown)
    }

    @Test
    fun `a waiting change is not overwritten by an answer that comes first`() {
        server["anna"] = PlaybackChoices(countdown = 12)
        hold = true
        playback.refresh()
        waitFor { waiting != null }
        playback.change("anna", PlaybackChoices(countdown = 4))
        hold = false
        answer()
        assertEquals(4, now().countdownSec)
        assertEquals(4, server["anna"]!!.countdown)
    }

    @Test
    fun `a change the server refuses goes back and is said`() {
        server["anna"] = PlaybackChoices(countdown = 9)
        refresh()
        refuse = 400
        refusal = """{"error":"countdown_seconds_invalid"}"""
        playback.change("anna", PlaybackChoices(countdown = 4))
        assertEquals(9, now().countdownSec)
        assertEquals(PlaybackField.Countdown, playback.refused.value["anna"]?.field)
        refuse = null
        patches.clear()
        refresh()
        assertEquals("dropped", emptyList<Any>(), patches)
        playback.change("anna", PlaybackChoices(countdown = 5))
        assertNull(playback.refused.value["anna"])
    }

    @Test
    fun `any other failure keeps the change waiting`() {
        refresh()
        refuse = 503
        playback.change("anna", PlaybackChoices(playNext = false))
        assertEquals(false, now().autoPlayNext)
        assertNull(playback.refused.value["anna"])
        refuse = null
        refresh()
        assertEquals(false, server["anna"]!!.playNext)
    }

    @Test
    fun `an earlier choice is sent once, for what the account has none of`() {
        device.value = deviceWith(PlaybackChoices(audio = "en", skipIntro = false, countdown = 8))
        server["anna"] = PlaybackChoices(countdown = 2)
        refresh()
        assertEquals(
            listOf("anna" to """{"audio_language":"en"}""", "anna" to """{"auto_skip_intro":false}"""),
            patches,
        )
        assertEquals(2, now().countdownSec)
        // Never a second time, not even where the account clears a field.
        server["anna"] = PlaybackChoices()
        patches.clear()
        refresh()
        refresh(settings())
        assertEquals(emptyList<Any>(), patches)
        assertEquals("orig", now().preferredAudioLang)
    }

    @Test
    fun `the earlier choice is for the accounts on the TV at the update, not one added later`() {
        device.value = deviceWith(PlaybackChoices(audio = "en"))
        refresh()
        onTv = listOf("anna", "ben", "cleo")
        active.value = "cleo"
        refresh()
        assertEquals("orig", now("cleo").preferredAudioLang)
        active.value = "ben"
        refresh()
        assertEquals(listOf("anna", "ben"), patches.map { it.first })
    }

    @Test
    fun `with nobody on the TV at the update the first to sign in has the earlier choice`() {
        device.value = deviceWith(PlaybackChoices(audio = "en"))
        onTv = emptyList()
        active.value = null
        refresh()
        onTv = listOf("cleo")
        active.value = "cleo"
        refresh()
        onTv = listOf("cleo", "ben")
        active.value = "ben"
        refresh()
        assertEquals(listOf("cleo"), patches.map { it.first })
    }

    @Test
    fun `an earlier choice applies and is not lost while the server can't be reached`() {
        device.value = deviceWith(PlaybackChoices(audio = "en", countdown = 8))
        offline = true
        refresh()
        assertEquals("en", now().preferredAudioLang)
        assertEquals(8, now().countdownSec)
        playback.change("anna", PlaybackChoices(countdown = 6))
        offline = false
        server["anna"] = PlaybackChoices()
        refresh()
        assertEquals(
            listOf("anna" to """{"countdown_seconds":6}""", "anna" to """{"audio_language":"en"}"""),
            patches,
        )
        assertEquals(6, now().countdownSec)
    }

    @Test
    fun `a server without the settings is sent none, and the TV's own apply`() {
        offers = false
        offeredNow.value = false
        device.value = deviceWith(PlaybackChoices(countdown = 8), credits = false)
        refresh()
        assertEquals(false, playback.change("anna", PlaybackChoices(countdown = 2)))
        assertEquals(emptyList<Any>(), reads)
        assertEquals(emptyList<Any>(), patches)
        assertEquals(device.value.settings, now())
        // The server is updated: what was chosen meanwhile is the earlier choice.
        offers = true
        offeredNow.value = true
        refresh()
        assertEquals(listOf("anna" to """{"countdown_seconds":8}"""), patches)
        assertEquals("auto-skip credits stays the TV's", false, now().autoSkipCredits)
    }

    @Test
    fun `an account that leaves the TV takes its values along`() {
        server["anna"] = PlaybackChoices(audio = "ja")
        refresh()
        offline = true
        playback.change("anna", PlaybackChoices(countdown = 4))
        playback.forget("anna")
        offline = false
        server["anna"] = PlaybackChoices()
        assertEquals("orig", now().preferredAudioLang)
        assertEquals(3, now().countdownSec)
        refresh()
        assertEquals(emptyList<Any>(), patches)
    }

    @Test
    fun `an answer for an account forgotten meanwhile is not kept`() {
        server["anna"] = PlaybackChoices(audio = "ja")
        hold = true
        playback.refresh()
        waitFor { waiting != null }
        playback.forget("anna")
        hold = false
        answer()
        assertEquals("orig", now().preferredAudioLang)
    }

    @Test
    fun `a key the TV holds is a choice, a first value none`() {
        assertEquals(PlaybackChoices(), SettingsStore.deviceSettings(mutablePreferencesOf()).chosen)
        val held = mutablePreferencesOf(
            stringPreferencesKey("audio_preferred_lang") to "orig",
            stringPreferencesKey("subtitles_preferred_lang") to "off",
            booleanPreferencesKey("binge_auto_play_next") to true,
            intPreferencesKey("binge_countdown_sec") to 5,
        )
        assertEquals(
            PlaybackChoices(audio = "original", subtitles = "off", playNext = true, countdown = 5),
            SettingsStore.deviceSettings(held).chosen,
        )
    }

    @Test
    fun `probe rollback in a running session, an account not yet taken over`() {
        device.value = deviceWith(PlaybackChoices(audio = "en"))
        refresh()
        patches.clear()
        // The server is rolled back: v0.6.9 answers none of the fields and
        // refuses them (400 setting_unknown). The session's yes still holds.
        server.clear()
        refuse = 400
        active.value = "ben"
        refresh()
        // The server is updated again.
        refuse = null
        patches.clear()
        refresh(settings())
        assertEquals("ben's earlier choice reaches the account", listOf("ben" to """{"audio_language":"en"}"""), patches)
    }

    @Test
    fun `probe the earlier choice sent late over a choice the account has since`() {
        device.value = deviceWith(PlaybackChoices(countdown = 8))
        refuse = 503
        refresh()
        // Another device chooses meanwhile.
        server["anna"] = PlaybackChoices(countdown = 12)
        refuse = null
        refresh()
        assertEquals("the account's own choice stays", 12, server["anna"]!!.countdown)
    }

    @Test
    fun `an earlier choice whose request failed is sent after a new read, while the account still has none`() {
        device.value = deviceWith(PlaybackChoices(audio = "en", countdown = 8))
        refuse = 503
        refresh()
        assertEquals(8, now().countdownSec)
        refuse = null
        patches.clear()
        reads.clear()
        offline = true
        refresh()
        assertEquals("no read, no send", emptyList<Any>(), patches)
        offline = false
        server["anna"] = PlaybackChoices(audio = "ja")
        refresh()
        assertEquals(listOf("anna"), reads)
        assertEquals(listOf("anna" to """{"countdown_seconds":8}"""), patches)
    }

    @Test
    fun `an earlier choice the server refuses is left out without a word`() {
        device.value = deviceWith(PlaybackChoices(audio = "en", countdown = 8))
        refuse = 400
        refusal = """{"error":"audio_language_invalid"}"""
        holdChanges = false
        refresh()
        // The second is refused as the first's field, which is not its own:
        // a server that says so does not keep the settings.
        assertEquals(listOf("audio_language", "countdown_seconds"), patches.map { it.second.substringAfter('"').substringBefore('"') })
        assertNull(playback.refused.value["anna"])
        refuse = null
        patches.clear()
        refresh()
        assertEquals(listOf("anna" to """{"countdown_seconds":8}"""), patches)
        assertEquals("orig", now().preferredAudioLang)
    }

    @Test
    fun `a change made while the earlier choice is out is the newer one`() {
        device.value = deviceWith(PlaybackChoices(countdown = 8))
        holdChanges = true
        playback.refresh()
        waitFor { held.size == 1 }
        playback.change("anna", PlaybackChoices(countdown = 6))
        holdChanges = false
        answerChange()
        assertEquals(6, server["anna"]!!.countdown)
        assertEquals(6, now().countdownSec)
    }

    @Test
    fun `each change is sent with the token of the account it was made on`() {
        refresh()
        // Another account is chosen before the change goes out.
        playback.change("ben", PlaybackChoices(countdown = 4))
        assertEquals(listOf("ben" to """{"countdown_seconds":4}"""), patches)
    }

    @Test
    fun `requests of one account take turns, and a later change stays while the earlier is out`() {
        refresh()
        holdChanges = true
        playback.change("anna", PlaybackChoices(countdown = 4))
        playback.change("anna", PlaybackChoices(countdown = 6))
        assertEquals("one request at a time", 1, patches.size)
        holdChanges = false
        answerChange()
        assertEquals(6, now().countdownSec)
        assertEquals(6, server["anna"]!!.countdown)
        assertEquals(
            listOf("anna" to """{"countdown_seconds":4}""", "anna" to """{"countdown_seconds":6}"""),
            patches,
        )
    }

    @Test
    fun `a change's answer for an account signed out meanwhile is not kept`() {
        refresh()
        holdChanges = true
        playback.change("anna", PlaybackChoices(countdown = 4))
        playback.forget("anna")
        holdChanges = false
        answerChange()
        assertEquals(3, now().countdownSec)
        assertEquals(PlaybackChoices(), KeptPlayback(prefs).known("anna"))
    }

    @Test
    fun `a read without the five settings means rolled back, and nothing is overwritten`() {
        server["anna"] = PlaybackChoices(countdown = 9)
        refresh()
        device.value = deviceWith(PlaybackChoices(audio = "en"))
        rolledBack = true
        active.value = "ben"
        refresh()
        active.value = "anna"
        refresh()
        assertEquals(9, now().countdownSec)
        assertEquals(2, askedAgain)
        assertTrue(KeptPlayback(prefs).mayTakeOver("ben"))
        assertEquals(emptyList<Any>(), patches.filter { it.first == "ben" })
    }

    @Test
    fun `a change to a rolled back server waits, without an error`() {
        refresh()
        refuse = 400
        refusal = """{"error":"setting_unknown"}"""
        reads.clear()
        playback.change("anna", PlaybackChoices(countdown = 4))
        assertEquals(4, KeptPlayback(prefs).waiting("anna").countdown)
        assertNull(playback.refused.value["anna"])
        assertEquals(1, askedAgain)
        assertEquals("nothing read over what is known", emptyList<Any>(), reads)
        refuse = null
        refresh()
        assertEquals(4, server["anna"]!!.countdown)
    }

    @Test
    fun `an answer that names the five settings is told from one that does not`() {
        fun read(body: String) = RetrofitFactory.json.decodeFromString(AccountSettingsResponse.serializer(), body)
        val older = read("""{"language":null,"watchlist_by_kind":true,"home_rows_hidden":[]}""")
        assertEquals(false, older.keepsPlayback)
        assertEquals(true, older.watchlistByKind)
        val newer = read(
            """{"watchlist_by_kind":false,"audio_language":null,"subtitle_language":null,"auto_skip_intro":null,""" +
                """"auto_play_next":null,"countdown_seconds":7}""",
        )
        assertEquals(true, newer.keepsPlayback)
        assertEquals(7, newer.countdownSeconds)
    }

    private fun without() {
        offers = false
        offeredNow.value = false
    }

    private fun keeping() {
        offers = true
        offeredNow.value = true
    }

    private fun signOut(account: String, deleted: Boolean = false) {
        onTv = onTv - account
        active.value = onTv.firstOrNull()
        playback.forget(account, deleted)
    }

    @Test
    fun `a sign-out from a server without the settings uses the earlier choice up for nobody`() {
        device.value = deviceWith(PlaybackChoices(audio = "en"))
        refuse = 503
        refresh()
        // The claim of anna and ben is made, nothing is taken yet; the server
        // is rolled back, and both sign out.
        refuse = null
        patches.clear()
        without()
        signOut("anna")
        signOut("ben")
        onTv = listOf("cleo", "dora")
        active.value = "cleo"
        refresh()
        keeping()
        refresh()
        active.value = "dora"
        refresh()
        assertEquals("those signed in once it keeps them", listOf("cleo", "dora"), patches.map { it.first })
    }

    @Test
    fun `the earlier choice is for those signed in once the server keeps them, not when the app first ran`() {
        device.value = deviceWith(PlaybackChoices(audio = "en"))
        without()
        refresh()
        onTv = listOf("anna", "ben", "cleo")
        active.value = "cleo"
        refresh()
        keeping()
        refresh()
        assertEquals(listOf("cleo"), patches.map { it.first })
    }

    @Test
    fun `with nobody signed in once the server keeps them, the first to sign in has the earlier choice`() {
        device.value = deviceWith(PlaybackChoices(audio = "en"))
        without()
        refresh()
        signOut("anna")
        signOut("ben")
        keeping()
        refresh()
        onTv = listOf("cleo")
        active.value = "cleo"
        refresh()
        assertEquals(listOf("cleo"), patches.map { it.first })
    }

    @Test
    fun `deleting an account ends only its own claim, and so does a sign-out from a server that keeps them`() {
        device.value = deviceWith(PlaybackChoices(audio = "en"))
        refuse = 503
        refresh()
        refuse = null
        patches.clear()
        without()
        signOut("anna", deleted = true)
        onTv = listOf("ben", "cleo")
        keeping()
        refresh()
        active.value = "cleo"
        refresh()
        assertEquals("ben keeps the claim; cleo came after it was made", listOf("ben"), patches.map { it.first })
    }

    /** ben, never read, signs out from a server without the settings, and
     *  cleo, added before that, is read once it keeps them again. What cleo
     *  was sent. */
    private fun benSignsOutAndCleoIsRead(): List<String> {
        onTv = onTv + "cleo"
        patches.clear()
        without()
        signOut("ben")
        keeping()
        active.value = "cleo"
        refresh()
        return patches.filter { it.first == "cleo" }.map { it.second }
    }

    private val earlierAudio = listOf("""{"audio_language":"en"}""")

    @Test
    fun `once an account has taken the earlier choice, an account added later is sent nothing`() {
        device.value = deviceWith(PlaybackChoices(audio = "en"))
        refresh()
        assertEquals(emptyList<String>(), benSignsOutAndCleoIsRead())
        assertEquals("orig", now("cleo").preferredAudioLang)
    }

    @Test
    fun `an account that had the server keep one value of it has taken the choice`() {
        device.value = deviceWith(PlaybackChoices(audio = "en", countdown = 8))
        holdChanges = true
        playback.refresh()
        waitFor { held.size == 1 }
        // The first is kept, the second fails.
        refuse = 503
        answerChange()
        refuse = null
        holdChanges = false
        assertEquals(emptyList<String>(), benSignsOutAndCleoIsRead())
    }

    @Test
    fun `a value kept for an account that left meanwhile has been taken`() {
        device.value = deviceWith(PlaybackChoices(audio = "en"))
        holdChanges = true
        playback.refresh()
        waitFor { held.size == 1 }
        signOut("anna")
        holdChanges = false
        answerChange()
        assertEquals(emptyList<String>(), benSignsOutAndCleoIsRead())
    }

    @Test
    fun `an account read with nothing to be sent has had its turn at the choice`() {
        device.value = deviceWith(PlaybackChoices(audio = "en"))
        server["anna"] = PlaybackChoices(audio = "ja")
        refresh()
        assertEquals(emptyList<String>(), benSignsOutAndCleoIsRead())
    }

    @Test
    fun `a deleted account that took nothing leaves the choice open`() {
        device.value = deviceWith(PlaybackChoices(audio = "en"))
        refuse = 503
        refresh()
        refuse = null
        signOut("anna", deleted = true)
        assertEquals(earlierAudio, benSignsOutAndCleoIsRead())
    }

    @Test
    fun `an account that took nothing and signed out from a server that keeps them leaves it open`() {
        device.value = deviceWith(PlaybackChoices(audio = "en"))
        refuse = 503
        refresh()
        refuse = null
        signOut("anna")
        assertEquals(earlierAudio, benSignsOutAndCleoIsRead())
    }

    @Test
    fun `with nobody having taken it, the first to sign in after the last account left has it`() {
        device.value = deviceWith(PlaybackChoices(audio = "en"))
        refuse = 503
        refresh()
        refuse = null
        patches.clear()
        without()
        signOut("anna")
        signOut("ben")
        keeping()
        refresh()
        onTv = listOf("cleo")
        active.value = "cleo"
        refresh()
        assertEquals(listOf("cleo"), patches.map { it.first })
    }

    @Test
    fun `a sign-out from a server that keeps them ends the account's claim`() {
        device.value = deviceWith(PlaybackChoices(audio = "en"))
        refresh()
        patches.clear()
        signOut("ben")
        onTv = listOf("anna", "ben")
        active.value = "ben"
        refresh()
        assertEquals(emptyList<Any>(), patches)
    }

    @Test
    fun `a press is never swallowed by a server that stopped keeping the settings`() {
        refresh()
        refuse = 400
        refusal = """{"error":"setting_unknown"}"""
        noWhenAsked = true
        assertTrue(playback.change("anna", PlaybackChoices(countdown = 4)))
        assertEquals("shown although the server has none", 4, now().countdownSec)
        // The next press is the TV's own, and replaces the one waiting.
        offers = false
        assertEquals(false, playback.change("anna", PlaybackChoices(countdown = 6)))
        device.value = deviceWith(PlaybackChoices(countdown = 6))
        assertEquals(6, now().countdownSec)
        refuse = null
        noWhenAsked = false
        keeping()
        refresh()
        assertEquals(6, server["anna"]!!.countdown)
    }

    @Test
    fun `a press for an account signed out meanwhile is the TV's own, and shows`() {
        refresh()
        onTv = listOf("ben")
        assertEquals(false, playback.change("anna", PlaybackChoices(countdown = 4)))
        device.value = deviceWith(PlaybackChoices(countdown = 4))
        assertEquals(4, now(null).countdownSec)
        assertEquals(emptyList<Any>(), patches)
    }

    private fun waitFor(done: () -> Boolean) {
        val end = System.nanoTime() + 10_000_000_000
        while (!done()) {
            check(System.nanoTime() < end) { "not done in 10 s" }
            Thread.sleep(5)
        }
    }
}
