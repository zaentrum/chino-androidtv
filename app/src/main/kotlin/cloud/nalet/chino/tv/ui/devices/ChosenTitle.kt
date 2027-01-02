package cloud.nalet.chino.tv.ui.devices

import android.content.Context
import cloud.nalet.chino.tv.data.AppContainer
import cloud.nalet.chino.tv.data.api.PlayInfo
import cloud.nalet.chino.tv.data.api.SidecarSubtitle
import cloud.nalet.chino.tv.data.capsQueryWithEac3
import cloud.nalet.chino.tv.data.devices.ChosenTracks
import cloud.nalet.chino.tv.ui.player.audioLanguageToPlay
import cloud.nalet.chino.tv.ui.player.autoSubtitle
import cloud.nalet.chino.tv.ui.player.deviceLanguage
import cloud.nalet.chino.tv.ui.player.normalizeLang
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull

/*
 * A title that is started on the chosen device from its page (casting.md
 * 14.7.3): the tracks this TV would take for it, and the languages its menus
 * are ordered by.
 */

/** How long a title's tracks are waited for; after it, the other device takes
 *  its own choice. */
internal const val TRACKS_WAIT_MS = 3_000L

/** The languages a subtitle menu of [account] is ordered by. */
internal suspend fun menuLanguages(container: AppContainer, account: String?, context: Context): MenuLanguages {
    val server = container.subtitleLanguages.get()
    val settings = container.playbackSettings.now(account, server)
    return MenuLanguages(
        subtitle = settings.preferredSubLang,
        audio = settings.preferredAudioLang,
        server = server,
        tv = deviceLanguage(context.resources.configuration.locales[0]),
    )
}

/** The tracks this TV would take for the title [itemId], as far as they can be
 *  read. */
internal suspend fun ownTracks(container: AppContainer, account: String?, context: Context, itemId: String): ChosenTracks = coroutineScope {
    val info = async { within { container.chinoApi.playInfo(itemId, caps = capsQueryWithEac3(container.playCaps().query), quality = "high") } }
    val sidecars = async { within { container.chinoApi.itemSubtitles(itemId).subtitles } }
    val languages = within { menuLanguages(container, account, context) }
    chosenTracks(info.await(), sidecars.await(), languages)
}

private suspend fun <T : Any> within(read: suspend () -> T): T? = withTimeoutOrNull(TRACKS_WAIT_MS) {
    try {
        read()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }
}

/** The audio and the subtitle that would come on by themselves. What has no
 *  name another device takes is not said, and neither is an audio nobody asked
 *  for: that is the file's own, there too. */
internal fun chosenTracks(info: PlayInfo?, sidecars: List<SidecarSubtitle>?, languages: MenuLanguages?): ChosenTracks {
    if (info == null || languages == null) return ChosenTracks()
    val marked = info.audioTracks.filter { it.original }
    val wanted = normalizeLang(audioLanguageToPlay(languages.audio.orEmpty(), marked.firstOrNull()?.language))
    val original = languages.audio.isNullOrBlank() || languages.audio == "orig"
    val track = (if (original) marked else info.audioTracks).firstOrNull { wanted.isNotEmpty() && normalizeLang(it.language) == wanted }
    val audio = track?.rendition?.takeIf(::fitsAsTrack)
    if (sidecars == null) return ChosenTracks(audio)
    // Without one of the asked for, the file's first plays.
    val spoken = (track ?: info.audioTracks.firstOrNull())?.language
    val menu = remoteSubtitles(sidecars, info.subtitleTracks, languages)
    val on = menu?.let { autoSubtitle(it, spoken, languages.subtitle) }?.let { subtitleName(it.id) }
    return ChosenTracks(audio, on, subtitleSaid = true)
}
