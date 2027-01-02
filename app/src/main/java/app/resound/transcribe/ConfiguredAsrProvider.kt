package app.resound.transcribe

import app.resound.diagnostics.FailureNotes
import app.resound.diagnostics.LlmDiagnostics
import app.resound.diagnostics.SupportFeature
import app.resound.diagnostics.localProblemRef
import app.resound.diagnostics.DiagnosticService
import app.resound.diagnostics.ServiceDiagnostics
import app.resound.diagnostics.ServiceFailure

import app.resound.net.AudioUpload
import app.resound.net.androidNetwork
import app.resound.net.customRecognize
import app.resound.net.qwenRecognize
import app.resound.net.defaultAndroidHttp

import android.content.Context
import app.resound.official.OfficialCloudAsr
import app.resound.transcribe.local.LocalAsrProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.TimeUnit

/** 自定义服务共用长超时客户端，按接口发送 OpenAI multipart 或千问 JSON。 */
class CustomAsrProvider(
    private val settings: AndroidTranscribeSettings,
    private val attemptTimeoutMillis: Long = 15 * 60_000L,
    private val hotwords: () -> List<String> = { emptyList() },
) : AsrProvider {
    internal var extraService: ExtraService? = null
    override suspend fun recognize(audio: AsrAudio, key: String, beforeAudio: suspend () -> Unit): AsrResult {
        if (extraService != null || audio.format !in settings.convertFormats() || audio.format !in setOf("ogg", "m4a"))
            return sendOriginal(audio, key, beforeAudio)
        return withContext(Dispatchers.IO) {
            val cache = settings.formatCache
            val wav = java.io.File.createTempFile("converted-", ".wav", cache)
            try {
                val raw = java.io.File.createTempFile("converted-", ".pcm", cache)
                try {
                    AsrAudioReader(cache).decodeForExport(audio.file, raw)
                    val size = raw.length()
                    require(size in 1..Int.MAX_VALUE.toLong()-36)
                    val header = java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                        .put("RIFF".toByteArray()).putInt(size.toInt()+36).put("WAVEfmt ".toByteArray()).putInt(16)
                        .putShort(1).putShort(1).putInt(16000).putInt(32000).putShort(2).putShort(16)
                        .put("data".toByteArray()).putInt(size.toInt()).array()
                    wav.outputStream().use { out -> out.write(header); raw.inputStream().use { it.copyTo(out) } }
                } finally { raw.delete() }
                sendOriginal(audio.copy(file = wav, format = "wav"), key, beforeAudio)
            } finally { wav.delete() }
        }
    }

    internal suspend fun probeFormat(format: String, bytes: ByteArray, duration: Long, key: String) =
        recognize(AudioUpload("demo.$format", format, bytes.size.toLong()) { it(bytes) }, duration, false, key, {}, probe = true)

    private suspend fun sendOriginal(audio: AsrAudio, key: String, beforeAudio: suspend () -> Unit): AsrResult =
        recognize(AudioUpload(audio.file.name, audio.format, audio.file.length()) { consume ->
            audio.file.inputStream().use { input ->
                val bytes = ByteArray(8192)
                while (true) {
                    kotlinx.coroutines.currentCoroutineContext().ensureActive()
                    val n = input.read(bytes)
                    if (n < 0) break
                    consume(bytes.copyOf(n))
                }
            }
        }, audio.durationMillis, audio.separateSpeakers, key, beforeAudio)

    /** 议题 #113：测试发一段真实人声，全零静音会被部分网关当成坏请求拒掉。 */
    internal suspend fun testConnection(key: String, sample: ByteArray): AsrResult =
        recognize(AudioUpload(TEST_SAMPLE, "wav", sample.size.toLong()) { it(sample) },
            TestSample.durationMillis(sample), false, key, {}, probe = true).usableTranscript()

    private suspend fun recognize(upload: AudioUpload, duration: Long, separateSpeakers: Boolean, key: String,
        beforeAudio: suspend () -> Unit, probe: Boolean = false): AsrResult = withContext(Dispatchers.IO) {
        // 同一段的路径探测、格式协商和正文收发共用时限。外层取消仍交给队列按中断处理。
        withTimeoutOrNull(attemptTimeoutMillis) {
            request(upload, duration, separateSpeakers, key, beforeAudio, probe)
        } ?: throw AsrException(AsrError.Timeout)
    }

    private suspend fun request(upload: AudioUpload, duration: Long, separateSpeakers: Boolean, key: String,
        beforeAudio: suspend () -> Unit, probe: Boolean): AsrResult {
        if (app.resound.location.PrivacyFence.blocked) throw AsrException(AsrError.Interrupted)
        val extra = extraService
        val api = if (extra == null) settings.customApi.value else CustomAsrApi.OpenAi
        val speakerFormat = if (extra == null) settings.customSpeakerFormat.value else CustomSpeakerFormat.Auto
        val attachPrompt = !probe && (extra?.attachHotwords ?: settings.customPrompt.value)
        val headers = if (extra == null) settings.headers(TranscribeSource.Custom.name) else emptyList()
        val endpoint = extra?.url ?: settings.customEndpoint
        val model = extra?.model ?: settings.customModel
        val mode = if (extra == null) settings.customEndpointMode else CustomEndpointMode.Full
        val urls = runCatching { if (api == CustomAsrApi.Qwen) listOf(fullEndpoint(endpoint)) else transcriptionEndpoints(endpoint, mode) }.onFailure {
            FailureNotes.record("transcribe/ConfiguredAsrProvider.kt:19", it)
        }.getOrElse { throw AsrException(AsrError.Protocol) }
        // 议题 #46：慢速链路（如约 7 KB/s 的中继）上传一段录音要几十秒，中途偶尔卡住；
        // 上传不能沿用默认的 10 秒写入限制，总时限也要容得下“上传 + 服务端转写”。固定值，避免每次新建一套网络客户端。
        val http = defaultAndroidHttp.newBuilder().connectTimeout(30,TimeUnit.SECONDS).writeTimeout(2,TimeUnit.MINUTES)
            .readTimeout(12,TimeUnit.MINUTES).callTimeout(attemptTimeoutMillis,TimeUnit.MILLISECONDS).retryOnConnectionFailure(false)
            .followRedirects(false).followSslRedirects(false).build()
        val network = androidNetwork(http)
        val checkedUpload: suspend () -> Unit = {
            if (app.resound.location.PrivacyFence.blocked) throw AsrException(AsrError.Interrupted)
            beforeAudio()
        }
        return try {
            if (api == CustomAsrApi.Qwen) {
                qwenRecognize(network, urls.single(), key, headers, upload, duration, model,
                    if (attachPrompt) hotwords() else emptyList(), checkedUpload, separateSpeakers)
            } else {
                val sendHotwords = !probe && (mode == CustomEndpointMode.Auto || attachPrompt)
                val words = if (sendHotwords) hotwords() else emptyList()
                val prompt = Hotwords.customPrompt(words).ifEmpty { null }
                customRecognize(network, urls, key, headers, upload, duration, model, prompt,
                    java.util.UUID.randomUUID().toString(), checkedUpload, separateSpeakers,
                    if (extra == null) settings.customFormats(endpoint, model, mode) else null, speakerFormat, words)
            }
        } catch (e: java.io.IOException) {
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            if (e.isModelServiceTimeout()) throw AsrException(AsrError.Timeout, unsent = e.isModelServiceUnsent())
            throw AsrException(AsrError.Network, detail = modelServiceError(endpoint, e, AsrError.Network.human),
                unsent = e.isModelServiceUnsent())
        }
    }
}
internal const val TEST_SAMPLE = "asr-test.wav"

