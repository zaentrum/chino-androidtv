package cloud.nalet.chino.tv.ui.profile

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import cloud.nalet.chino.tv.data.AppContainer
import cloud.nalet.chino.tv.data.telemetry.Telemetry

/**
 * Backs the TV account page. The watch history left it for a page of its own
 * (change 16.C29, [cloud.nalet.chino.tv.ui.history.HistoryViewModel]); what is
 * left here is the screen view. Identity (name/email) is rendered by the
 * screen from the active [cloud.nalet.chino.tv.data.auth.Account] the NavHost
 * already threads into every shell.
 */
class ProfileViewModel(telemetry: Telemetry) : ViewModel() {
    init {
        telemetry.event("screen_view", extra = mapOf("screen" to "profile"))
    }

    companion object {
        fun factory(container: AppContainer) = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                ProfileViewModel(telemetry = container.telemetry) as T
        }
    }
}
