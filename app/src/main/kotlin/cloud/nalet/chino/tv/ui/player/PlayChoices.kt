package cloud.nalet.chino.tv.ui.player

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import cloud.nalet.chino.tv.data.api.AudioTrackPick
import cloud.nalet.chino.tv.data.api.SubtitleTrackPick
import cloud.nalet.chino.tv.data.api.TrackPicks

/**
 * What the viewer set for the title that plays (issue 68): the speed, the
 * app's own volume and mute, and the audio track picked in the menu. The
 * view model holds it, as it holds the subtitles ([SubtitleSession]), so
 * every player built for the title takes it on: after a new stream token, a
 * recovery, a step down, a quality picked in the menu. Another title has a
 * view model of its own, and starts at normal speed, at full volume, on the
 * preferred audio - or, resumed at its own saved place or started over, on
 * what was picked for it (11.C56, StoredPicks.kt).
 */
class PlayChoices {
    var speed by mutableFloatStateOf(1f)

    /** The app's volume, 0 to 1, apart from the remote's. */
    var volume by mutableFloatStateOf(1f)
    var muted by mutableStateOf(false)

    /** The audio track the viewer picked; null while the player's own choice
     *  plays. */
    var audio: AudioPick? = null
        private set

    fun picksAudio(track: AudioTrack) {
        audio = AudioPick(id = track.id, label = track.label, language = track.language)
    }

    /** What the server kept for the title, as it was fetched (11.C56): what
     *  the players switch on over the settings. */
    @Volatile
    var stored: TrackPicks = TrackPicks()
        private set

    /** What every save of the place carries (11.C56): what the viewer picked
     *  in this play, else what the server kept - never a default of the
     *  settings or the file. A kept one this device has no track for is sent
     *  back as it came: a save in a title's first 30 seconds, after start
     *  over, has the server forget it. */
    @Volatile
    var sent: TrackPicks = TrackPicks()
        private set

    /** The server's [picks] for the title; the viewer's own stay. */
    @Synchronized
    fun restores(picks: TrackPicks) {
        stored = picks
        sent = TrackPicks(audio = sent.audio ?: picks.audio, subtitle = sent.subtitle ?: picks.subtitle)
    }

    @Synchronized
    fun sends(audio: AudioTrackPick) {
        sent = sent.copy(audio = audio)
    }

    @Synchronized
    fun sends(subtitle: SubtitleTrackPick) {
        sent = sent.copy(subtitle = subtitle)
    }
}

/** An audio track picked in the menu, as it is known again among another
 *  player's: its menu id, the menu's label and the language tag. */
data class AudioPick(val id: String, val label: String, val language: String?)

/**
 * [pick] among the [tracks] of a rebuilt player. Its label and language come
 * first - the menu's label tells a language's tracks apart, by name, codec
 * and channels - then its language, where another quality has the track in
 * another format; the id decides between equals, and stands alone for a track
 * without a language. Null where the stream has no such track: the player's
 * own choice stands.
 */
fun pickedAudio(tracks: List<AudioTrack>, pick: AudioPick): AudioTrack? {
    val sameLanguage = tracks.filter { languageKey(it.language) == languageKey(pick.language) }
    val same = sameLanguage.filter { it.label == pick.label }
        .ifEmpty { if (languageKey(pick.language) != null) sameLanguage else sameLanguage.filter { it.id == pick.id } }
    return same.firstOrNull { it.id == pick.id } ?: same.firstOrNull()
}

/** The language a player is asked to prefer for the audio setting [setting]:
 *  the setting's own, or for "orig" the title's [original] one; null where
 *  there is none to ask for, and the file's default track plays. */
fun audioLanguageToPlay(setting: String, original: String?): String? =
    (if (setting == "orig" || setting.isBlank()) original else setting)?.takeIf { it.isNotBlank() }
