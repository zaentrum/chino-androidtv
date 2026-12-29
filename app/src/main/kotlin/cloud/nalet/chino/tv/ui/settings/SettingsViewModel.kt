package cloud.nalet.chino.tv.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import cloud.nalet.chino.tv.data.AccountSettings
import cloud.nalet.chino.tv.data.AppContainer
import cloud.nalet.chino.tv.data.AppSettings
import cloud.nalet.chino.tv.data.HomeRow
import cloud.nalet.chino.tv.data.PlaybackChoices
import cloud.nalet.chino.tv.data.PlaybackSettings
import cloud.nalet.chino.tv.data.RefusedChange
import cloud.nalet.chino.tv.data.SettingsStore
import cloud.nalet.chino.tv.data.api.LoadFailure
import cloud.nalet.chino.tv.data.api.loadFailureOf
import cloud.nalet.chino.tv.data.sentAudio
import cloud.nalet.chino.tv.data.sentSubtitles
import cloud.nalet.chino.tv.data.telemetry.Telemetry
import cloud.nalet.chino.tv.feedback.BugReporter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

internal const val REPORT_NOT_SENT = "Couldn't send the report."

internal const val REPORTING_OFF =
    "Bug reporting is switched off on this server, so this report can't be sent."

/** Lifecycle of the manual "report a bug" submit — drives the inline
 *  panel body: category rows (Idle/Failed), a sending line, or the filed-
 *  ticket confirmation with the server-side ticket id. */
sealed interface BugReportState {
    data object Idle : BugReportState
    data object Sending : BugReportState
    data class Filed(val id: Long, val duplicate: Boolean) : BugReportState
    data class Failed(
        val message: String,
        /** Why, where a sentence by cause follows [message]. */
        val failure: LoadFailure? = null,
    ) : BugReportState
}

/**
 * Separate movies and shows as settings show it (sections 16.4.7 and 16.8 of
 * the specification): [shown] is the choice on the switch - the account's,
 * the one last known on this device while it is read or where that read
 * failed, or the one being saved - and null leaves the watchlist group out,
 * where the server doesn't fill lists by kind. The switch is busy while the
 * choice is [saving] or [reading]. [failure] says why the last save failed,
 * until the switch is used again.
 */
data class ListsByKindSetting(
    val shown: Boolean? = null,
    val saving: Boolean = false,
    val reading: Boolean = false,
    val failure: LoadFailure? = null,
) {
    /** Busy: the switch shows its choice and takes no press. */
    val busy: Boolean get() = saving || reading
}

/** The watchlist group as [offered], [held], [reading], [saving] and the
 *  last save's [failure] make it: left out where it isn't offered or nothing
 *  is held for the account. */
private fun listsByKindShown(
    offered: Boolean,
    held: Boolean?,
    reading: Boolean,
    saving: Boolean?,
    failure: LoadFailure?,
): ListsByKindSetting =
    if (!offered || held == null) ListsByKindSetting()
    else ListsByKindSetting(
        shown = saving ?: held,
        saving = saving != null,
        reading = reading && saving == null,
        failure = failure.takeIf { saving == null },
    )

/**
 * The home group as settings show it (change 16.C28): the ids of the rows
 * switched off - [hidden], the account's with the changes on their way, or
 * the one last known on this device while it is read - and null leaves the
 * group out, where it isn't offered or nothing is held for the account. The
 * switches are busy while the choice is [reading]; [failure] says why the
 * last save failed, until a switch is used again.
 */
data class HomeRowsSetting(
    val hidden: Set<String>? = null,
    val reading: Boolean = false,
    val failure: LoadFailure? = null,
) {
    /** Busy: the switches show their choice and take no press. */
    val busy: Boolean get() = reading

    fun shown(row: HomeRow): Boolean = hidden?.let { row.id !in it } ?: true
}

