package cloud.nalet.chino.tv.ui.player

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * What the viewer set for the title that plays (issue 68): the speed, the
 * app's own volume and mute, and the audio track picked in the menu. The
 * view model holds it, as it holds the subtitles ([SubtitleSession]), so
 * every player built for the title takes it on: after a new stream token, a
 * recovery, a step down, a quality picked in the menu. Another title has a
 * view model of its own, and starts at normal speed, at full volume, on the
 * preferred audio.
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