/** 测试连接用的人声样本：assets/asr-test.wav，16 kHz 单声道 16 位 PCM。 */
internal object TestSample {
    fun durationMillis(wav: ByteArray): Long {
        val buffer = java.nio.ByteBuffer.wrap(wav).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        val byteRate = buffer.getInt(28)
        val data = buffer.getInt(40)
        require(byteRate > 0 && data > 0) { "测试音频格式不对" }
        return data * 1_000L / byteRate
    }
}

class ConfiguredAsrProvider(
    context: Context,
    private val settings: AndroidTranscribeSettings,
    official: OfficialCloudAsr? = null,
    officialNetwork: () -> Boolean = { false },
    hotwords: () -> List<String> = { emptyList() },
) : SourceAsrProvider {
    // 卡 243：失败记进「联系客服」的最近问题；卡 244：按服务商记近期结论
    private val supportDiagnostics = LlmDiagnostics(context)
    private val diagnostics = ServiceDiagnostics(context)
    private suspend fun <T> supportTracked(request: suspend () -> T): T =
        try { request() }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            supportDiagnostics.problem(SupportFeature.Asr, e, localProblemRef())
            throw e
        }
    private fun tracked(provider: AsrProvider) = object : AsrProvider {
        override suspend fun recognize(audio: AsrAudio, key: String, beforeAudio: suspend () -> Unit): AsrResult =
            supportTracked { provider.recognize(audio, key, beforeAudio) }
    }
    private val local = tracked(LocalAsrProvider(context, settings, hotwords))
    private val customProvider = CustomAsrProvider(settings, hotwords = hotwords)
    private val testSample by lazy { context.assets.open(TEST_SAMPLE).use { it.readBytes() } }
    private val custom = tracked(customProvider)
    private val cloud = official?.let { OfficialAsrProvider(it, local, officialNetwork) } ?: local
    override suspend fun recognize(audio:AsrAudio,key:String,beforeAudio:suspend()->Unit):AsrResult =
        recognize(settings.source.value.takeUnless { it == TranscribeSource.OfficialCloud } ?: TranscribeSource.Local, audio, key, beforeAudio)
    override suspend fun recognize(source: TranscribeSource, audio: AsrAudio, key: String, beforeAudio: suspend () -> Unit): AsrResult = when(source){
        TranscribeSource.Doubao, TranscribeSource.Local -> local.recognize(audio,key,beforeAudio)
        TranscribeSource.Custom -> diagnose(settings.customDiagnosticService()) { custom.recognize(audio, key, beforeAudio) }
        TranscribeSource.OfficialCloud->cloud.recognize(audio,"",beforeAudio)
    }

    internal suspend fun testCloudConnection(source: TranscribeSource, key: String, plan: Boolean): CustomCapability? =
        when (source) {
            TranscribeSource.Custom -> customProvider.testConnection(key, testSample).customCapability
            else -> error("当前转写服务不支持测试连接")
        }

    private suspend fun diagnose(service: DiagnosticService, request: suspend () -> AsrResult): AsrResult {
        try {
            return request().also { diagnostics.clear(service) }
        } catch (e: AsrException) {
            if (e.type !in setOf(AsrError.Audio, AsrError.Storage, AsrError.Interrupted))
                diagnostics.record(service, ServiceFailure.from(e))
            throw e
        }
    }
}
