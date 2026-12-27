package cloud.nalet.chino.tv.ui.settings

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.input.key.Key
import cloud.nalet.chino.tv.ui.theme.ChinoTvTheme
import cloud.nalet.chino.tv.ui.theme.ShellScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The privacy policy on a TV (section 16.4.6, change 16.C8): the whole text
 *  and the address, scrolled with the remote. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w960dp-h540dp-xhdpi")
@OptIn(ExperimentalTestApi::class)
class PrivacyScreenTest {
    @get:Rule val compose = createComposeRule()

    private fun exists(text: String) = compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()

    private fun scrolled() = compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange))
        .fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()

    @Test
    fun `16_C8 the screen shows the policy and the address it is published at, and DOWN and UP scroll it`() {
        compose.setContent { ChinoTvTheme { ShellScreen { PrivacyScreen() } } }
        compose.waitForIdle()
        assertTrue(exists("privacy policy"))
        assertTrue(exists("https://zaentrum.github.io/docs/privacy/"))
        assertTrue(exists("Who holds your data"))
        assertTrue(exists("Contact"))
        assertEquals(0f, scrolled())
        fun press(key: Key) {
            compose.onRoot().performKeyInput { pressKey(key) }
            compose.waitForIdle()
        }
        press(Key.DirectionDown)
        assertTrue(scrolled() > 0f)
        press(Key.DirectionUp)
        assertEquals(0f, scrolled())
    }

    @Test
    fun `the policy's lines are read as headings, items, table lines and paragraphs`() {
        assertEquals(
            listOf(
                PolicyBlock.Heading(2, "Head"),
                PolicyBlock.Paragraph("Text."),
                PolicyBlock.Item("One"),
                PolicyBlock.Line(listOf("To", "What"), head = true),
                PolicyBlock.Line(listOf("a", "b"), head = false),
            ),
            policyBlocks("## Head\n\nText.\n- One\n| To | What |\n|---|---|\n| a | b |\n"),
        )
    }
}
