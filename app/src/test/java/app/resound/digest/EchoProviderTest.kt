package app.resound.digest

import android.content.Context
import app.resound.net.EndpointRules
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], application = android.app.Application::class)
class EchoProviderTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val noKeys = object : ProviderKeys {
        override fun has(id: String) = false
        override fun read(id: String) = ""
        override fun write(id: String, key: String) = error("Unexpected credential write")
        override fun remove(id: String) = Unit
    }

    @Test fun messagesDiscoveryAndSummaryUseDraftHeadersAndConfiguredGateway() = runBlocking {
        MockWebServer().use { server ->
            val client = LlmClient()
            val providers = AndroidLlmProviders(context, client, noKeys)
            val endpoint = AnthropicMessages.endpoint(server.url("/relay").toString())
            val headers = listOf(HeaderEntry("x-api-key", "fixture"))
            server.enqueue(MockResponse().setBody("""{"data":[{"id":"private-model"}],"has_more":false}"""))
            assertEquals(listOf("private-model"), providers.models(null, endpoint, null, headers))
            val discovery = server.takeRequest()
            assertEquals("/relay/v1/models?limit=100", discovery.path)
            assertEquals("fixture", discovery.getHeader("x-api-key"))
            assertNull(discovery.getHeader("Authorization"))
            val reply = """{"content":[{"type":"text","text":"{}"}],"stop_reason":"end_turn","usage":{"input_tokens":5,"output_tokens":1}}"""
            server.enqueue(MockResponse().setBody(reply))
            assertTrue(providers.test(null, endpoint, "private-model", null, headers).isSuccess)
            val probe = server.takeRequest()
            assertEquals("fixture", probe.getHeader("x-api-key"))
            assertEquals("/relay/v1/messages", probe.path)

            val id = providers.save(null, null, "自建", endpoint, "private-model", null, "", "", allowEmptyKey = true)
            val restored = AndroidLlmProviders(context, client, noKeys)
            val preset = restored.credentials(id).first
            assertTrue(preset.allowsEmptyKey())
            server.enqueue(MockResponse().setBody(reply))
            assertEquals(5L, client.chatJson(preset, "", "只输出 JSON", "一次测试").promptTokens)
            val body = JSONObject(server.takeRequest().body.readUtf8())
            assertEquals("private-model", body.getString("model"))
            assertEquals("只输出 JSON", body.getString("system"))
            assertFalse(body.getBoolean("stream"))
        }
    }

    @Test fun messagesStreamsToolsAndAcceptsTheResultOnTheNextTurn() = runBlocking {
        MockWebServer().use { server ->
            val client = LlmClient()
            val preset = LlmPreset("test", "代理", server.url("/v1/messages").toString(), "my-model")
            val messages = JSONArray("""[{"role":"user","content":"查明天"}]""")
            val tools = JSONArray("""[{"type":"function","function":{"name":"find","parameters":{"type":"object"}}}]""")
            val events = listOf(
                """{"type":"message_start","message":{"usage":{"input_tokens":4}}}""",
                """{"type":"content_block_start","content_block":{"type":"tool_use","id":"call1","name":"find","input":{}}}""",
                """{"type":"content_block_delta","delta":{"type":"input_json_delta","partial_json":"{}"}}""",
                """{"type":"content_block_stop"}""",
                """{"type":"message_delta","usage":{"output_tokens":2},"delta":{"stop_reason":"tool_use"}}""",
                """{"type":"message_stop"}"""
            )
            fun enqueue(data: List<String>) = server.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream")
                .setBody(data.joinToString("") { "data: $it\n\n" }))
            enqueue(events)
            val reply = client.streamChat(preset, "dummy", messages, tools, {}, { input, output ->
                assertEquals(4L, input); assertEquals(2L, output)
            })
            assertEquals("call1", reply.calls.single().id)
            val request = server.takeRequest()
            assertEquals("dummy", request.getHeader("x-api-key"))
            assertEquals("find", JSONObject(request.body.readUtf8()).getJSONArray("tools").getJSONObject(0).getString("name"))
            messages.put(reply.message()).put(JSONObject().put("role","tool").put("tool_call_id","call1").put("content","查到了"))
            enqueue(listOf(events.first(), """{"type":"content_block_delta","delta":{"type":"text_delta","text":"明天开会"}}""", events.last()))
            val chunks = mutableListOf<String>()
            assertEquals("明天开会", client.streamChat(preset, "dummy", messages, tools, { chunks.add(it) }, { _, _ -> }, false).content)
            assertEquals(listOf("明天开会"), chunks)
            val next = JSONObject(server.takeRequest().body.readUtf8())
            assertFalse(next.has("tools"))
            val result = next.getJSONArray("messages").getJSONObject(2).getJSONArray("content").getJSONObject(0)
            assertEquals("tool_result", result.getString("type"))
            assertEquals("call1", result.getString("tool_use_id"))
        }
    }

    @Test fun restoredOfficialSelectionStaysUnconfiguredAndGeminiUsesTheExactBase() {
        val providers = AndroidLlmProviders(context, LlmClient(), noKeys)
        providers.saveNow(null, null, "可用的已有供应商", "https://example.org/v1", "existing", null, "", "", true)
        val prefs = context.getSharedPreferences("llm-providers", 0)
        val saved = JSONArray(prefs.getString("saved", null)).put(JSONObject().put("id", OfficialLlmProvider.ID))
        prefs.edit().putString("saved", saved.toString()).putString("activeId", OfficialLlmProvider.ID).commit()
        val restored = AndroidLlmProviders(context, LlmClient(), noKeys)
        assertTrue(restored.selected().baseUrl.isEmpty())
        assertFalse(restored.saved.value.any { it.id == OfficialLlmProvider.ID })
        val failover = LlmFailover(context, restored)
        assertFalse(failover.enabled.value)
        failover.setEnabled(true)
        assertFalse(failover.hasBackup(restored.selected().preset()))
        val gemini = "https://example.org/v1beta/openai"
        assertEquals(listOf(gemini), EndpointRules.bases(gemini, "/v1beta/openai"))
    }
}
