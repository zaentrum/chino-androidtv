package cloud.nalet.chino.tv.data

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import cloud.nalet.chino.tv.data.auth.AccountStore
import cloud.nalet.chino.tv.data.model.WrongSaid
import cloud.nalet.chino.tv.data.model.WrongState
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** An account that leaves the TV takes what it said of titles with it
 *  (6.C31), as the app's graph wires it. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class WrongTitlesWiringTest {
    private val ctx = ApplicationProvider.getApplicationContext<Context>()

    private val accounts = AccountStore(
        ctx.getSharedPreferences("wrong-wiring-accounts", Context.MODE_PRIVATE).also { it.edit().clear().commit() },
    )

    @Test
    fun `an account forgotten takes what it said with it, and no other's`() {
        runBlocking {
            ServerConfigStore(ctx).save(
                ServerConfig(baseUrl = "http://media.test/api/", issuer = "http://media.test/realms/test", clientId = "chino-tv"),
            )
        }
        val c = AppContainer(ctx, accounts)
        val titles = c.wrongTitles
        for (account in listOf("anna", "ben")) {
            titles.read(account, "m1", WrongSaid.Says(WrongState.Reported), titles.mark())
        }

        c.forgetAccount("anna")

        assertEquals(listOf(WrongKey("ben", "m1")), titles.shown.value.keys.toList())
    }
}
