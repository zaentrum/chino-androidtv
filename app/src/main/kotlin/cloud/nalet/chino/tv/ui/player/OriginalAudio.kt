package cloud.nalet.chino.tv.ui.player

import androidx.media3.common.C
import androidx.media3.exoplayer.RendererCapabilities
import androidx.media3.exoplayer.source.TrackGroupArray

/*
 * Which tracks of a language the audio setting's Original starts on. The play
 * info marks the plain ones (chino-stream: not a commentary or a described
 * track, where there is a plain one), and names each as the master names its
 * rendition, which Media3 has as the track's label. A language alone does not
 * tell them apart.
 */

/** The names of the tracks Original may start on, for the audio setting
 *  [setting]: the [marked] ones; none for a language of the viewer's own. */
fun originalTracksToPlay(setting: String, marked: Set<String>): Set<String> =
    if (setting == "orig" || setting.isBlank()) marked else emptySet()

/**
 * [formatSupports] of an audio renderer's [groups] with every track that is
 * none of [names] taken for one it cannot play, so that Media3 picks among
 * the named ones by its own rules (channels, surround codec, DEFAULT). As it
 * is where the renderer can play none of the named ones. A copy: what the
 * player says it supports, and so the audio menu, stays.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal fun onlyNamed(
    groups: TrackGroupArray,
    formatSupports: Array<IntArray>,
    names: Set<String>,
): Array<IntArray> {
    fun named(group: Int, track: Int) = groups[group].getFormat(track).label in names
    fun playable(support: Int) = RendererCapabilities.getFormatSupport(support).let {
        it == C.FORMAT_HANDLED || it == C.FORMAT_EXCEEDS_CAPABILITIES
    }
    val any = formatSupports.indices.any { g ->
        formatSupports[g].indices.any { t -> named(g, t) && playable(formatSupports[g][t]) }
    }
    if (!any) return formatSupports
    return Array(formatSupports.size) { g ->
        IntArray(formatSupports[g].size) { t ->
            if (named(g, t)) formatSupports[g][t] else RendererCapabilities.create(C.FORMAT_UNSUPPORTED_TYPE)
        }
    }
}