class SettingsViewModel(
    private val store: SettingsStore,
    private val telemetry: Telemetry,
    private val bugReporter: BugReporter,
    /** Connected-server host stamped onto manual reports (the static context
     *  already carries the app version / flavor / device fields). */
    private val serverHost: String?,
    /** Whether the server takes bug reports ([cloud.nalet.chino.tv.data.ServerFeatures]). */
    private val takesReports: suspend () -> Boolean = { false },
    /** The server's subtitle languages ([cloud.nalet.chino.tv.data.SubtitleLanguages]). */
    private val subtitleLanguages: suspend () -> List<String> = { emptyList() },
    /** Whether the server keeps Separate movies and shows and fills a list by
     *  kind ([cloud.nalet.chino.tv.data.ServerFeatures.watchlistKinds]),
     *  asked where it hasn't answered yet; where that fails, as it said
     *  before. */
    private val kindsOffered: suspend () -> Boolean,
    /** The same as far as is known, asking nothing - the server's answer,
     *  or what it said before, kept on this device
     *  ([cloud.nalet.chino.tv.data.ServerFeatures.watchlistKindsNow]): what
     *  the page's first frame shows. */
    private val kindsOfferedNow: () -> Boolean,
    /** The settings the active account keeps on the server. */
    private val accountSettings: AccountSettings,
    /** Whether the server keeps the home rows' choice (features.home_rows,
     *  change 16.C28), asked where it hasn't answered yet; where that fails,
     *  as it said before. */
    private val homeRowsOffered: suspend () -> Boolean = { false },
    /** The same as far as is known, asking nothing. */
    private val homeRowsOfferedNow: () -> Boolean = { false },
    /** The settings the account keeps (change 16.C34); null goes by the TV's
     *  own [store] alone. */
    private val playback: PlaybackSettings? = null,
    /** Whether the server has a person's own devices (features.devices,
     *  change 14.C16), asked where it hasn't said yet. */
    private val devicesOffered: suspend () -> Boolean = { false },
    /** The same as far as is known, asking nothing. */
    private val devicesOfferedNow: () -> Boolean = { false },
) : ViewModel() {
    init { telemetry.event("screen_view", extra = mapOf("screen" to "settings")) }

    /** Whether the watchlist group is offered: as far as is known when the
     *  page opens - the server's answer, or what it said before, kept on
     *  this device - then as it answers. */
    private val kindsAvailable = MutableStateFlow(kindsOfferedNow())

    /** Whether the home group is offered, as [kindsAvailable] is known. */
    private val homeAvailable = MutableStateFlow(homeRowsOfferedNow())

    /** The read the page makes as it opens is still out: the switch is busy
     *  from the first frame until it has answered. */
    private val kindsOpening = MutableStateFlow(true)

    /** The choice being saved, while it is. */
    private val kindsSaving = MutableStateFlow<Boolean?>(null)
    private val kindsFailure = MutableStateFlow<LoadFailure?>(null)

    /** Separate movies and shows, as the watchlist group shows it: from the
     *  first frame what is known already - whether the server fills lists
     *  by kind, as it answered or said before, and the choice the account
     *  settings hold - then as each answers. */
    val listsByKind: StateFlow<ListsByKindSetting> = combine(
        kindsAvailable,
        accountSettings.watchlistByKind,
        combine(accountSettings.reading, kindsOpening) { reading, opening -> reading || opening },
        kindsSaving,
        kindsFailure,
    ) { offered, held, reading, saving, failure ->
        listsByKindShown(offered, held, reading, saving, failure)
    }.stateIn(
        viewModelScope,
        SharingStarted.Eagerly,
        listsByKindShown(kindsAvailable.value, accountSettings.watchlistByKind.value, true, null, null),
    )

    private val homeFailure = MutableStateFlow<LoadFailure?>(null)

    /** The home group (change 16.C28), from the first frame what is known
     *  already - the rows switched off as last known on this device - then as
     *  the read and a save answer. */
    val homeRows: StateFlow<HomeRowsSetting> = combine(
        combine(homeAvailable, accountSettings.homeRowsHidden) { offered, held -> held.takeIf { offered } },
        combine(accountSettings.reading, kindsOpening) { reading, opening -> reading || opening },
        homeFailure,
    ) { held, reading, failure ->
        HomeRowsSetting(held, reading, failure).takeIf { held != null } ?: HomeRowsSetting()
    }.stateIn(
        viewModelScope,
        SharingStarted.Eagerly,
        accountSettings.homeRowsHidden.value.takeIf { homeAvailable.value }
            ?.let { HomeRowsSetting(it, reading = true) } ?: HomeRowsSetting(),
    )

    init {
        viewModelScope.launch {
            if (kindsAvailable.value || homeAvailable.value) {
                // Known as offered: the choice is read again at once - it may
                // have been changed on another device - beside asking the
                // server where it hasn't answered.
                launch { kindsAvailable.value = kindsOffered() }
                launch { homeAvailable.value = homeRowsOffered() }
                try {
                    accountSettings.watchlistByKind(fresh = true)
                } finally {
                    kindsOpening.value = false
                }
            } else {
                try {
                    if (kindsOffered()) kindsAvailable.value = true
                    if (homeRowsOffered()) homeAvailable.value = true
                    // Read again: it may have been changed on another device.
                    if (kindsAvailable.value || homeAvailable.value) accountSettings.watchlistByKind(fresh = true)
                } finally {
                    kindsOpening.value = false
                }
            }
        }
    }

    /** The switch pressed: [on] saved for the account whose choice it shows.
     *  A press while the choice is saved or read does nothing; a press after
     *  another account was chosen sends nothing. The save runs on the
     *  account settings' own scope: leaving the page doesn't stop it. */
    fun setListsByKind(on: Boolean) {
        if (kindsSaving.value != null || kindsOpening.value) return
        val under = accountSettings.pressedUnder() ?: return
        telemetry.event("setting_change", extra = mapOf("key" to "watchlistByKind", "value" to on.toString()))
        // The banner of a save before goes as the switch is used again.
        kindsFailure.value = null
        kindsSaving.value = on
        val save = accountSettings.saveWatchlistByKind(on, under)
        viewModelScope.launch {
            kindsFailure.value = try {
                save.await()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                loadFailureOf(e)
            }
            kindsSaving.value = null
        }
    }

    /** A home row's switch pressed: [row] shown or not, at once on the page
     *  and on home, and saved for the account whose choice it shows - that
     *  row alone, after the changes made before it. A press while the choice
     *  is read does nothing. Where the save fails the switch goes back to
     *  the choice last saved, and says so until a switch is used again. */
    fun setHomeRow(row: HomeRow, shown: Boolean) {
        if (kindsOpening.value) return
        val under = accountSettings.pressedUnder() ?: return
        telemetry.event("setting_change", extra = mapOf("key" to "homeRow.${row.id}", "value" to shown.toString()))
        homeFailure.value = null
        val save = accountSettings.saveHomeRow(row.id, hidden = !shown, under = under)
        viewModelScope.launch {
            val failure = try {
                save.await()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                loadFailureOf(e)
            }
            if (failure != null) homeFailure.value = failure
        }
    }

    private val devicesAvailable = MutableStateFlow(devicesOfferedNow())

    /** Show on my other devices, as this TV keeps it (change 14.C16); null
     *  leaves the devices group out, where the server has no such thing. */
    val devicesShown: StateFlow<Boolean?> =
        combine(devicesAvailable, store.shownOnDevices) { offered, shown -> shown.takeIf { offered } }
            .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    init {
        viewModelScope.launch { if (!devicesAvailable.value) devicesAvailable.value = devicesOffered() }
    }

    /** The switch pressed. The connection says it and connects anew. */
    fun setShownOnDevices(on: Boolean) {
        telemetry.event("setting_change", extra = mapOf("key" to "shownOnDevices", "value" to on.toString()))
        viewModelScope.launch { store.setShownOnDevices(on) }
    }

    private val _reportsTaken = MutableStateFlow(false)

    /** Whether the server takes bug reports: the Feedback section shows only
     *  then, as its line promises them a recipient. */
    val reportsTaken: StateFlow<Boolean> = _reportsTaken.asStateFlow()

    init { viewModelScope.launch { _reportsTaken.value = takesReports() } }

    private val _serverSubtitleLanguages = MutableStateFlow<List<String>>(emptyList())

    /** The subtitle languages the server names, its order: what the subtitle
     *  setting offers (LanguageChoices.kt); none - every language - until it
     *  has answered, and from a server that names none. */
    val serverSubtitleLanguages: StateFlow<List<String>> = _serverSubtitleLanguages.asStateFlow()

    init {
        viewModelScope.launch {
            _serverSubtitleLanguages.value = runCatching { subtitleLanguages() }.getOrDefault(emptyList())
        }
    }
    /** The account whose settings the page shows: a press is its. */
    private var shownFor: String? = null

    /** The settings that apply for the active account: another account chosen
     *  brings its own. */
    val state: StateFlow<AppSettings> = (
        playback?.active?.map { (account, settings) -> settings.also { shownFor = account } } ?: store.flow
        ).stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = AppSettings(),
    )

    /** The setting whose change the server refused for the account shown,
     *  until it changes a setting again (section 16.8). */
    val refused: StateFlow<RefusedChange?> = (
        playback?.let { combine(it.refused, it.active) { all, (account, _) -> all[account] } } ?: flowOf(null)
        ).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    // Opened: they may have been changed on another device.
    init { playback?.refresh() }

    /** [change] as the account's, where the server keeps it; else the TV's
     *  own, by [own]. */
    private fun keep(change: PlaybackChoices, own: suspend () -> Unit) {
        if (playback?.change(shownFor, change) == true) return
        viewModelScope.launch { own() }
    }

    private val _bugReport = MutableStateFlow<BugReportState>(BugReportState.Idle)
    val bugReport: StateFlow<BugReportState> = _bugReport.asStateFlow()

    /**
     * Files a canned-category manual report through BugReporter.reportManual
     * (errors PROPAGATE there, unlike auto reports) and maps the outcome onto
     * [bugReport]: Filed carries the ticket id + duplicate flag, Failed what
     * to say: a server that has stopped taking reports (503), else that it
     * couldn't be sent and the cause. No free text on TV - the category
     * doubles as the ticket title.
     */
    fun fileBugReport(category: String) {
        if (_bugReport.value is BugReportState.Sending) return
        telemetry.event("bug_report_manual", extra = mapOf("category" to category))
        _bugReport.value = BugReportState.Sending
        viewModelScope.launch {
            _bugReport.value = try {
                val resp = bugReporter.reportManual(
                    title = category,
                    description = "$category (reported from TV settings)",
                    context = mapOf("screen" to "settings"),
                )
                BugReportState.Filed(id = resp.id, duplicate = resp.duplicate)
            } catch (e: Exception) {
                if ((e as? retrofit2.HttpException)?.code() == 503) BugReportState.Failed(REPORTING_OFF)
                else BugReportState.Failed(REPORT_NOT_SENT, loadFailureOf(e))
            }
        }
    }

    /** Back to the category rows — called when the panel (re)opens so a stale
     *  Filed/Failed body from the previous report doesn't flash. */
    fun resetBugReport() { _bugReport.value = BugReportState.Idle }

    fun setAutoSkipIntro(v: Boolean) {
        telemetry.event("setting_change", extra = mapOf("key" to "autoSkipIntro", "value" to v.toString()))
        keep(PlaybackChoices(skipIntro = v)) { store.setAutoSkipIntro(v) }
    }
    fun setAutoPlayNext(v: Boolean) {
        telemetry.event("setting_change", extra = mapOf("key" to "autoPlayNext", "value" to v.toString()))
        keep(PlaybackChoices(playNext = v)) { store.setAutoPlayNext(v) }
    }
    fun setCountdownSec(v: Int) {
        telemetry.event("setting_change", extra = mapOf("key" to "countdownSec", "value" to v.toString()))
        keep(PlaybackChoices(countdown = v.coerceIn(1, 15))) { store.setCountdownSec(v) }
    }
    fun setPreferredSubLang(v: String) {
        telemetry.event("setting_change", extra = mapOf("key" to "preferredSubLang", "value" to v))
        keep(PlaybackChoices(subtitles = sentSubtitles(v))) { store.setPreferredSubLang(v) }
    }
    fun setPreferredAudioLang(v: String) {
        telemetry.event("setting_change", extra = mapOf("key" to "preferredAudioLang", "value" to v))
        keep(PlaybackChoices(audio = sentAudio(v))) { store.setPreferredAudioLang(v) }
    }

    companion object {
        fun factory(container: AppContainer) = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                SettingsViewModel(
                    container.settings,
                    container.telemetry,
                    container.bugReporter,
                    // Same host derivation the NavHost uses for the Server row.
                    serverHost = container.serverConfig.baseUrl
                        .substringAfter("://")
                        .substringBefore("/")
                        .takeIf { it.isNotBlank() },
                    takesReports = container.serverFeatures::feedback,
                    subtitleLanguages = container.subtitleLanguages::get,
                    kindsOffered = container.serverFeatures::watchlistKinds,
                    kindsOfferedNow = container.serverFeatures::watchlistKindsNow,
                    homeRowsOffered = container.serverFeatures::homeRows,
                    homeRowsOfferedNow = container.serverFeatures::homeRowsNow,
                    accountSettings = container.accountSettings,
                    playback = container.playbackSettings,
                    devicesOffered = { container.serverFeatures.devices() == true },
                    devicesOfferedNow = { container.serverFeatures.devicesNow.value },
                ) as T
        }
    }
}
