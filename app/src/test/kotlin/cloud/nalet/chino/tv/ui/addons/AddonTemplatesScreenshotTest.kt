package cloud.nalet.chino.tv.ui.addons

import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import cloud.nalet.chino.tv.data.addons.Detail
import cloud.nalet.chino.tv.data.addons.ProgressState
import cloud.nalet.chino.tv.data.addons.Shown
import cloud.nalet.chino.tv.data.addons.StatusState
import cloud.nalet.chino.tv.data.addons.Template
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
 * 19.C16: an addon's templates on a TV, as the spec's figures draw them -
 * cards under the heading that names the addon, facts, rows of cards with
 * the focus on the first (19.10), a list with the focus on its first row
 * (19.13), a page for one thing with the focus on its first action (19.16) -
 * and a page's states: nothing here yet (19.18), couldn't load it, with try
 * again focused, and the grey blocks of what loads. And at a larger text
 * size, a list and a page for one thing: every text follows it. Rendered at
 * the TV's 960 × 540 dp under Robolectric's native graphics, the pictures
 * painted here.
 *
 * The golden images are in src/test/screenshots: recordRoborazziDebug writes
 * them, verifyRoborazziDebug fails when a rendering no longer matches them.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w960dp-h540dp-xhdpi")
class AddonTemplatesScreenshotTest {
    @get:Rule val compose = createComposeRule()

    @Test fun cards() = shot("addons_cards_focused", focusFirst = true) { first ->
        CardsTemplate("requests", "not in the library", TRENDING, ORIGIN, onOpen = {}, first = first)
    }

    @Test fun facts() = shot("addons_facts") {
        FactsTemplate("requests", "about this request", FACTS, now = NOW)
    }

    @Test fun rows() = shot("addons_rows_focused", focusFirst = true) { first ->
        RowsTemplate(ROWS, ORIGIN, onOpen = {}, first = first)
    }

    @Test fun list() = shot("addons_list_focused", focusFirst = true) { first ->
        ListTemplate(ITEMS, ORIGIN, onOpen = {}, onHold = { _, _ -> }, first = first, now = NOW)
    }

    @Test fun detail() = shot("addons_detail_focused", focusFirst = true) { first ->
        DetailTemplate("requests", WING_IT, ORIGIN, onOpen = {}, onAction = {}, first = first, now = NOW)
    }

    // Without an action, the focus starts on the first card of its first section.
    @Test fun detailWithoutActions() = shot("addons_detail_no_actions_focused", focusFirst = true) { first ->
        DetailTemplate("requests", WING_IT.copy(actions = emptyList(), text = ""), ORIGIN, onOpen = {}, onAction = {}, first = first, now = NOW)
    }

    @Test fun empty() = shot("addons_empty") { AddonEmpty("Nobody has asked for a title yet.") }

    @Test fun failedNothingAnswered() = shot("addons_failed_focused") {
        AddonFailed(status = null, addonTitle = "requests", onRetry = {})
    }

    @Test fun failedTheAddonDidnt() = shot("addons_failed_addon_focused") {
        AddonFailed(status = 502, addonTitle = "requests", onRetry = {})
    }

    // The blocks in the shape of what loads: rows of cards, a list's rows, a page for one thing.
    @Test fun blocksOfRows() = shot("addons_blocks_rows") { AddonShown(contribution(Template.Rows), Shown.Blocks, onRetry = {}) }
    @Test fun blocksOfAList() = shot("addons_blocks_list") { AddonShown(contribution(Template.List), Shown.Blocks, onRetry = {}) }
    @Test fun blocksOfAPage() = shot("addons_blocks_detail") { AddonShown(contribution(Template.Detail), Shown.Blocks, onRetry = {}) }

    @Test fun listAtALargerTextSize() = shot("addons_list_large_text", focusFirst = true, fontScale = 1.3f) { first ->
        ListTemplate(ITEMS, ORIGIN, onOpen = {}, onHold = { _, _ -> }, first = first, now = NOW)
    }

