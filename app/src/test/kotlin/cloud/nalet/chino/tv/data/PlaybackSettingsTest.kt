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

    /** Every change sent: the account and the request's body. */
    private val patches = mutableListOf<Pair<String, String>>()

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
                refuse?.let { throw HttpException(Response.error<Any>(it, "{}".toResponseBody())) }
                val sent = PlaybackChoices(
                    change.audioLanguage, change.subtitleLanguage, change.autoSkipIntro,
                    change.autoPlayNext, change.countdownSeconds,
                )
                server[account] = sent.or(server[account] ?: PlaybackChoices())
                answerFor(account)
            }
            "hashCode" -> 0
            "equals" -> false
            "toString" -> "the server"
            else -> throw IllegalStateException("not asked here")
        }
    } as ChinoApi

    private fun answerFor(account: String): AccountSettingsResponse {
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
        // It names none: every language is offered.
        serverSubtitles = emptyList()
        assertEquals("de", now().preferredSubLang)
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

    private fun waitFor(done: () -> Boolean) {
        val end = System.nanoTime() + 10_000_000_000
        while (!done()) {
            check(System.nanoTime() < end) { "not done in 10 s" }
            Thread.sleep(5)
        }
    }
}
