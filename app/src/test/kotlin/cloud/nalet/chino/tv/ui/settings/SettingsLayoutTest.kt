package cloud.nalet.chino.tv.ui.settings

import androidx.compose.ui.test.hasContentDescription
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import cloud.nalet.chino.tv.ui.theme.ChinoButton
import cloud.nalet.chino.tv.ui.theme.ChinoTvTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Settings' controls share one left edge, and a group's buttons stand
 *  the control gap apart (the TV's dp): 12 dp past a focused one's grown
 *  ring (RingRoomTest). */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w960dp-h540dp-xhdpi")
class SettingsLayoutTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun `a group's buttons start where its rows' names do, the control gap apart, and a select's box there too`() {
        compose.setContent {
            ChinoTvTheme {
                Column(Modifier.width(1000.dp)) {
                    Section(title = "language") { SelectSetting(label = "Audio", value = "Original", onOpen = {}) }
                    Section(title = "binge watching") { SwitchRow(label = "Auto-skip intros", value = true, onChange = {}) }
                    Section(title = "server") {
                        SettingButtons {
                            ChinoButton(onClick = {}) { Text("change server") }
                            ChinoButton(onClick = {}) { Text("report a bug") }
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        fun bounds(text: String) =
            compose.onNode(hasText(text), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        fun button(text: String) = compose.onNode(hasText(text) and hasClickAction()).fetchSemanticsNode().boundsInRoot
        val box = compose.onNode(hasContentDescription("Audio")).fetchSemanticsNode().boundsInRoot
        val first = button("change server")
        val second = button("report a bug")
        // One left edge: px are 2 a TV dp.
        assertEquals(bounds("Auto-skip intros").left, first.left, 1f)
        assertEquals(box.left, first.left, 1f)
        assertEquals(22.25f, (second.left - first.right) / 2f, 0.5f)
    }
}
