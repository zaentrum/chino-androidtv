package cloud.nalet.chino.tv.ui.library

import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import cloud.nalet.chino.tv.data.UserFlagsRepository
import cloud.nalet.chino.tv.data.api.ChinoApi
import cloud.nalet.chino.tv.data.api.ContinueWatchingResponse
import cloud.nalet.chino.tv.data.api.GenresResponse
import cloud.nalet.chino.tv.data.api.StreamTokenResponse
import cloud.nalet.chino.tv.data.auth.ActiveChoice
import cloud.nalet.chino.tv.data.auth.StreamTokenManager
import cloud.nalet.chino.tv.data.model.Item
import cloud.nalet.chino.tv.data.model.ItemsPage
import cloud.nalet.chino.tv.data.telemetry.Telemetry
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The account's choice of rows is read again as home opens and as the app
 *  comes back to the front (section 16.4.8 of the specification). */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w960dp-h540dp-xhdpi")
class HomeRowsRefreshTest {
    private var refreshed = 0

    private val api = java.lang.reflect.Proxy.newProxyInstance(
        ChinoApi::class.java.classLoader, arrayOf(ChinoApi::class.java),
    ) { _, method, _ ->
        when (method.name) {
            "listItems" -> ItemsPage(listOf(Item(id = "m2", title = "Paper Station", kind = "movie", year = 2019)))
            "listGenres" -> GenresResponse()
            "getItem" -> Item(id = "m2", title = "Paper Station", kind = "movie", year = 2019)
            "continueWatching" -> ContinueWatchingResponse(emptyList())
            "mintStreamToken" -> StreamTokenResponse(token = "t")
            "hashCode" -> 0
            "equals" -> false
            "toString" -> "the server"
            else -> throw java.io.IOException("not asked here")
        }
    } as ChinoApi

    private fun waitUntil(done: () -> Boolean) {
        val until = System.currentTimeMillis() + 5_000
        while (!done()) {
            check(System.currentTimeMillis() < until) { "never came" }
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
    }

    @Test
    fun `16_C28 the choice of rows is read as home opens and again each time the app comes back to the front`() {
        val ctx = ApplicationProvider.getApplicationContext<android.app.Application>()
        val vm = LibraryViewModel(
            api = api,
            streamTokens = StreamTokenManager(api) { ActiveChoice("viewer", 0) },
            telemetry = Telemetry(ctx) { null },
            baseUrl = "https://media.test/api",
            userFlags = UserFlagsRepository(api, activeChanges = { 0 }) { ActiveChoice("viewer", 0) },
            openedFor = { "viewer" },
            refreshHiddenRows = { refreshed++ },
        )
        waitUntil { refreshed == 1 }
        // The screen's first resume is the opening's.
        vm.onScreenResumed()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, refreshed)
        vm.onScreenResumed()
        waitUntil { refreshed == 2 }
        vm.onScreenResumed()
        waitUntil { refreshed == 3 }
    }
}
