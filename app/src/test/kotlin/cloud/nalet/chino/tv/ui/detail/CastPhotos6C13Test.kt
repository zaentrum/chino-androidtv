package cloud.nalet.chino.tv.ui.detail

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.BitmapDrawable
import android.os.Looper
import android.view.View
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import cloud.nalet.chino.tv.data.UserFlagsRepository
import cloud.nalet.chino.tv.data.api.ChinoApi
import cloud.nalet.chino.tv.data.api.ProgressResponse
import cloud.nalet.chino.tv.data.api.StreamTokenResponse
import cloud.nalet.chino.tv.data.auth.ActiveChoice
import cloud.nalet.chino.tv.data.auth.StreamTokenManager
import cloud.nalet.chino.tv.data.model.CastMember
import cloud.nalet.chino.tv.data.model.Item
import cloud.nalet.chino.tv.data.model.ItemsPage
import cloud.nalet.chino.tv.data.telemetry.Telemetry
import cloud.nalet.chino.tv.ui.theme.ChinoTvTheme
import cloud.nalet.chino.tv.ui.theme.ShellScreen
import coil.Coil
import coil.ImageLoader
import coil.request.ErrorResult
import coil.request.SuccessResult
import com.dropbox.differ.SimpleImageComparator
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Duration

/**
 * Change 6.C13: a starring card shows the actor's photo, and the initials
 * where the catalog has none - which chino-api says by answering 404 for the
 * portrait.
 *
 * The golden detail_starring_focused.png in src/test/screenshots is the row
 * as it looks: recordRoborazziDebug writes it, verifyRoborazziDebug compares.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w960dp-h540dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CastPhotos6C13Test {
    @get:Rule val compose = createComposeRule()

    private val movie = Item(
        id = "m1", title = "Paper Harbour", kind = "movie",
        cast = listOf(
            CastMember(name = "Ada Fen", role = "actor", personId = "p 1", character = "The pilot"),
            CastMember(name = "Ben Ash", role = "actor", personId = "p2", character = "The keeper"),
            CastMember(name = "Cleo Marsh", role = "actor", character = "The clerk"),
        ),
    )

    private val withPhoto = "https://media.test/api/v1/people/p%201/profile?stream=t"
    private val withoutPhoto = "https://media.test/api/v1/people/p2/profile?stream=t"

    /** The portraits asked for. */
    private val asked = mutableSetOf<String>()

    /** The window the page is drawn in. */
    private lateinit var window: View

    /** The server's pictures: one portrait, a drawn head and shoulders on
     *  green; anything else is not there. */
    @Before
    fun pictures() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val loader = ImageLoader.Builder(context)
            .components {
                add(coil.intercept.Interceptor { chain ->
                    val url = chain.request.data.toString()
                    if ("/people/" in url) asked += url
                    if (url == withPhoto) {
                        SuccessResult(BitmapDrawable(context.resources, portrait()), chain.request, coil.decode.DataSource.NETWORK)
                    } else {
                        ErrorResult(null, chain.request, java.io.IOException("HTTP 404"))
                    }
                })
            }
            .build()
        Coil.setImageLoader(loader)
    }

    @After
    fun itsOwnLoaderAgain() = Coil.reset()

    /** A drawn head and shoulders, no real person. */
    private fun portrait(): Bitmap {
        val bitmap = Bitmap.createBitmap(200, 200, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.GREEN)
        val skin = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xffe8d8c4.toInt() }
        canvas.drawCircle(100f, 80f, 45f, skin)
        canvas.drawOval(30f, 135f, 170f, 290f, skin)
        return bitmap
    }

    /** The page, scrolled to the starring row by the focus on its first card. */
    @OptIn(ExperimentalComposeUiApi::class)
    private fun show() {
        val api = java.lang.reflect.Proxy.newProxyInstance(
            ChinoApi::class.java.classLoader, arrayOf(ChinoApi::class.java),
        ) { _, method, _ ->
            when (method.name) {
                "getItem" -> movie
                "getProgress" -> ProgressResponse(positionSec = 0)
                "similar" -> ItemsPage()
                "mintStreamToken" -> StreamTokenResponse(token = "t")
                "hashCode" -> 0
                "equals" -> false
                "toString" -> "the server"
                else -> throw java.io.IOException("not asked here")
            }
        } as ChinoApi
        val vm = DetailViewModel(
            api = api,
            streamTokens = StreamTokenManager(api) { ActiveChoice("viewer", 0) },
            userFlags = UserFlagsRepository(api, activeChanges = { 0 }) { ActiveChoice("viewer", 0) },
            openedFor = { "viewer" },
            telemetry = Telemetry(ApplicationProvider.getApplicationContext()) { null },
            baseUrl = "https://media.test/api",
            itemId = "m1",
            playCaps = { throw IllegalStateException("no caps here") },
        )
        compose.setContent {
            window = LocalView.current.rootView
            val mode = LocalInputModeManager.current
            LaunchedEffect(Unit) { mode.requestInputMode(InputMode.Keyboard) }
            ChinoTvTheme { ShellScreen { DetailScreen(viewModel = vm, onPlay = { _, _ -> }) } }
        }
        until { vm.state.value is DetailUiState.Ready }
        compose.waitForIdle()
        compose.onNode(hasText("Ada Fen")).performSemanticsAction(SemanticsActions.RequestFocus)
        compose.mainClock.advanceTimeBy(2_000)
        compose.waitForIdle()
    }

    /** What is on screen now. */
    private fun screen(): Bitmap {
        val bitmap = Bitmap.createBitmap(window.width, window.height, Bitmap.Config.ARGB_8888)
        compose.runOnUiThread { window.draw(Canvas(bitmap)) }
        return bitmap
    }

    /** Lets the main thread's time pass until [what] holds. */
    private fun until(what: () -> Boolean) {
        compose.waitUntil(10_000) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
            compose.waitForIdle()
            what()
        }
    }

    /** The colour on screen in a corner of the card's 72 dp square, where no
     *  initial is written: the square the [initials] sit in the middle of. */
    private fun artworkColour(initials: String): Int {
        val centre = compose.onNode(hasText(initials), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.center
        val corner = 24 * compose.density.density
        return screen().getPixel((centre.x - corner).toInt(), (centre.y - corner).toInt())
    }

    @Test
    fun `6C13 a starring card shows the actor's photo`() {
        show()
        // Fails, timed out, where the picture never comes.
        until { artworkColour("AF") == Color.GREEN }
        compose.onNode(hasContentDescription("Ada Fen"), useUnmergedTree = true).assertExists()
    }

    @Test
    fun `6C13 without a photo, or a person, the card keeps the initials`() {
        show()
        // Both portraits the page can ask for have been, and been answered.
        until { asked.size == 2 }
        for (initials in listOf("BA", "CM")) {
            compose.onNode(hasText(initials), useUnmergedTree = true).assertIsDisplayed()
            assertNotEquals(Color.GREEN, artworkColour(initials))
        }
        // One portrait asked for per person the catalog knows, none without.
        assertEquals(setOf(withPhoto, withoutPhoto), asked)
    }

    @Test
    fun `6C13 the starring row, with a photo and with initials`() {
        show()
        until { asked.size == 2 && artworkColour("AF") == Color.GREEN }
        // The row alone, from its heading to under the focused card: the rest
        // of the page has its own changes.
        val dp = compose.density.density
        val top = compose.onNode(hasText("starring")).fetchSemanticsNode().boundsInRoot.top - 12 * dp
        val bottom = compose.onNode(hasText("Ada Fen")).fetchSemanticsNode().boundsInRoot.bottom + 16 * dp
        val screen = screen()
        Bitmap.createBitmap(screen, 0, top.toInt(), screen.width, (bottom - top).toInt()).captureRoboImage(
            "src/test/screenshots/detail_starring_focused.png",
            roborazziOptions = RoborazziOptions(
                compareOptions = RoborazziOptions.CompareOptions(
                    imageComparator = SimpleImageComparator(maxDistance = 0.02f),
                    resultValidator = { it.pixelDifferences <= it.pixelCount * 0.005 },
                ),
            ),
        )
    }
}
