package cloud.nalet.chino.tv.ui.devices

import cloud.nalet.chino.tv.data.api.ChinoApi
import cloud.nalet.chino.tv.data.api.InfoAudio
import cloud.nalet.chino.tv.data.api.InfoTrack
import cloud.nalet.chino.tv.data.api.Segment
import cloud.nalet.chino.tv.data.api.SidecarSubtitle
import cloud.nalet.chino.tv.data.devices.DevicePlaying
import cloud.nalet.chino.tv.data.model.fileEntries
import cloud.nalet.chino.tv.ui.player.AudioLabelInput
import cloud.nalet.chino.tv.ui.player.EMBEDDED_ID
import cloud.nalet.chino.tv.ui.player.SIDECAR_ID
import cloud.nalet.chino.tv.ui.player.SubtitleMenu
import cloud.nalet.chino.tv.ui.player.SubtitleTrackInfo
import cloud.nalet.chino.tv.ui.player.audioDetail
import cloud.nalet.chino.tv.ui.player.audioLabels
import cloud.nalet.chino.tv.ui.player.isImageSubtitle
import cloud.nalet.chino.tv.ui.player.ownLanguages
import cloud.nalet.chino.tv.ui.player.sideLoadedSubtitles
import cloud.nalet.chino.tv.ui.player.subtitleMenu
import kotlinx.coroutines.CancellationException

/*
 * What the full controls know of the title a device plays, beyond what the
 * device says: its episode's name, its marks, whether there is an episode
 * before and after it, and its tracks as the player's menus name them. The
 * master playlist is never asked for: that can start an encode.
 */

/** A track the other device can be asked for by [name]; [twin] is its stereo
 *  form, asked where the device can't play it. */
internal data class AudioRow(val name: String, val label: String, val detail: String?, val twin: String? = null)

internal data class RemoteTitle(
    /** The episode's name; null for a film or an extra. */
    val episodeName: String? = null,
    val segments: List<Segment> = emptyList(),
    val hasPrevious: Boolean = false,
    val hasNext: Boolean = false,
    /** More than one, or none. */
    val audio: List<AudioRow> = emptyList(),
    /** The subtitles to choose from; null where there is none. */
    val subtitles: SubtitleMenu? = null,
)

/** The settings the subtitle menu is ordered by. */
internal data class MenuLanguages(
    val subtitle: String?,
    val audio: String?,
    val server: List<String>,
    val tv: String,
)

/** A track's name as a device takes one. */
private val TRACK_NAME = Regex("[A-Za-z0-9._:/-]{1,64}")

private fun fitting(name: String?): String? = name?.takeIf { TRACK_NAME.matches(it) }

/** A track's name to the players, for the menu's id of it: a sidecar's own,
 *  or `emb:` and the stream's index. */
internal fun subtitleName(id: String): String? =
    fitting(if (id.startsWith(SIDECAR_ID)) id.removePrefix(SIDECAR_ID) else id.takeIf { it.startsWith(EMBEDDED_ID) })

/** The audio rows of /play/info's tracks, named as the player names its own:
 *  those a device can be asked for, and only where there is a choice. */
internal fun audioRows(tracks: List<InfoAudio>): List<AudioRow> {
    val details = tracks.map { audioDetail(it.codec, it.channels ?: 0) }
    val labels = audioLabels(tracks.mapIndexed { i, t -> AudioLabelInput(t.language, t.name, details[i].joinToString(" • ")) })
    val rows = tracks.mapIndexedNotNull { i, track ->
        val name = fitting(track.rendition) ?: return@mapIndexedNotNull null
        val next = tracks.getOrNull(i + 1)
        val twin = next?.takeIf {
            (track.channels ?: 0) > 2 && (it.channels ?: 0) <= 2 && track.group != null && it.group == track.group
        }?.let { fitting(it.rendition) }
        AudioRow(name, labels[i], details[i].joinToString(" · ").ifEmpty { null }, twin)
    }
    return if (rows.size < 2) emptyList() else rows
}

/** The player's subtitle menu of the title's sidecars and embedded streams,
 *  with the rows a device can be asked for; null where there is none. */
internal fun remoteSubtitles(
    sidecars: List<SidecarSubtitle>,
    embedded: List<InfoTrack>,
    languages: MenuLanguages,
): SubtitleMenu? {
    val tracks = sideLoadedSubtitles(sidecars, embedded) { "" }.map {
        SubtitleTrackInfo(it.id, it.language, it.label, it.forced, it.sdh, isImageSubtitle(it.mimeType, null))
    }
    val menu = subtitleMenu(tracks, languages.subtitle, languages.server, ownLanguages(languages.audio, languages.tv))
    val named = menu.copy(
        top = menu.top.filter { subtitleName(it.id) != null },
        more = menu.more.filter { subtitleName(it.id) != null },
    )
    return named.takeIf { it.top.isNotEmpty() || it.more.isNotEmpty() }
}

/** The row marked for the subtitle a device says it shows: its id, null for
 *  "off" (none, or the foreign-language parts, which are no row), or
 *  [NOTHING_MARKED] where the menu has no such track. */
internal fun markedSubtitle(menu: SubtitleMenu, said: String?): String? {
    if (said == null) return null
    val id = if (said.startsWith(EMBEDDED_ID)) said else SIDECAR_ID + said
    if (menu.top.any { it.id == id } || menu.more.any { it.id == id }) return id
    return if (menu.parts.any { it.id == id }) null else NOTHING_MARKED
}

internal const val NOTHING_MARKED = "?"

/** Loads [playing]'s title for a device that [can] do these things. What
 *  can't be read is left out. */
internal suspend fun loadRemoteTitle(
    api: ChinoApi,
    playing: DevicePlaying,
    can: Set<String>,
    /** This TV's caps, `eac3` added. */
    caps: () -> String,
    languages: suspend () -> MenuLanguages,
): RemoteTitle {
    // An extra has its film's item id: nothing of the film is its own.
    val id = playing.itemId?.takeIf { playing.extraId == null } ?: return RemoteTitle()
    val item = attempt { api.getItem(id) }
    val series = item?.parentId?.takeIf { item.kind == null || item.kind == "episode" }
    val entries = series?.takeIf { "next" in can || "previous" in can }?.let { parent ->
        attempt { fileEntries(api.seriesEpisodes(parent).seasons.flatMap { it.episodes }) }
    }.orEmpty()
    val at = entries.indexOfFirst { id in it.ids }
    val info = if ("audio" in can || "subtitles" in can) attempt { api.playInfo(id, caps = caps(), quality = "high") } else null
    val subtitles = if ("subtitles" in can) {
        val sidecars = attempt { api.itemSubtitles(id).subtitles }.orEmpty()
        remoteSubtitles(sidecars, info?.subtitleTracks.orEmpty(), languages())
    } else {
        null
    }
    return RemoteTitle(
        episodeName = item?.title?.takeIf { series != null },
        segments = attempt { api.itemSegments(id).segments }.orEmpty()
            .filter { it.kind.lowercase() in MARKED },
        hasPrevious = at > 0,
        hasNext = at >= 0 && at < entries.lastIndex,
        audio = if ("audio" in can) audioRows(info?.audioTracks.orEmpty()) else emptyList(),
        subtitles = subtitles,
    )
}

private val MARKED = setOf("intro", "recap", "credits")

private suspend fun <T> attempt(read: suspend () -> T): T? = try {
    read()
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    null
}