    @Test fun detailAtALargerTextSize() = shot("addons_detail_large_text", focusFirst = true, fontScale = 1.3f) { first ->
        DetailTemplate("requests", WING_IT, ORIGIN, onOpen = {}, onAction = {}, first = first, now = NOW)
    }

    @Test fun `19_C21 requests on their way, one in each state`() = shot("addons_progress_list_focused", focusFirst = true) { first ->
        ListTemplate(ON_THEIR_WAY, ORIGIN, onOpen = {}, onHold = { _, _ -> }, first = first, now = NOW)
    }

    @Test fun `19_C21 a page for one thing on its way`() = progressPage(
        "addons_progress_detail_active",
        onItsWay(FETCHING.copy(failed = 0, lastReport = "2026-11-02T11:58:00Z")),
    )

    @Test fun `19_C21 a page for one thing that waits`() = progressPage(
        "addons_progress_detail_waiting",
        onItsWay(FETCHING.copy(state = ProgressState.Waiting, text = "waiting for a source"), "waiting", StatusState.Neutral),
    )

    @Test fun `19_C21 a page for one thing that failed`() = progressPage(
        "addons_progress_detail_failed",
        onItsWay(FETCHING.copy(state = ProgressState.Failed, share = 40.0, done = 9e8, text = "the source went away"), "failed", StatusState.Error),
    )

    @Test fun `19_C21 a page for one thing whose share is not known`() = progressPage(
        "addons_progress_detail_unknown",
        onItsWay(FETCHING.copy(share = null, total = null, left = null)),
    )

    private fun progressPage(name: String, detail: Detail) = shot(name, focusFirst = true) { first ->
        // Room under the button for its focus ring, as a page's gutter leaves.
        DetailTemplate("requests", detail, ORIGIN, onOpen = {}, onAction = {}, modifier = Modifier.padding(bottom = 16.dp), first = first, now = NOW)
    }

    /**
     * Renders [content] in the theme on the page's background, the room a
     * page has beside the rail, its pictures painted; moves the remote's
     * focus to where the template starts it where [focusFirst]; and takes
     * the picture once the ring has settled.
     */
    private fun shot(
        name: String,
        focusFirst: Boolean = false,
        fontScale: Float = 1f,
        content: @Composable (FocusRequester?) -> Unit,
    ) {
        val first = FocusRequester()
        compose.setContent {
            val density = LocalDensity.current
            val context = LocalContext.current
            val pictures = remember(context) { paintedPictures(context) }
            CompositionLocalProvider(
                LocalAddonPictures provides pictures,
                LocalDensity provides Density(density.density, fontScale),
            ) {
                ChinoTvTheme {
                    RemoteInput()
                    Box(Modifier.fillMaxSize().background(ChinoBg).padding(start = 96.dp, top = 24.dp)) {
                        // A page scrolls: what is below the screen's edge is cut, never squeezed.
                        Box(Modifier.width(864.dp).verticalScroll(rememberScrollState())) { content(if (focusFirst) first else null) }
                    }
                }
            }
        }
        compose.waitForIdle()
        if (focusFirst) {
            compose.runOnIdle { first.requestFocus() }
            compose.waitForIdle()
        }
        compose.onRoot().captureRoboImage("src/test/screenshots/$name.png", roborazziOptions = options)
    }

    private companion object {
        val options = RoborazziOptions(
            compareOptions = RoborazziOptions.CompareOptions(
                imageComparator = SimpleImageComparator(maxDistance = 0.02f),
                resultValidator = { it.pixelDifferences <= it.pixelCount * 0.005 },
            ),
        )
    }
}

/** The remote's input: a TV is in keyboard mode, where a clickable takes
 *  focus (Robolectric starts in touch mode). */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun RemoteInput() {
    val inputMode = LocalInputModeManager.current
    LaunchedEffect(Unit) { inputMode.requestInputMode(InputMode.Keyboard) }
}
