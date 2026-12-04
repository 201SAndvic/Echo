package app.resound.digest

import app.resound.net.*
import app.resound.transcribe.OpenAiEndpoint
import io.ktor.client.HttpClient
import io.ktor.client.statement.*
import io.ktor.utils.io.*
import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder

/** The complete Messages URL is persisted so custom gateways and backup/restore use the same route. */
internal object AnthropicMessages {
    fun matches(url: String) = url.trimEnd('/').endsWith("/messages")

    fun endpoint(input: String): String {
        val base = input.trim().trimEnd('/').removeSuffix("/chat/completions")
        return when {
            matches(base) -> base
            base.endsWith("/v1") -> "$base/messages"
            else -> "$base/v1/messages"
        }
    }

    private fun headers(key: String, custom: List<HeaderEntry>): List<Pair<String, String>> {
        val defaults = buildList {
            if (key.isNotBlank()) add(HeaderEntry("x-api-key", key))
            add(HeaderEntry("anthropic-version", "2023-06-01"))
        }
        return networkHeaders("", defaults.filter { d -> custom.none { it.name.equals(d.name, true) } } + custom)
    }

    private fun JSONArray.objects() = (0 until length()).map(::getJSONObject)

    internal fun request(model: String, messages: JSONArray, tools: JSONArray, maxTokens: Int, stream: Boolean): JSONObject {
        val body = JSONObject().put("model", model).put("max_tokens", maxTokens).put("stream", stream)
        val turns = JSONArray()
        val system = mutableListOf<String>()
        for (message in messages.objects()) {
            val role = message.getString("role")
            val content = if (message.isNull("content")) "" else message.getString("content")
            if (role == "system") {
                system += content
                continue
            }
            val blocks = JSONArray()
            if (role == "tool") {
                blocks.put(JSONObject().put("type", "tool_result").put("tool_use_id", message.getString("tool_call_id")).put("content", content))
            } else {
                if (content.isNotEmpty()) blocks.put(JSONObject().put("type", "text").put("text", content))
                for (call in message.optJSONArray("tool_calls")?.objects().orEmpty()) {
                    val fn = call.getJSONObject("function")
                    blocks.put(JSONObject().put("type", "tool_use").put("id", call.getString("id"))
                        .put("name", fn.getString("name")).put("input", JSONObject(fn.getString("arguments"))))
                }
            }
            if (blocks.length() > 0) turns.put(JSONObject().put("role", if (role == "tool") "user" else role).put("content", blocks))
        }
        body.put("messages", turns)
        if (system.isNotEmpty()) body.put("system", system.joinToString("\n\n"))
        if (tools.length() > 0) body.put("tools", JSONArray(tools.objects().map { entry ->
            val fn = entry.getJSONObject("function")
            JSONObject().put("name", fn.getString("name")).put("description", fn.optString("description"))
                .put("input_schema", fn.getJSONObject("parameters"))
        }))
        return body
    }

    private suspend fun checkResponse(response: HttpResponse) {
        if (response.status.value !in 200..299) throw NetLlmClient.httpError(response.status.value)
    }

