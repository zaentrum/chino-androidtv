package cloud.nalet.chino.tv.ui.navigation

import android.content.Context
import android.view.KeyEvent as NativeKeyEvent
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyPress
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.test.core.app.ApplicationProvider
import androidx.tv.material3.Text
import cloud.nalet.chino.tv.data.api.LoadFailure
import cloud.nalet.chino.tv.data.auth.AccountStore
import cloud.nalet.chino.tv.data.auth.Renewal
import cloud.nalet.chino.tv.data.auth.RenewalPauses
import cloud.nalet.chino.tv.ui.addons.AddonFailedSaying
import cloud.nalet.chino.tv.ui.history.FailedLine
import cloud.nalet.chino.tv.ui.player.PlayerStopScreen
import cloud.nalet.chino.tv.ui.player.StopCause
import cloud.nalet.chino.tv.ui.settings.BugReportState
import cloud.nalet.chino.tv.ui.watchlist.RowCouldntLoad
import cloud.nalet.chino.tv.ui.theme.ChinoButton
import cloud.nalet.chino.tv.ui.theme.ChinoTvTheme
import cloud.nalet.chino.tv.ui.theme.LoadError
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException
import kotlin.time.TestTimeSource

/**
 * A person's press never waits out a pause between sign-in renewals (issue
 * 92): OK on the remote, in the app's own [AccountNavHost], whether the
 * control acts as OK goes down or as it is let go - the repeats of a held OK
 * and the keys that move are no press -, and "try again" also as a screen
 * reader presses it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w960dp-h540dp-xhdpi")
class PressAsksAtOnceTest {
    @get:Rule val compose = createComposeRule()

    /** Pauses of a clock that stands: only a press ends one. */
    private val pauses = RenewalPauses(TestTimeSource())

    private fun pause() {
        runBlocking { pauses.renewal { Renewal.NoAnswer(IOException("none")) } }
        assertFalse("no pause runs", sendsNow())
    }

    /** Whether a renewal would be sent now; one that is ends the pause. */
    private fun sendsNow(): Boolean {
        var sent = false
        runBlocking {
            pauses.renewal {
                sent = true
                Renewal.Refused
            }
        }
        return sent
    }

    private val store = AccountStore(
        ApplicationProvider.getApplicationContext<Context>()
            .getSharedPreferences("press-asks-at-once-test", Context.MODE_PRIVATE)
            .also { it.edit().clear().commit() },
    )

    /** [screen] as the app shows it, in its own navigation. */
    private fun show(screen: @Composable () -> Unit) {
        val boot = store.snapshotBlocking()
        compose.setContent {
            Remote()
            ChinoTvTheme {
                AccountNavHost(rememberNavController(), store, boot, startDestination = "screen", forgetAccount = {}) {
                    composable("screen") { screen() }
                }
            }
        }
        compose.waitForIdle()
    }

    /** The remote's input: a TV is in keyboard mode. */
    @OptIn(ExperimentalComposeUiApi::class)
    @Composable
    private fun Remote() {
        val inputMode = LocalInputModeManager.current
        LaunchedEffect(Unit) { inputMode.requestInputMode(InputMode.Keyboard) }
    }

    @Composable
    private fun Focused(modifier: Modifier) {
        val focus = remember { FocusRequester() }
        Box(modifier = Modifier.size(100.dp).focusRequester(focus).then(modifier))
        LaunchedEffect(Unit) { focus.requestFocus() }
    }

    private fun key(action: Int, code: Int = NativeKeyEvent.KEYCODE_DPAD_CENTER, repeat: Int = 0) {
        compose.onRoot().performKeyPress(KeyEvent(NativeKeyEvent(0L, 0L, action, code, repeat)))
        compose.waitForIdle()
    }

    @Test
    fun `issue 92 a press on a control that acts as OK is let go is asked at once`() {
        val asked = mutableListOf<Boolean>()
        show {
            val focus = remember { FocusRequester() }
            // The app's button: it acts as OK is let go.
            ChinoButton(onClick = { asked += sendsNow() }, modifier = Modifier.focusRequester(focus)) { Text("title") }
            LaunchedEffect(Unit) { focus.requestFocus() }
        }
        pause()
        key(NativeKeyEvent.ACTION_DOWN)
        // A renewal that went out while the key was held, and got no answer.
        sendsNow()
        pause()
        key(NativeKeyEvent.ACTION_UP)
        assertEquals(listOf(true), asked)
    }

    @Test
    fun `issue 92 a press on a control that acts as OK goes down is asked at once, its repeats and the keys that move are none`() {
        val asked = mutableListOf<Boolean>()
        show {
            Focused(
                Modifier.onKeyEvent { e ->
                    val acts = e.type == KeyEventType.KeyDown && e.nativeKeyEvent.repeatCount == 0 &&
                        e.nativeKeyEvent.keyCode == NativeKeyEvent.KEYCODE_DPAD_CENTER
                    if (acts) asked += sendsNow()
                    acts
                }.focusable(),
            )
        }
        pause()
        key(NativeKeyEvent.ACTION_DOWN)
        assertEquals(listOf(true), asked)
        pause()
        key(NativeKeyEvent.ACTION_DOWN, repeat = 1)
        key(NativeKeyEvent.ACTION_DOWN, repeat = 2)
        assertFalse("a held OK counted as presses", sendsNow())
        for (code in listOf(NativeKeyEvent.KEYCODE_DPAD_LEFT, NativeKeyEvent.KEYCODE_DPAD_DOWN, NativeKeyEvent.KEYCODE_BACK)) {
            key(NativeKeyEvent.ACTION_DOWN, code)
            key(NativeKeyEvent.ACTION_UP, code)
            assertFalse("key $code counted as a press", sendsNow())
        }
    }

    @Test
    fun `issue 92 Enter, numpad Enter and Space are presses too`() {
        show { Focused(Modifier.focusable()) }
        for (code in listOf(NativeKeyEvent.KEYCODE_ENTER, NativeKeyEvent.KEYCODE_NUMPAD_ENTER, NativeKeyEvent.KEYCODE_SPACE)) {
            pause()
            key(NativeKeyEvent.ACTION_DOWN, code)
            assertTrue("key $code going down is no press", sendsNow())
            pause()
            key(NativeKeyEvent.ACTION_UP, code)
            assertTrue("key $code let go is no press", sendsNow())
        }
    }

    @Test
    fun `issue 92 a release the screen never gets is no press`() {
        val boot = store.snapshotBlocking()
        var there = false
        compose.setContent {
            Remote()
            ChinoTvTheme {
                val nav = rememberNavController()
                AccountNavHost(nav, store, boot, startDestination = "screen", forgetAccount = {}) {
                    composable("screen") {
                        Focused(
                            Modifier.onKeyEvent { e ->
                                if (e.type == KeyEventType.KeyDown) nav.navigate("opened")
                                true
                            }.focusable(),
                        )
                    }
                    composable("opened") {
                        there = true
                        Focused(Modifier.focusable())
                    }
                }
            }
        }
        compose.waitForIdle()
        key(NativeKeyEvent.ACTION_DOWN)
        assertTrue("the screen the press opens", there)
        pause()
        key(NativeKeyEvent.ACTION_UP)
        assertFalse("the dropped release counted as a press", sendsNow())
    }

    @Test
    fun `issue 92 try again says its press also without a key`() {
        var tried = 0
        var shown by mutableStateOf(0)
        val connection = LoadFailure(LoadFailure.Kind.Connection, "")
        show {
            when (shown) {
                0 -> LoadError("couldn't load", connection, onRetry = { tried++ })
                1 -> AddonFailedSaying("can't reach the server", onRetry = { tried++ })
                2 -> PlayerStopScreen(
                    StopCause.NoAnswer, details = null, onTryAgain = { tried++ }, onBack = {},
                    report = BugReportState.Idle, onReport = null,
                )
                3 -> RowCouldntLoad(connection, onRetry = { tried++ }, onFocusLeft = {})
                else -> FailedLine("couldn't load", connection, onRetry = { tried++ })
            }
        }
        for (screen in 0..4) {
            shown = screen
            compose.waitForIdle()
            pause()
            compose.onNode(hasText("try again") and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
            compose.waitForIdle()
            assertEquals(screen + 1, tried)
            assertTrue("screen $screen", sendsNow())
        }
    }
}
