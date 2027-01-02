package cloud.nalet.chino.tv.ui.devices

import cloud.nalet.chino.tv.data.api.ChinoApi
import cloud.nalet.chino.tv.data.api.Episode
import cloud.nalet.chino.tv.data.api.InfoAudio
import cloud.nalet.chino.tv.data.api.InfoTrack
import cloud.nalet.chino.tv.data.api.PlayInfo
import cloud.nalet.chino.tv.data.api.Segment
import cloud.nalet.chino.tv.data.api.SidecarSubtitle
import cloud.nalet.chino.tv.data.devices.DevicePlaying
import cloud.nalet.chino.tv.data.model.FileEntry
import cloud.nalet.chino.tv.data.model.Item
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
    /** The tracks are not read yet: the menus' button stands where the title
     *  before had it, off. */
    val tracksPending: Boolean = false,
) {
    /** Whether the menus have their button. */
    val hasTracks: Boolean get() = audio.isNotEmpty() || subtitles != null || tracksPending
}

/** What has been read of one title. A part is null until it is read, and
 *  where it could not be. */
internal data class TitleParts(
    val item: Item? = null,
    /** The episodes of its series, one entry a file. */
    val entries: List<FileEntry<Episode>>? = null,
    val info: PlayInfo? = null,
    val sidecars: List<SidecarSubtitle>? = null,
    val languages: MenuLanguages? = null,
    val segments: List<Segment>? = null,
) {
    /** This read over [before], one of the same title: what this one missed
     *  stays. */
    fun over(before: TitleParts) = TitleParts(
        item = item ?: before.item,
        entries = entries ?: before.entries,
        info = info ?: before.info,
        sidecars = sidecars ?: before.sidecars,
        languages = languages ?: before.languages,
        segments = segments ?: before.segments,
    )
}

/** What the controls keep of the title they read: of the device [ref], the
 *  item [id], its [parts], and what showed [before] it. */
internal data class HeldTitle(val ref: String, val id: String, val parts: TitleParts, val before: RemoteTitle = RemoteTitle())

/** The item a title is read of: none of an extra, which has its film's item
 *  id, and none of which the server names no title. */
internal val DevicePlaying.readId: String? get() = itemId?.takeIf { extraId == null }

/**
 * The title of the item [id] as its [parts] say it, for a device that [can] do
 * these things. Until its episodes are read, previous and next stay where
 * [before] had them, and until its tracks are, the menus' button.
 */
internal fun titleOf(id: String, can: Set<String>, parts: TitleParts, before: RemoteTitle): RemoteTitle {
    val item = parts.item
    val series = item?.seriesId
    // A film has no episode before or after it.
    val film = item != null && series == null
    val entries = parts.entries
    val at = entries?.indexOfFirst { id in it.ids }
    val audio = if ("audio" in can) audioRows(parts.info?.audioTracks.orEmpty()) else emptyList()
    val languages = parts.languages
    val subtitles = if ("subtitles" in can && languages != null && (parts.info != null || parts.sidecars != null)) {
        remoteSubtitles(parts.sidecars.orEmpty(), parts.info?.subtitleTracks.orEmpty(), languages)
    } else {
        null
    }
    return RemoteTitle(
        episodeName = item?.title?.takeIf { series != null },
        segments = parts.segments.orEmpty().filter { it.kind.lowercase() in MARKED },
        hasPrevious = !film && (if (at != null) at > 0 else before.hasPrevious),
        hasNext = !film && (if (at != null) at >= 0 && at < entries.lastIndex else before.hasNext),
        audio = audio,
        subtitles = subtitles,
        tracksPending = parts.info == null && audio.isEmpty() && subtitles == null && before.hasTracks,
    )
}

/** The title [playing] on the device [ref], as far as [held] knows it: of
 *  another item than the one read, what stays until that is read. */
internal fun heldTitle(held: HeldTitle?, ref: String, playing: DevicePlaying?, can: Set<String>): RemoteTitle {
    val id = playing?.readId ?: return RemoteTitle()
    val mine = held?.takeIf { it.ref == ref } ?: return RemoteTitle()
    val read = titleOf(mine.id, can, mine.parts, mine.before)
    return if (mine.id == id) read else titleOf(id, can, TitleParts(), before = read)
}

/** [held] once [parts] have been read of the item [id] on the device [ref]. */
internal fun readInto(held: HeldTitle?, ref: String, id: String, can: Set<String>, parts: TitleParts): HeldTitle {
    val mine = held?.takeIf { it.ref == ref }
    return if (mine?.id == id) {
        HeldTitle(ref, id, parts.over(mine.parts), mine.before)
    } else {
        HeldTitle(ref, id, parts, heldTitle(mine, ref, DevicePlaying(itemId = id), can))
    }
}

/** The series of an episode; null of a film. */
private val Item.seriesId: String? get() = parentId?.takeIf { kind == null || kind == "episode" }

/** The settings the subtitle menu is ordered by. */
internal data class MenuLanguages(
    val subtitle: String?,
    val audio: String?,
    val server: List<String>,
    val tv: String,
)

/** A track's name as a device takes one. */
private val TRACK_NAME = Regex("[A-Za-z0-9._:/-]{1,64}")

internal fun fitsAsTrack(name: String): Boolean = TRACK_NAME.matches(name)

private fun fitting(name: String?): String? = name?.takeIf(::fitsAsTrack)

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

/** Reads the title of the item [id] for a device that [can] do these things.
 *  A part that can't be read is null. */
internal suspend fun readTitle(
    api: ChinoApi,
    id: String,
    can: Set<String>,
    /** This TV's caps, `eac3` added. */
    caps: () -> String,
    languages: suspend () -> MenuLanguages,
): TitleParts {
    val item = attempt { api.getItem(id) }
    val entries = item?.seriesId?.takeIf { "next" in can || "previous" in can }?.let { series ->
        attempt { fileEntries(api.seriesEpisodes(series).seasons.flatMap { it.episodes }) }
    }
    val tracks = "audio" in can || "subtitles" in can
    return TitleParts(
        item = item,
        entries = entries,
        info = if (tracks) attempt { api.playInfo(id, caps = caps(), quality = "high") } else null,
        sidecars = if ("subtitles" in can) attempt { api.itemSubtitles(id).subtitles } else null,
        languages = if ("subtitles" in can) attempt { languages() } else null,
        segments = attempt { api.itemSegments(id).segments },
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
