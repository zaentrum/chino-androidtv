package cloud.nalet.chino.tv.data

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * The playback settings as this TV keeps them: the binge group and the
 * languages. They apply on a server that keeps none of them with the account
 * ([PlaybackSettings]). Auto-skip credits is kept as it was chosen and no
 * longer read: there is no switch for it, and credits are not skipped.
 */
data class AppSettings(
    val autoSkipIntro: Boolean = true,
    val autoSkipCredits: Boolean = true,
    val autoPlayNext: Boolean = true,
    val countdownSec: Int = 3,
    /** ISO 639-1 code (en, de, …) or "off" to disable subtitle auto-pick. */
    val preferredSubLang: String = "off",
    /** ISO 639-1 code (en, de, …) or "orig" to keep the source default audio.
     *  Mirrors chino-web's audio.preferredLang (default "eng"). The player
     *  auto-selects the closest-matching audio track on first load; "orig"
     *  leaves whatever the source marks as default. */
    val preferredAudioLang: String = "en",
)

/** The TV's own settings and, of the five an account can keep (change
 *  16.C34), those chosen on this TV, as they are sent. */
data class DeviceSettings(val settings: AppSettings, val chosen: PlaybackChoices)

private val Context.settingsDataStore by preferencesDataStore(name = "settings")

class SettingsStore(context: Context) {
    private val ds = context.applicationContext.settingsDataStore

    val kept: Flow<DeviceSettings> = ds.data.map(::deviceSettings)

    val flow: Flow<AppSettings> = kept.map { it.settings }

    /** **Show on my other devices** (section 14.7): the TV's own, on at
     *  first, and no account's. */
    val shownOnDevices: Flow<Boolean> = ds.data.map { it[KEY_DEVICES_SHOWN] ?: true }

    suspend fun setShownOnDevices(v: Boolean) = ds.edit { it[KEY_DEVICES_SHOWN] = v }

    suspend fun setAutoSkipIntro(v: Boolean) = ds.edit { it[KEY_SKIP_INTRO] = v }
    suspend fun setAutoPlayNext(v: Boolean) = ds.edit { it[KEY_AUTOPLAY_NEXT] = v }
    suspend fun setCountdownSec(v: Int) = ds.edit { it[KEY_COUNTDOWN_SEC] = v.coerceIn(1, 15) }
    suspend fun setPreferredSubLang(v: String) = ds.edit { it[KEY_SUB_LANG] = v }
    suspend fun setPreferredAudioLang(v: String) = ds.edit { it[KEY_AUDIO_LANG] = v }

    internal companion object {
        /** What the TV's preferences [p] hold: a key that is present is a
         *  choice, a first value is none. */
        fun deviceSettings(p: Preferences) = DeviceSettings(
            settings = AppSettings(
                autoSkipIntro = p[KEY_SKIP_INTRO] ?: true,
                autoSkipCredits = p[KEY_SKIP_CREDITS] ?: true,
                autoPlayNext = p[KEY_AUTOPLAY_NEXT] ?: true,
                countdownSec = p[KEY_COUNTDOWN_SEC] ?: 3,
                preferredSubLang = p[KEY_SUB_LANG] ?: "off",
                preferredAudioLang = p[KEY_AUDIO_LANG] ?: "en",
            ),
            chosen = PlaybackChoices(
                audio = p[KEY_AUDIO_LANG]?.let(::sentAudio),
                subtitles = p[KEY_SUB_LANG]?.let(::sentSubtitles),
                skipIntro = p[KEY_SKIP_INTRO],
                playNext = p[KEY_AUTOPLAY_NEXT],
                countdown = p[KEY_COUNTDOWN_SEC]?.coerceIn(1, 15),
            ),
        )

        val KEY_SKIP_INTRO = booleanPreferencesKey("binge_auto_skip_intro")
        val KEY_SKIP_CREDITS = booleanPreferencesKey("binge_auto_skip_credits")
        val KEY_AUTOPLAY_NEXT = booleanPreferencesKey("binge_auto_play_next")
        val KEY_COUNTDOWN_SEC = intPreferencesKey("binge_countdown_sec")
        val KEY_SUB_LANG = stringPreferencesKey("subtitles_preferred_lang")
        val KEY_AUDIO_LANG = stringPreferencesKey("audio_preferred_lang")
        val KEY_DEVICES_SHOWN = booleanPreferencesKey("devices_shown")
    }
}
