package ai.antigem.data.agent.codex

import ai.antigem.data.memory.MAX_CHAT_PAGE_BYTES
import ai.antigem.data.memory.MemoryPageTooLarge
import ai.antigem.data.memory.readPluginResponse
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.asResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class CodexPluginsTest {
    @Test
    fun requestsPageAndKeepsCursor() = runBlocking {
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            assertEquals("/api/codex/plugins/page", request.url.encodedPath)
            val body = Buffer().also { request.body!!.writeTo(it) }.readUtf8()
            assertTrue(body.contains("\"discover\""))
            assertTrue(body.contains("\"page-token\""))
            assertTrue(body.contains("\"github\""))
            val reply = """{"success":true,"result":{"nextCursor":"more","marketplaces":[{"name":"remote","plugins":[
                {"name":"demo","keywords":["ignored"],"enabled":false,"interface":{"longDescription":"界"}}
            ]}],"marketplaceLoadErrors":[{"message":"offline"}]}}"""
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(reply.toResponseBody()).build()
        }.build()
        val client = CodexBridgeClient(object : CodexBridgeTransport {
            override val httpClient = http
            override val wsClient = http
            override fun baseHttpUrl() = "http://localhost"
        })
        val catalog = client.plugins("discover", "github", cursor = "page-token").getOrThrow()
        assertEquals("more", catalog.nextCursor)
        val plugin = catalog.marketplaces!!.single().plugins!!.single()
        assertEquals("界", plugin.`interface`?.longDescription)
        assertEquals(false, plugin.enabled)
        assertEquals("offline", catalog.marketplaceLoadErrors!!.single().message)
    }

    @Test
    fun rejectsDeclaredAndChunkedOversizeReplies() {
        for (length in listOf(MAX_CHAT_PAGE_BYTES + 1, -1L)) {
            val source = Buffer().writeUtf8("{}")
            if (length == -1L) {
                val spaces = " ".repeat(8192)
                repeat((MAX_CHAT_PAGE_BYTES / spaces.length).toInt()) { source.writeUtf8(spaces) }
            }
            val error = assertThrows(IOException::class.java) {
                source.asResponseBody(contentLength = length).use { it.readPluginResponse<CodexPluginResponse>(CodexJson) }
            }
            assertTrue(error.cause is MemoryPageTooLarge)
            if (length > 0) assertEquals(2L, source.size)
        }
    }
}
