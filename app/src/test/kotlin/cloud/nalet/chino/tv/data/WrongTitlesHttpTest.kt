package cloud.nalet.chino.tv.data

import cloud.nalet.chino.tv.data.api.AccountBearers
import cloud.nalet.chino.tv.data.api.ChinoApi
import cloud.nalet.chino.tv.data.api.RequestAccount
import cloud.nalet.chino.tv.data.api.RetrofitFactory
import cloud.nalet.chino.tv.data.model.WrongSaid
import cloud.nalet.chino.tv.data.model.WrongState
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLog
import java.util.logging.Handler
import java.util.logging.LogRecord
import java.util.logging.Logger

/**
 * Wrong movie on the wire (6.C31): the routes, the account's bearer, what is
 * read of `wrong` and of features.wrongTitle, and that nothing is logged of a
 * press. The app's own client, answered by the test.
 */
@RunWith(RobolectricTestRunner::class)
class WrongTitlesHttpTest {
    private val seen = mutableListOf<String>()
    private var body = "{}"

    private val api: ChinoApi = RetrofitFactory.retrofit(
        "https://media.test/api/",
        RetrofitFactory.httpClient(
            tokenProvider = { "of-the-active-account" },
            forceRefresh = { null },
            accounts = object : AccountBearers {
                override fun tokenOf(accountId: String) = "of-$accountId"
                override fun forceRefreshOf(accountId: String): String? = null
            },
        ).addInterceptor { chain ->
            val request = chain.request()
            seen += "${request.method} ${request.url.encodedPath} ${request.header("Authorization")} ${request.body?.contentLength() ?: 0}"
            Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body(body.toResponseBody("application/json".toMediaType()))
                .build()
        }.build(),
    ).create(ChinoApi::class.java)

    @Test
    fun `a press is a PUT or a DELETE with no body, under the account that pressed`() = runBlocking {
        body = """{"state":"reported"}"""
        assertEquals(WrongSaid.Says(WrongState.Reported), api.reportWrong("m1", RequestAccount("ada")).body()?.state)
        body = """{"state":null}"""
        assertEquals(WrongSaid.Says(null), api.takeBackWrong("m1", RequestAccount("ada")).body()?.state)
        assertEquals(
            listOf("PUT /api/v1/items/m1/wrong Bearer of-ada 0", "DELETE /api/v1/items/m1/wrong Bearer of-ada 0"),
            seen,
        )
    }

    @Test
    fun `wrong is read as said - null, a state, or nothing where it is left out or unknown`() = runBlocking {
        for ((field, said) in listOf(
            ""","wrong":null""" to WrongSaid.Says(null),
            ""","wrong":"reported"""" to WrongSaid.Says(WrongState.Reported),
            ""","wrong":"corrected"""" to WrongSaid.Says(WrongState.Corrected),
            ""","wrong":"checked"""" to WrongSaid.Says(WrongState.Checked),
            "" to WrongSaid.Unsaid,
            ""","wrong":"disputed"""" to WrongSaid.Unsaid,
            ""","wrong":7""" to WrongSaid.Unsaid,
        )) {
            body = """{"id":"m1","title":"Quiet Orchard"$field}"""
            assertEquals(field, said, api.getItem("m1").wrong)
            body = """{"seasons":[{"season":1,"episodes":[{"id":"e1","title":"Part 1"$field}]}]}"""
            assertEquals(field, said, api.seriesEpisodes("s1").seasons.single().episodes.single().wrong)
        }
    }

    @Test
    fun `only true offers it, under the name the server writes`() = runBlocking {
        for ((features, offered) in listOf(
            """{"wrongTitle":true}""" to true,
            """{"wrongTitle":false}""" to false,
            """{"wrongTitle":"true"}""" to false,
            """{"wrongTitle":1}""" to false,
            """{"wrong_title":true}""" to false,
            "{}" to false,
        )) {
            body = """{"features":$features}"""
            assertEquals(features, offered, api.serverConfig().features.wrongTitle)
        }
    }

    @Test
    fun `nothing is logged of a press`() = runBlocking {
        // OkHttp logs through java.util.logging here and through Log on a
        // TV: both are read.
        val lines = mutableListOf<String>()
        val logger = Logger.getLogger(OkHttpClient::class.java.name)
        val hears = object : Handler() {
            override fun publish(record: LogRecord) {
                lines += record.message
            }

            override fun flush() {}
            override fun close() {}
        }
        fun logged() = lines + ShadowLog.getLogs().map { it.msg }
        logger.addHandler(hears)
        try {
            body = """{"id":"m9","title":"Quiet Orchard"}"""
            api.getItem("m9")
            assertTrue("another request is logged", logged().any { "/items/m9" in it })
            val before = logged()
            body = """{"state":"reported"}"""
            api.reportWrong("m9", RequestAccount("ada"))
            api.takeBackWrong("m9", RequestAccount("ada"))
            assertEquals(before, logged())
        } finally {
            logger.removeHandler(hears)
        }
    }
}
