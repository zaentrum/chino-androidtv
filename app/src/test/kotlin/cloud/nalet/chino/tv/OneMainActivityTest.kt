package cloud.nalet.chino.tv

import android.content.ComponentName
import android.content.Context
import android.content.pm.ActivityInfo
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * One MainActivity in the task, however the app is opened again (issue 24):
 * with the standard launch mode an intent other than the one that started
 * the app put a second MainActivity on top of the first, whose player stayed
 * alive underneath. Single task: the app opened again returns to the one it
 * has, on the screen it was on. The app's manifest, as Android reads it.
 */
@RunWith(RobolectricTestRunner::class)
class OneMainActivityTest {
    @Test
    fun `issue 24 MainActivity is launched as a single task`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val info = context.packageManager.getActivityInfo(ComponentName(context, MainActivity::class.java), 0)
        assertEquals(ActivityInfo.LAUNCH_SINGLE_TASK, info.launchMode)
    }
}
