package cloud.nalet.chino.tv.ui.devices

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.drawable.BitmapDrawable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.core.app.ApplicationProvider
import cloud.nalet.chino.tv.data.api.Segment
import cloud.nalet.chino.tv.data.auth.Account
import cloud.nalet.chino.tv.data.devices.DevicePlaying
import cloud.nalet.chino.tv.data.devices.Known
import cloud.nalet.chino.tv.data.devices.OtherDevice
import cloud.nalet.chino.tv.data.devices.RemoteState
import cloud.nalet.chino.tv.ui.library.TvTopBar
import cloud.nalet.chino.tv.ui.theme.ChinoBg
import cloud.nalet.chino.tv.ui.theme.ChinoTvTheme
import coil.Coil
import coil.ImageLoader
import coil.annotation.ExperimentalCoilApi
import coil.test.FakeImageLoaderEngine
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The two figures of the TV as a remote (specification 14.7.5): the button in
 * the frame (figure 14.18) and the full controls (figure 14.19).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w960dp-h540dp-xhdpi")
class RemoteScreenshotTest {
    @get:Rule val compose = createComposeRule()

    private val options = RoborazziOptions(compareOptions = RoborazziOptions.CompareOptions(changeThreshold = 0.005F))

    @OptIn(ExperimentalCoilApi::class)
    @Before
    fun artwork() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val bitmap = Bitmap.createBitmap(440, 660, Bitmap.Config.ARGB_8888)
        val paint = Paint().apply {
            shader = LinearGradient(0f, 0f, 440f, 660f, 0xFF2F6FB5.toInt(), 0xFFC98A2E.toInt(), Shader.TileMode.CLAMP)
        }
        Canvas(bitmap).drawRect(0f, 0f, 440f, 660f, paint)
        val engine = FakeImageLoaderEngine.Builder().default(BitmapDrawable(context.resources, bitmap)).build()
        Coil.setImageLoader(ImageLoader.Builder(context).components { add(engine) }.build())
    }

    @After
    fun noArtwork() = Coil.reset()

    private val playing = DevicePlaying(
        session = "s", itemId = "e3", title = "Quiet Orchard", code = "S01E03", state = "playing", positionSec = 1043.0,
        ageMs = 0.0, durationSec = 2483.0, volume = 80.0, muted = false, part = "intro",
    )

    private val bedroom = OtherDevice(
        ref = "d_bed", name = "Bedroom TV", kind = "tv", playing = playing,
        can = listOf("play", "pause", "seek", "back", "forward", "previous", "next", "stop", "skip", "audio", "subtitles", "volume"),
    )

    private val title = RemoteTitle(
        episodeName = "Alone in the Night",
        segments = listOf(Segment("intro", 990_000, 1_080_000), Segment("credits", 2_380_000, 2_483_000)),
        hasPrevious = true,
        hasNext = true,
        audio = listOf(AudioRow("a0", "English", null), AudioRow("a1", "German", null)),
    )

    private fun shot(name: String, content: @Composable () -> Unit) {
        compose.setContent {
            ChinoTvTheme {
                Keyboard()
                content()
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("src/test/screenshots/$name.png", roborazziOptions = options)
    }

    @Test
    fun devicesButton() = shot("devices_button_tv") {
        val frame = remember {
            RemoteFrame().apply { line = ElsewhereLine("d_bed", "Quiet Orchard — S01E03", "playing on Bedroom TV") }
        }
        // As the figure: the button with the focus.
        LaunchedEffect(Unit) { frame.button.requestFocus() }
        CompositionLocalProvider(LocalRemoteFrame provides frame) {
            Box(Modifier.fillMaxWidth().background(ChinoBg)) {
                TvTopBar(
                    activeAccount = Account(
                        id = "anna", displayName = "anna", email = "", accessToken = "t", refreshToken = "r",
                        expiresAtEpochMillis = 0, lastUsedAt = 0,
                    ),
                    onAccountClick = {},
                )
            }
        }
    }

    @Test
    fun devicesControls() = shot("devices_controls_tv") {
        val state = RemoteState(
            account = "anna",
            told = true,
            devices = mapOf("d_bed" to Known(bedroom, 0, 1)),
            controls = "d_bed",
        )
        RemoteControls(
            state = state,
            device = bedroom,
            blank = false,
            title = title,
            posterUrl = "https://artwork.test/e3",
            nowMs = 0,
            onAsk = {},
            onClose = {},
            onChoose = {},
        )
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Composable
    private fun Keyboard() {
        val inputMode = LocalInputModeManager.current
        LaunchedEffect(Unit) { inputMode.requestInputMode(InputMode.Keyboard) }
    }
}
