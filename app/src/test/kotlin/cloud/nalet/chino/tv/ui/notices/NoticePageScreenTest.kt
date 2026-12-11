package cloud.nalet.chino.tv.ui.notices

import androidx.activity.ComponentActivity
import androidx.compose.foundation.focusable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.test.core.app.ApplicationProvider
import androidx.tv.material3.Text
import cloud.nalet.chino.tv.data.NoticesRepository
import cloud.nalet.chino.tv.data.addons.AddonRoute
import cloud.nalet.chino.tv.data.addons.Contribution
import cloud.nalet.chino.tv.data.addons.Leads
import cloud.nalet.chino.tv.data.addons.Slot
import cloud.nalet.chino.tv.data.addons.Template
import cloud.nalet.chino.tv.data.api.AccountBearers
import cloud.nalet.chino.tv.data.api.ChinoApi
import cloud.nalet.chino.tv.data.api.RetrofitFactory
import cloud.nalet.chino.tv.data.auth.Account
import cloud.nalet.chino.tv.data.telemetry.Telemetry
import cloud.nalet.chino.tv.ui.addons.ListedReads
import cloud.nalet.chino.tv.ui.addons.LocalAddonGo
import cloud.nalet.chino.tv.ui.addons.LocalAddonReads
import cloud.nalet.chino.tv.ui.addons.RecordedGo
import cloud.nalet.chino.tv.ui.theme.ChinoTvTheme
import cloud.nalet.chino.tv.ui.theme.ShellScreen
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 19.C16, 19.5.6: a notice that names a page of its addon's, on a TV. Where
 * the person's list names that page as a page for one thing, the notice
 * says **open page** and OK opens the page in the app, the notice read; BACK
 * from the page comes back to the notice. Where the list doesn't name it -
 * switched off, gone, still asked for - the notice says nothing of it and OK
 * only reads it. A notice about a title opens the title first. A held OK
 * opens it once.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w960dp-h540dp-xhdpi")
