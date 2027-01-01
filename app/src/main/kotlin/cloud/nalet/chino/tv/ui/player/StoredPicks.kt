package cloud.nalet.chino.tv.ui.player

import androidx.media3.common.C
import cloud.nalet.chino.tv.data.api.AudioTrackPick
import cloud.nalet.chino.tv.data.api.InfoAudio
import cloud.nalet.chino.tv.data.api.SubtitleTrackPick

/*
 * The pick the server keeps with a title's resume point (11.C56): how a track
 * is said to it, and which of a player's tracks it names. By language and
 * kind, never by place in the list or label. A language keeps the script and
 * region the track says ("zh-Hant", "pt-BR"): the very tag is taken first, a
 * plain one on either side stands for the whole language, and another script
 * or region is not it.
 */

/** The subtitle pick's language for subtitles off. */
internal const val SUBTITLES_OFF = "off"

private val COMMENTARY_WORD = Regex("commentary", RegexOption.IGNORE_CASE)

/** A language in the account settings' short form, "und" where not known. */
private fun shortLanguage(tag: String?): String = namedTag(languageTag(tag)).ifEmpty { "und" }

/** How well a track tagged [tag] is in the kept language [want]: as
 *  [languageMatch], and 0 where neither names a language. */
private fun keptMatch(want: String, tag: String): Int? = when {
    normalizeLang(want).isNotEmpty() -> languageMatch(want, tag)
    normalizeLang(tag).isEmpty() -> 0
    else -> null
}

/** The ones of these in the kept language [want] that match it best. */
private fun <T> List<T>.closestTo(want: String, tag: (T) -> String): List<T> {
    val matches = mapNotNull { item -> keptMatch(want, tag(item))?.let { item to it } }
    val best = matches.minOfOrNull { it.second }
    return matches.filter { it.second == best }.map { it.first }
}

/** [track] as the server is told of it. Its kind is as /play/info marks the
 *  track of its name ([marked]), or as the master's characteristics say. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal fun audioPickOf(track: AudioTrack, marked: List<InfoAudio>): AudioTrackPick {
    val format = track.group.getTrackFormat(track.trackIndex)
    val info = marked.firstOrNull { it.name != null && it.name == format.label }
    return AudioTrackPick(
        // With the region its name gives, as the audio menu names it.
        language = shortLanguage(audioLanguage(track.language, format.label)),
        commentary = info?.commentary == true || format.roleFlags and C.ROLE_FLAG_COMMENTARY != 0,
        described = info?.described == true || format.roleFlags and C.ROLE_FLAG_DESCRIBES_VIDEO != 0,
    )
}

/**
 * The track of [tracks] that [pick] names, null where there is none. Of
 * several - a 5.1 track and its stereo twin - the one the output calls for
 * (section 11.14.1): 5.1 where it takes [surround], else stereo.
 */
internal fun storedAudio(
    tracks: List<AudioTrack>,
    pick: AudioTrackPick,
    marked: List<InfoAudio>,
    surround: Boolean,
): AudioTrack? {
    val same = tracks.map { it to audioPickOf(it, marked) }
        .filter { (_, of) -> of.commentary == (pick.commentary == true) && of.described == (pick.described == true) }
        .closestTo(pick.language) { it.second.language }
        .map { it.first }
    val fitting = same.filter { (it.group.getTrackFormat(it.trackIndex).channelCount > 2) == surround }
        .ifEmpty { same }
    return fitting.firstOrNull { it.selected } ?: fitting.firstOrNull()
}

/** The subtitle [entry] of the menu, or off (null), as the server is told of
 *  it; [track] is what the player has of it. */
internal fun subtitlePickOf(entry: SubtitleEntry?, track: SubtitleTrackInfo?): SubtitleTrackPick {
    if (entry == null) return SubtitleTrackPick(language = SUBTITLES_OFF)
    return SubtitleTrackPick(
        language = shortLanguage(entry.tag),
        sdh = entry.kind == SubtitleKindOrder.SDH || entry.kind == SubtitleKindOrder.FORCED_SDH,
        forced = entry.forced,
        commentary = track?.commentary == true || track?.title?.let { COMMENTARY_WORD.containsMatchIn(it) } == true,
    )
}

/** The subtitle of [menu] that [pick] names, the closest in language and of
 *  several the first; null where there is none. Off is no entry: see
 *  [SUBTITLES_OFF]. */
internal fun storedSubtitle(menu: SubtitleMenu, tracks: List<SubtitleTrackInfo>, pick: SubtitleTrackPick): SubtitleEntry? =
    (menu.all + menu.parts)
        .map { it to subtitlePickOf(it, tracks.firstOrNull { track -> track.id == it.id }) }
        .filter { (_, of) ->
            of.sdh == (pick.sdh == true) &&
                of.forced == (pick.forced == true) &&
                of.commentary == (pick.commentary == true)
        }
        .closestTo(pick.language) { it.second.language }
        .firstOrNull()?.first
