package cloud.nalet.chino.tv.data

import android.app.Application
import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import cloud.nalet.chino.tv.data.auth.AccountStore
import cloud.nalet.chino.tv.ui.detail.DetailViewModel
import cloud.nalet.chino.tv.ui.history.HistoryViewModel
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The pages the app builds hear the server through its one [ServerFeatures]:
 * what one page has been told the others know, and a press asks nothing.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class SharedServerFeaturesTest {
    private val ctx = ApplicationProvider.getApplicationContext<Context>()
    private val server = LocalServer { _, _ -> null }

    private val container: AppContainer by lazy {
        runBlocking {
            ServerConfigStore(ctx).save(ServerConfig(baseUrl = "${server.origin}/api/", issuer = "${server.origin}/realms/test", clientId = "chino-tv"))
        }
        AppContainer(
            ctx,
            AccountStore(ctx.getSharedPreferences("shared-features-accounts", Context.MODE_PRIVATE)),
        )
    }

    @After
    fun stop() = server.stop()

    /** The [ServerFeatures] [page] was handed. */
    private fun heardThrough(page: ViewModel): Any? {
        page.viewModelScope.cancel()
        return page.javaClass.getDeclaredField("features").apply { isAccessible = true }.get(page)
    }

    @Test
    fun `the title page is handed the app's`() {
        val page = DetailViewModel.factory(container, "m1").create(DetailViewModel::class.java)
        assertSame(container.serverFeatures, heardThrough(page))
    }

    @Test
    fun `the history is handed the app's`() {
        val page = HistoryViewModel.factory(container).create(HistoryViewModel::class.java)
        assertSame(container.serverFeatures, heardThrough(page))
    }
}
