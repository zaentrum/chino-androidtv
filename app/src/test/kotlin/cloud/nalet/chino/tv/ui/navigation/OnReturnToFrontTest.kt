package cloud.nalet.chino.tv.ui.navigation

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class OnReturnToFrontTest {
    @get:Rule val compose = createComposeRule()

    private val owner = object : LifecycleOwner {
        val registry = LifecycleRegistry(this)
        override val lifecycle: Lifecycle get() = registry
    }

    @Test
    fun `it runs at the start and at each return to the front`() {
        var runs = 0
        compose.runOnUiThread { owner.registry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE) }
        compose.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides owner) { OnReturnToFront { runs++ } }
        }
        fun event(e: Lifecycle.Event) = compose.runOnIdle { owner.registry.handleLifecycleEvent(e) }
        event(Lifecycle.Event.ON_START)
        event(Lifecycle.Event.ON_RESUME)
        compose.runOnIdle { assertEquals(1, runs) }
        event(Lifecycle.Event.ON_PAUSE)
        event(Lifecycle.Event.ON_STOP)
        event(Lifecycle.Event.ON_START)
        compose.runOnIdle { assertEquals(2, runs) }
    }
}