@OptIn(ExperimentalTestApi::class)
class NoticePageScreenTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val list = listOf(
        Contribution("sample", "Sample addon", "discover", Slot.Page, Template.Rows, "discover", "globe"),
        Contribution("sample", "Sample addon", "title", Slot.Detail, Template.Detail, "", "puzzle"),
    )

    /** What chino-api was asked: method and path. */
    private val asked = CopyOnWriteArrayList<String>()

    private fun api(notices: String): ChinoApi = RetrofitFactory.retrofit(
        "https://media.example.org/api/",
        RetrofitFactory.httpClient(
            tokenProvider = { "tok-1" },
            forceRefresh = { null },
            accounts = object : AccountBearers {
                override fun tokenOf(accountId: String): String? = "tok-1"
                override fun forceRefreshOf(accountId: String): String? = null
            },
        ).addInterceptor { chain ->
            val request = chain.request()
            asked += "${request.method} ${request.url.encodedPath}"
            val (status, body) = when {
                request.method == "GET" && request.url.encodedPath == "/api/v1/notices" -> 200 to notices
                request.method == "POST" -> 200 to """{"unread":0}"""
                else -> 404 to """{"error":"not_found"}"""
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(status).message("fake")
                .body(body.toResponseBody("application/json".toMediaType())).build()
        }.build(),
    ).create(ChinoApi::class.java)

    private fun notice(id: String, title: String, open: String = "", itemId: String = "") =
        """{"id":"$id","addon":"sample","addonTitle":"Sample addon","addonIcon":"puzzle","title":"$title","body":"",""" +
            """"link":"","itemId":"$itemId"${if (open.isEmpty()) "" else ""","open":$open"""},""" +
            """"createdAt":"2026-12-10T22:56:08Z","readAt":null}"""

    private val sintel = notice("00000001-0000-4000-8000-000000000001", "Sintel, an open film", """{"key":"title","with":{"id":"3","kind":"movie"}}""")
    private val gone = notice("00000002-0000-4000-8000-000000000002", "A page gone", """{"key":"gone","with":{}}""")
    private val both = notice("00000003-0000-4000-8000-000000000003", "Sintel is in the library", """{"key":"title","with":{"id":"3"}}""", itemId = "demo-sintel")

    private val stack = mutableStateListOf<Any>("notices")
    private val titles = CopyOnWriteArrayList<String>()

    private fun show(vararg notices: String, pages: List<Contribution> = list, navigates: Boolean = true): RecordedGo {
        val raw = """{"notices":[${notices.joinToString(",")}],"unread":${notices.size},"available":true}"""
        val repository = NoticesRepository(api = { api(raw) }, activeAccount = { "u-1" })
        runBlocking { repository.refresh("u-1") }
        val ctx = ApplicationProvider.getApplicationContext<android.app.Application>()
        val viewModel = NoticesViewModel(repository, CoroutineScope(SupervisorJob() + Dispatchers.IO), Telemetry(ctx) { null })
        // Where the navigation keeps the screen drawn a moment, the notice
        // still has the focus: [navigates] false.
        val go = RecordedGo(pages = true) { if (navigates) stack += it }
        val account = Account("u-1", "Viewer", "", "tok-1", null, Long.MAX_VALUE, 0)
        compose.setContent {
            CompositionLocalProvider(LocalAddonReads provides ListedReads(pages), LocalAddonGo provides go) {
                ChinoTvTheme {
                    Remote()
                    val holder = rememberSaveableStateHolder()
                    ShellScreen {
                        when (stack.last()) {
                            "notices" -> holder.SaveableStateProvider("notices") {
                                NoticesScreen(
                                    viewModel = viewModel,
                                    onItemSelected = { titles += it; stack += "title" },
                                    onZapNav = {},
                                    activeAccount = account,
                                )
                            }
                            else -> Text("elsewhere", modifier = Modifier.focusable())
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        return go
    }

    private fun press(key: Key) {
        compose.onRoot().performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    private fun focusedHas(text: String) = compose.onAllNodes(isFocused() and hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()
    private fun shows(text: String) = compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty()

    /** Waits for the read the screen sent on the app's scope. */
    private fun readSent(): Boolean {
        compose.waitUntil(5_000) { asked.any { it.startsWith("POST ") && it.endsWith("/read") } }
        return true
    }

    @Test
    fun aNoticeThatNamesAListedPageSaysOpenPageAndOkOpensItReadingIt() {
        val go = show(sintel)
        assertTrue("the newest has the focus", focusedHas("Sintel, an open film"))
        assertTrue("open page", shows("open page"))
        press(Key.DirectionCenter)
        assertEquals(listOf(Leads.Page(AddonRoute("sample", "title", mapOf("id" to "3", "kind" to "movie")))), go.went.toList())
        assertTrue("read", readSent())
        // BACK from the page: on the notice again.
        compose.runOnIdle { stack.removeAt(stack.lastIndex) }
        compose.waitForIdle()
        assertTrue(focusedHas("Sintel, an open film"))
    }

    @Test
    fun aNoticeWhosePageTheListDoesntNameSaysNothingOfItAndOkOnlyReadsIt() {
        val go = show(gone)
        assertTrue(!shows("open page"))
        press(Key.DirectionCenter)
        assertTrue("read", readSent())
        assertTrue("nothing opened", go.went.isEmpty())
        assertEquals(listOf("notices"), stack.toList())
    }

    @Test
    fun whileTheListNamesNothingANoticesPageOpensNothing() {
        val go = show(sintel, pages = emptyList())
        assertTrue(!shows("open page"))
        press(Key.DirectionCenter)
        assertTrue(readSent())
        assertTrue(go.went.isEmpty())
    }

    @Test
    fun aNoticeAboutATitleOpensTheTitleFirst() {
        val go = show(both)
        assertTrue(shows("Open"))
        assertTrue(!shows("open page"))
        press(Key.DirectionCenter)
        assertEquals(listOf("demo-sintel"), titles.toList())
        assertTrue(go.went.isEmpty())
    }

    @Test
    fun aHeldOkOpensThePageOnce() {
        val go = show(sintel, navigates = false)
        compose.onRoot().performKeyInput { keyDown(Key.DirectionCenter) }
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
        compose.onRoot().performKeyInput {
            advanceEventTime(1_000)
            keyUp(Key.DirectionCenter)
        }
        compose.waitForIdle()
        assertEquals(1, go.went.size)
    }

    /** The remote's input: a TV is in keyboard mode. */
    @OptIn(ExperimentalComposeUiApi::class)
    @androidx.compose.runtime.Composable
    private fun Remote() {
        val inputMode = LocalInputModeManager.current
        LaunchedEffect(Unit) { inputMode.requestInputMode(InputMode.Keyboard) }
    }
}
