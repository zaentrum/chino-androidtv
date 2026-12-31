package cloud.nalet.chino.tv.ui.detail

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.test.core.app.ApplicationProvider
import cloud.nalet.chino.tv.data.ServerFeatures
import cloud.nalet.chino.tv.data.UserFlagsRepository
import cloud.nalet.chino.tv.data.WrongTitles
import cloud.nalet.chino.tv.data.api.ChinoApi
import cloud.nalet.chino.tv.data.api.ContinueWatchingResponse
import cloud.nalet.chino.tv.data.api.Episode
import cloud.nalet.chino.tv.data.api.NextEpisodeResponse
import cloud.nalet.chino.tv.data.api.ProgressResponse
import cloud.nalet.chino.tv.data.api.RequestAccount
import cloud.nalet.chino.tv.data.api.Season
import cloud.nalet.chino.tv.data.api.SeriesEpisodes
import cloud.nalet.chino.tv.data.api.ServerConfigResponse
import cloud.nalet.chino.tv.data.api.StreamTokenResponse
import cloud.nalet.chino.tv.data.api.WrongAnswer
import cloud.nalet.chino.tv.data.auth.ActiveChoice
import cloud.nalet.chino.tv.data.auth.StreamTokenManager
import cloud.nalet.chino.tv.data.model.Item
import cloud.nalet.chino.tv.data.model.ItemsPage
import cloud.nalet.chino.tv.data.model.WrongSaid
import cloud.nalet.chino.tv.data.model.WrongState
import cloud.nalet.chino.tv.data.telemetry.Telemetry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import retrofit2.Response

/** Invented titles and a server of the test's own for wrong movie, wrong
 *  show and wrong episode (6.C31). */
internal class WrongServer {
    /** features.wrongTitle. */
    var offered = true

    /** How often /api/config was asked; where [configWaits] is set it isn't
     *  answered before that is done, and while [configFails] not at all. */
    var configAsks = 0
    var configWaits: CompletableDeferred<Unit>? = null
    var configFails = false

    /** Each read of a title, by id; while [showFails] the show's fails. */
    val itemReads = mutableListOf<String>()
    var showFails = false

    /** Who is signed in, and how often that changed. */
    var active = "ada"
    var changes = 0L

    /** What a read says of each title, by "account/id"; unsaid without. */
    val said = mutableMapOf<String, WrongState?>()

    /** Every press, as "METHOD id account". */
    val presses = mutableListOf<String>()

    /** While true a press waits for [answer] or [refuse]. */
    var holds = false

    /** Where set, a press is refused with it at once. */
    var refusing: Int? = null

    private val held = mutableListOf<CompletableDeferred<Response<WrongAnswer>>>()

    fun answer(state: WrongState?) = held.removeAt(0).complete(Response.success(WrongAnswer(WrongSaid.Says(state))))

    fun refuse(code: Int = 503) = held.removeAt(0).complete(refusal(code))

    private fun refusal(code: Int): Response<WrongAnswer> =
        Response.error(code, "{}".toResponseBody("application/json".toMediaType()))

    private fun word(id: String): WrongSaid {
        val key = "$active/$id"
        return if (key in said) WrongSaid.Says(said[key]) else WrongSaid.Unsaid
    }

    val movie = Item(
        id = "m1", title = "Quiet Orchard", kind = "movie", year = 2021, durationMs = 7_200_000L,
        genres = listOf("Drama"), overview = "An orchard keeper counts the trees each spring.",
    )

    var series = Item(
        id = "s1", title = "Paper Station", kind = "series", genres = listOf("Drama"),
        overview = "A signal box at the end of a line.",
    )

    /** A read of [id]: the movie, the show, or one of its episodes. */
    private fun title(id: String): Item {
        itemReads += id
        if (id == series.id && showFails) throw java.io.IOException("the show isn't read")
        val item = when (id) {
            movie.id -> movie
            series.id -> series
            else -> Item(id = id, title = "Part ${id.drop(1)}", kind = "episode", parentId = series.id)
        }
        return item.copy(wrong = word(id))
    }

    /** Six episodes, the third and fourth in one file. */
    private fun episodes(): List<Episode> = (1..6).map { n ->
        Episode(
            id = "e$n", title = "Part $n", seasonNumber = 1, episodeNumber = n, parentId = "s1",
            durationMs = 1_500_000L, overview = "The clerk sorts the letters nobody sent.",
            covers = if (n == 3) listOf("e4") else emptyList(),
            episodeEnd = if (n == 3) 4 else null,
            coveredBy = if (n == 4) "e3" else null,
            wrong = word("e$n"),
        )
    }

    private val reads = java.lang.reflect.Proxy.newProxyInstance(
        ChinoApi::class.java.classLoader, arrayOf(ChinoApi::class.java),
    ) { _, method, _ ->
        when (method.name) {
            "getProgress" -> ProgressResponse(positionSec = 0)
            "similar" -> ItemsPage()
            "seriesEpisodes" -> SeriesEpisodes(listOf(Season(1, episodes())))
            "continueWatching" -> ContinueWatchingResponse(emptyList())
            "nextEpisode" -> NextEpisodeResponse()
            "mintStreamToken" -> StreamTokenResponse(token = "t")
            "hashCode" -> 0
            "equals" -> false
            "toString" -> "the server"
            else -> throw java.io.IOException("not asked here")
        }
    } as ChinoApi

    val api: ChinoApi = object : ChinoApi by reads {
        override suspend fun getItem(id: String) = title(id)

        override suspend fun serverConfig(): ServerConfigResponse {
            configAsks++
            configWaits?.await()
            if (configFails) throw java.io.IOException("no answer")
            return ServerConfigResponse(ServerConfigResponse.Features(wrongTitleSaid = JsonPrimitive(offered)))
        }

        override suspend fun reportWrong(id: String, account: RequestAccount) =
            press("PUT", id, account, WrongState.Reported)

        override suspend fun takeBackWrong(id: String, account: RequestAccount) = press("DELETE", id, account, null)
    }

    private suspend fun press(method: String, id: String, account: RequestAccount, state: WrongState?): Response<WrongAnswer> {
        presses += "$method $id ${account.accountId}"
        refusing?.let { return refusal(it) }
        if (!holds) return Response.success(WrongAnswer(WrongSaid.Says(state)))
        return CompletableDeferred<Response<WrongAnswer>>().also(held::add).await()
    }

    /** The app's, for every page of a test. */
    val titles = WrongTitles(api, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))

    /** The page of title [id], as the app builds it, for who is signed in;
     *  [openedFor] is how it learns who that is. */
    fun page(id: String, openedFor: () -> String? = { active }): DetailViewModel {
        val ctx = ApplicationProvider.getApplicationContext<android.app.Application>()
        return DetailViewModel(
            api = api,
            streamTokens = StreamTokenManager(api) { ActiveChoice(active, changes) },
            userFlags = UserFlagsRepository(api, activeChanges = { changes }) { ActiveChoice(active, changes) },
            openedFor = openedFor,
            telemetry = Telemetry(ctx) { null },
            baseUrl = "https://media.test/api",
            itemId = id,
            playCaps = { throw IllegalStateException("no caps here") },
            features = ServerFeatures(kept = null, keep = {}) { api.serverConfig().features },
            wrongTitles = titles,
            activeChanges = { changes },
        )
    }
}

/** The remote's input: a TV is in keyboard mode. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun WrongRemote() {
    val inputMode = LocalInputModeManager.current
    LaunchedEffect(Unit) { inputMode.requestInputMode(InputMode.Keyboard) }
}
