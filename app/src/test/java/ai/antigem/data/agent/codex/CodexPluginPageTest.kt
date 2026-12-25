package ai.antigem.data.agent.codex

import ai.antigem.data.memory.MAX_CHAT_PAGE_BYTES
import ai.antigem.data.memory.MemoryPageTooLarge
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.asResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.Source
import okio.Timeout
import okio.buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CodexPluginPageTest {
    private val catalog = """{"marketplaces":[{"name":"remote","pluginCount":24128,"plugins":[
        {"id":"p@remote","name":"p","remotePluginId":"opaque-id","interface":{"displayName":"Last one"}}
    ]}],"total":24128,"matched":1,"page":0,"pageSize":50}"""

    private fun bridge(reply: (String, String) -> Pair<Int, ResponseBody>): CodexBridgeClient {
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val out = Buffer()
            request.body!!.writeTo(out)
            val (code, body) = reply(request.url.encodedPath, out.readUtf8())
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(code).message("Test").body(body).build()
        }.build()
        return CodexBridgeClient(object : CodexBridgeTransport {
            override val httpClient = http
            override val wsClient = http
            override fun baseHttpUrl() = "http://localhost"
        })
    }

    @Test fun serverCountsSurviveAOneRowSearchAndTheInstallIdIsPreserved() = runBlocking {
        val client = bridge { path, body ->
            assertEquals("/api/codex/plugins", path)
            assertEquals(Json.parseToJsonElement("""{"view":"discover","query":"Last one","page":0}"""),
                Json.parseToJsonElement(body))
            200 to """{"success":true,"result":$catalog}""".toResponseBody()
        }
        val page = parsePluginList(client.pluginPage(CxPluginRequest("discover", 0, " Last one ").params()).getOrThrow())
        assertEquals(24128, page.total)
        assertEquals(24128, page.marketplaces.single().count)
        assertEquals(1, page.matched)
        assertEquals(0, page.lastPage)
        assertEquals(Json.parseToJsonElement("""{"remoteMarketplaceName":"remote","pluginName":"opaque-id"}"""),
            page.rows.single().installParams())
    }

    @Test fun expandedMarketplaceIsScopedAndHasAClampedFinalPage() {
        val request = CxPluginRequest("marketplaces", 482, marketplace = "remote")
        assertEquals(Json.parseToJsonElement("""{"view":"marketplaces","marketplace":"remote","page":482}"""),
            request.params())
        val page = parsePluginList(Json.parseToJsonElement(catalog.replace(""""matched":1,"page":0""", """"matched":24128,"page":482""")))
        assertEquals(482, page.page)
        assertEquals(482, page.lastPage)
    }

    @Test fun previousBridgeKeepsNumberedPagesAndRemoteInstallIds() = runBlocking {
        val methods = mutableListOf<String>()
        val client = bridge { path, body ->
            methods += path
            if (path.endsWith("/page")) {
                404 to "{}".toResponseBody()
            } else {
                val index = methods.size - 2
                assertTrue(body.contains("\"page\":$index"))
                val page = catalog.replace("\"matched\":1,\"page\":0", "\"matched\":51,\"page\":$index")
                200 to """{"success":true,"result":$page}""".toResponseBody()
            }
        }
        val first = client.loadPluginPage("discover", "", null, PluginPosition(), true, false).getOrThrow()
        assertEquals("opaque-id", first.rows.single().remotePluginId)
        val last = client.loadPluginPage("discover", "", null, checkNotNull(first.next), true, false).getOrThrow()
        assertEquals(1, last.page)
        assertEquals(null, last.next)
        assertEquals(listOf("/api/codex/plugins/page", "/api/codex/plugins", "/api/codex/plugins"), methods)
    }

    @Test fun noRetryOnServerErrorOrInTheMiddleOfACursorSearch() = runBlocking {
        for ((status, pos) in listOf(500 to PluginPosition(), 404 to PluginPosition(cursor = "next"))) {
            var requests = 0
            val client = bridge { path, _ ->
                requests++
                assertTrue(path.endsWith("/page"))
                status to "{}".toResponseBody()
            }
            assertTrue(client.loadPluginPage("discover", "sample", null, pos, true, false).isFailure)
            assertEquals(1, requests)
        }
    }

    @Test fun anOldBridgeCanOnlyFallBackToTheInstalledSubset() = runBlocking {
        val methods = mutableListOf<String>()
        val client = bridge { path, body ->
            methods += path
            assertFalse(body.contains("plugin/list"))
            if (path.endsWith("plugins")) {
                404 to "{}".toResponseBody()
            } else {
                assertTrue(body.contains("plugin/installed"))
                200 to """{"success":true,"result":{"marketplaces":[]}}""".toResponseBody()
            }
        }
        val installed = client.pluginPage(CxPluginRequest("installed", 0).params()).getOrThrow()
        assertTrue(parsePluginList(installed).rows.isEmpty())
        val error = client.pluginPage(CxPluginRequest("discover", 0).params()).exceptionOrNull()
        assertTrue(error is CodexUnavailableException && error.outdated)
        assertEquals(listOf("/api/codex/plugins", "/api/codex/rpc", "/api/codex/plugins"), methods)
    }

    @Test fun reportedSizeOfTheOriginalAllocationIsRejectedBeforeReading() = runBlocking {
        val client = bridge { _, _ -> 200 to Buffer().asResponseBody(contentLength = 385836200L) }
        assertTrue(client.pluginPage(CxPluginRequest("discover", 0).params()).exceptionOrNull() is MemoryPageTooLarge)
        assertTrue(client.rpc("plugin/list", buildJsonObject {}).exceptionOrNull()?.cause is MemoryPageTooLarge)
    }

    @Test fun unknownLengthIsLimitedEvenWhenTheServerOmitsContentLength() = runBlocking {
        var sent = 0L
        val source = object : Source {
            val spaces = ByteArray(8192) { 32 }
            override fun read(sink: Buffer, byteCount: Long): Long {
                if (sent > 2 * MAX_CHAT_PAGE_BYTES) return -1
                val count = minOf(spaces.size.toLong(), byteCount)
                sink.write(spaces, 0, count.toInt())
                sent += count
                return count
            }
            override fun close() {}
            override fun timeout(): Timeout = Timeout.NONE
        }
        val client = bridge { _, _ -> 200 to source.buffer().asResponseBody() }
        assertTrue(client.pluginPage(CxPluginRequest("marketplaces", 0).params()).exceptionOrNull() is MemoryPageTooLarge)
        assertTrue(sent in (MAX_CHAT_PAGE_BYTES + 1)..(MAX_CHAT_PAGE_BYTES + 8192))
    }

    @Test fun malformedCatalogIsNotAnEmptyInstallation() {
        assertThrows(InvalidPluginList::class.java) { parsePluginList(Json.parseToJsonElement("{}")) }
    }
}
