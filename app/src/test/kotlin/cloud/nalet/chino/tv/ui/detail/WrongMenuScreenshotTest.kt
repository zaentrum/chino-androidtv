package cloud.nalet.chino.tv.ui.detail

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.unit.dp
import cloud.nalet.chino.tv.data.WrongShown
import cloud.nalet.chino.tv.data.model.Item
import cloud.nalet.chino.tv.data.model.WrongState
import cloud.nalet.chino.tv.ui.theme.ChinoBg
import cloud.nalet.chino.tv.ui.theme.ChinoTvTheme
import com.dropbox.differ.SimpleImageComparator
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The end of the title row with its menu button, and the menu open under it
 * (6.C31): three small squares, and the focused item with its check.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w960dp-h540dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WrongMenuScreenshotTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun theMenuUnderItsButton() {
        compose.setContent {
            ChinoTvTheme {
                WrongRemote()
                var open by remember { mutableStateOf<WrongMenuTarget?>(null) }
                Box(Modifier.fillMaxSize().background(ChinoBg)) {
                    Box(Modifier.padding(start = 96.dp, top = 96.dp)) {
                        DetailActions(
                            item = Item(id = "m1", title = "Quiet Orchard", kind = "movie"),
                            primaryLabel = "play",
                            canResume = false,
                            inWatchlist = false,
                            liked = false,
                            onPlay = {},
                            onToggleWatchlist = {},
                            onOpenListPicker = {},
                            onToggleLike = {},
                            onToggleWatched = {},
                            onTrailerLaunch = {},
                            onPlayTrailer = {},
                            onWrongMenu = { open = it },
                        )
                    }
                    WrongMenu(open, WrongShown(WrongState.Reported), onPress = {}, onClose = { open = null })
                }
            }
        }
        compose.onNode(hasContentDescription("more for Quiet Orchard") and hasClickAction())
            .performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        val options = RoborazziOptions(
            compareOptions = RoborazziOptions.CompareOptions(
                imageComparator = SimpleImageComparator(maxDistance = 0.02f),
                resultValidator = { it.pixelDifferences <= it.pixelCount * 0.005 },
            ),
        )
        compose.onRoot().captureRoboImage("src/test/screenshots/detail_wrong_menu.png", roborazziOptions = options)
    }
}
