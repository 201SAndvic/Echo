package app.resound.transcribe

import app.resound.digest.HeaderEntry
import app.resound.location.FenceState
import app.resound.location.PrivacyFence
import app.resound.testing.takeRequestOrFail
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], application = android.app.Application::class)
class TransportFenceTest {
    @Test fun checkExtraTransport() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val values = mutableMapOf<String,String>()
        val settings = AndroidTranscribeSettings(context,app.resound.digest.ServiceHeaders(
            { values[it].orEmpty() }, { k,v -> values[k] = v }, { values.remove(it) }))
        val before = PrivacyFence.state.value
        try {
            MockWebServer().use { server ->
                server.enqueue(MockResponse().setBody("""{"text":"测试成功"}"""))
                settings.saveHeaders(TranscribeSource.Custom.name,listOf(HeaderEntry("X-Primary","primary-only")))
                val extra = ExtraService("extra-demo","测试",server.url("/v1/audio/transcriptions").toString(),"secondary","demo",15,true)
                assertEquals("primary-only",settings.headers(TranscribeSource.Custom.name).single().value)
                val client = extra.provider(settings)
                val sample = context.assets.open(TEST_SAMPLE).use { it.readBytes() }
                PrivacyFence.state.value = FenceState(enabled=true,inside=true,unknown=false)
                val error = runCatching { client.testConnection(extra.token,sample) }.exceptionOrNull()
                assertEquals(AsrError.Interrupted,(error as? AsrException)?.type)
                assertEquals(0,server.requestCount)
                PrivacyFence.state.value = FenceState()
                val response = client.testConnection(extra.token,sample)
                assertEquals("测试成功",response.sentences.first().text)
                val request = server.takeRequestOrFail()
                assertEquals("/v1/audio/transcriptions",request.path)
                assertEquals("Bearer demo",request.getHeader("Authorization"))
                assertNull(request.getHeader("X-Primary"))
                assertTrue(request.body.readUtf8().contains("secondary"))
                var words = listOf("星河渡口", "小棠")
                settings.extra.hotwords = { words }
                val optedIn = ExtraService("opt", "已授权", extra.url, "second", "demo", 15, true, true)
                val file = java.io.File.createTempFile("sample", ".wav", context.cacheDir)
                try {
                    file.writeBytes(sample)
                    val audio = AsrAudio(file, "wav", 5000)
                    suspend fun body(service: ExtraService, probe: Boolean = false): String {
                        server.enqueue(MockResponse().setBody("""{"text":"测试成功"}"""))
                        val provider = service.provider(settings)
                        if (probe) provider.testConnection(service.token, sample)
                        else provider.recognize(audio, service.token) {}
                        return server.takeRequestOrFail().body.readUtf8()
                    }
                    val sent = body(optedIn)
                    assertTrue(sent.contains("name=\"prompt\""))
                    assertTrue(sent.contains("可能出现的词：星河渡口、小棠"))
                    assertFalse(body(extra).contains("name=\"prompt\""))
                    assertFalse(body(optedIn, probe = true).contains("星河渡口"))
                    words = emptyList()
                    assertFalse(body(optedIn).contains("name=\"prompt\""))
                } finally { file.delete() }
            }
        } finally { PrivacyFence.state.value = before }
    }
}