    private suspend fun <T> exchange(block: suspend () -> T): T = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: IOException) {
        throw NetLlmException(NetLlmError.Network)
    } catch (e: JSONException) {
        throw NetLlmException(NetLlmError.Format)
    }

    suspend fun models(client: HttpClient, endpoint: String, key: String, custom: List<HeaderEntry>): List<String> = exchange {
        OpenAiEndpoint.bases(endpoint)
        val base = endpoint.trimEnd('/').removeSuffix("/messages") + "/models?limit=100"
        val ids = linkedSetOf<String>()
        var cursor = ""
        do {
            val url = if (cursor.isEmpty()) base else base + "&after_id=" + URLEncoder.encode(cursor, "UTF-8")
            val page = client.consume(url, headers(key, custom)) { response ->
                checkResponse(response)
                JSONObject(response.limitedText(2_000_000, "模型列表过大"))
            }
            val previous = ids.size
            ids.addAll(page.getJSONArray("data").objects().map { it.getString("id") })
            cursor = page.optString("last_id")
        } while (page.optBoolean("has_more") && cursor.isNotBlank() && ids.size > previous && ids.size < 10_000)
        ids.toList()
    }

    suspend fun json(client: HttpClient, preset: LlmPreset, key: String, custom: List<HeaderEntry>,
                     system: String, user: String, probe: Boolean, trace: NetworkTrace?): NetReply = exchange {
        val messages = JSONArray().put(JSONObject().put("role", "system").put("content", system))
            .put(JSONObject().put("role", "user").put("content", user))
        val body = request(preset.model, messages, JSONArray(), if (probe) 1024 else NetLlmClient.MAX_JSON_OUTPUT_TOKENS, false)
        client.consume(preset.baseUrl, headers(key, custom), body.toString().encodeToByteArray()) { response ->
            trace?.http(response.status.value)
            checkResponse(response)
            val result = JSONObject(response.limitedText(2_000_000, "模型回复过长"))
            val text = result.getJSONArray("content").objects().filter { it.optString("type") == "text" }
                .joinToString("") { it.getString("text") }
            val usage = result.optJSONObject("usage")
            val cached = usage?.optLong("cache_read_input_tokens") ?: 0L
            val input = (usage?.optLong("input_tokens") ?: 0L) + cached + (usage?.optLong("cache_creation_input_tokens") ?: 0L)
            val reply = NetReply(text, input, usage?.optLong("output_tokens") ?: 0L, cached)
            trace?.usage(reply)
            if (result.optString("stop_reason") == "max_tokens") throw NetLlmException(NetLlmError.Truncated, usage = reply, truncated = true)
            if (text.isBlank()) throw NetLlmException(NetLlmError.Format)
            reply
        }
    }

    suspend fun stream(client: HttpClient, preset: LlmPreset, key: String, custom: List<HeaderEntry>, messages: JSONArray,
                       tools: JSONArray, onText: (String) -> Unit, onUsage: (Long, Long) -> Unit,
                       trace: NetworkTrace): NetStreamReply = exchange {
        val body = request(preset.model, messages, tools, 4096, true)
        client.consume(preset.baseUrl, headers(key, custom), body.toString().encodeToByteArray()) { response ->
            trace.http(response.status.value)
            checkResponse(response)
            val channel = response.bodyAsChannel()
            val text = StringBuilder()
            val calls = mutableListOf<NetToolCall>()
            var input = 0L
            var cached = 0L
            var output = 0L
            var truncated = false
            var tool: JSONObject? = null
            val arguments = StringBuilder()
            while (true) {
                val line = channel.readUTF8Line(256_000) ?: throw NetLlmException(NetLlmError.Network)
                if (!line.startsWith("data:")) continue
                val event = JSONObject(line.substringAfter(':').trim())
                when (event.getString("type")) {
                    "error" -> throw NetLlmException(NetLlmError.Server)
                    "message_start" -> {
                        val usage = event.getJSONObject("message").getJSONObject("usage")
                        cached = usage.optLong("cache_read_input_tokens")
                        input = usage.optLong("input_tokens") + usage.optLong("cache_creation_input_tokens") + cached
                    }
                    "content_block_start" -> {
                        val block = event.getJSONObject("content_block")
                        tool = block.takeIf { it.optString("type") == "tool_use" }
                        arguments.setLength(0)
                    }
                    "content_block_delta" -> {
                        val delta = event.getJSONObject("delta")
                        when (delta.getString("type")) {
                            "text_delta" -> delta.getString("text").let { text.append(it); onText(it) }
                            "input_json_delta" -> arguments.append(delta.getString("partial_json"))
                        }
                    }
                    "content_block_stop" -> {
                        tool?.let { calls += NetToolCall(it.getString("id"), it.getString("name"),
                            arguments.toString().ifBlank { it.optJSONObject("input")?.toString() ?: "{}" }, null) }
                        tool = null
                    }
                    "message_delta" -> {
                        output = event.optJSONObject("usage")?.optLong("output_tokens") ?: output
                        truncated = event.optJSONObject("delta")?.optString("stop_reason") == "max_tokens"
                    }
                    "message_stop" -> break
                }
            }
            val usage = NetReply(text.toString(), input, output, cached)
            trace.usage(usage)
            onUsage(input, output)
            if (truncated) throw NetLlmException(NetLlmError.Truncated, usage = usage, truncated = true)
            if (text.isEmpty() && calls.isEmpty()) throw NetLlmException(NetLlmError.Format)
            NetStreamReply(text.toString(), calls, null)
        }
    }
}
