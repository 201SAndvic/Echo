package app.resound.transcribe.local

import app.resound.diagnostics.FailureNotes

import android.content.Context
import app.resound.transcribe.awaitResponse
import android.os.Build
import androidx.work.*
import app.resound.R
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.pm.ServiceInfo
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.map
import okhttp3.OkHttpClient
import okhttp3.Request
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

enum class LocalModel(val title: String) {
    SenseVoice("SenseVoice Small INT8"), XAsr("X-ASR 中英标点版")
}

data class ModelFile(val name: String, val bytes: Long, val sha256: String)

data class ModelSpec(val id: String, val url: String, val archiveBytes: Long, val archiveHash: String,
    val modelName: String, val modelBytes: Long, val modelHash: String, val needsTokens: Boolean = true,
    val fallbackUrls: List<String> = emptyList(), val extraFiles: List<ModelFile> = emptyList())
/**
 * 骁龙芯片 → NPU 模型。全部取自 sherpa-onnx asr-models-qnn-binary 同一批预编译（2025-12-09），
 * 与 App 打包的 1.13.8 QNN 运行库配套；htp 是该芯片的 NPU 代际，APK 里要带对应的 Stub/Skel。
 */
internal data class NpuModel(val soc: String, val htp: String, val archiveBytes: Long, val archiveHash: String,
    val modelBytes: Long, val modelHash: String) {
    fun spec(): ModelSpec {
        return ModelSpec("sense-${soc.lowercase()}-v1",
            "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models-qnn-binary/sherpa-onnx-qnn-$soc-binary-30-seconds-sense-voice-zh-en-ja-ko-yue-2024-07-17-int8.tar.bz2",
            archiveBytes, archiveHash, "model.bin", modelBytes, modelHash)
    }
}

internal object NpuModels {
    val all = listOf(
        NpuModel("SM8450", "V69", 161983695, "ea198aac76d9eb2322d9d4e409f5fe9b16c82cb0a0d62e5a54f05af913aa7762",
            252768256, "7bed20ce2ca8217fbd831f1f85142db9a28f416171a31fd42b5d6ea616b682a5"),
        NpuModel("SM8475", "V69", 161984402, "c5eb7ea699bc6bd96f2776fb85d9dadb451f3a9076c38edfdc78142c641db9a4",
            252768256, "b06404e6c08ca66611e23eedd3f0b669e8f323340e5f2ba56facb989a3d08f2b"),
        NpuModel("SM8550", "V73", 162004087, "1a4225c6604213bef635d4f0e123c53c0cf3b4043ad504d3e6cfd66d0fb459a6",
            255938560, "1a02a1cc723244b8381662599cb5602f5cff6151c04c091fec5ed0cf9bd68ad6"),
        NpuModel("SM8750", "V79", 161895460, "5a79c520de6d169fa7fff30e2057d925fa6244a1fbe7b4386173f3fbc16fbb37",
            255479808, "3f027254a688f5149f9cbda599515b0bd23f5c3727f65618c2626940f3c4d78b"),
        NpuModel("SM8850", "V81", 161972440, "0da0148f3969ba496d6d0f137e2a99101a7c7f6fc11bcc3bcca59382394b59ce",
            255635456, "660c02f90dc44eccd839e44f5df62f591a74e7aefb6006baa0e8722ecedc7b86"),
        NpuModel("SM8650", "V75", 161991500, "8d050c08b01898b73144329be150cb4d4cc8802d72d6cae6add16e96fb7f0ef5",
            255995904, "f66bc5b70ce1d0c7c5abab3f45bbe59fdc266952ab6defc99d9864149ffd0098"),
    )
    /** 系统报的芯片型号可能带后缀（如 SM8750-AC、SM8650P），只认前面的 SMxxxx */
    fun normalize(soc: String?): String = Regex("^SM\\d{4}(?!\\d)").find(soc.orEmpty().trim().uppercase())?.value.orEmpty()
    fun forSoc(soc: String?): NpuModel? = normalize(soc).let { s -> all.firstOrNull { it.soc == s } }
}

object LocalModels {
    val npu: ModelSpec get() = if (bundled) dualNpu else singleNpu

    fun dualReady(context: Context): Boolean =
        dualNpu.modelHash == QnnPool.DUAL_HASH && ready(context, dualNpu)


    const val bundled = app.resound.BuildConfig.BUNDLED_ASR
    const val xDecoder = "decoder-epoch-99-avg-1.onnx"
    const val xJoiner = "joiner-epoch-99-avg-1.int8.onnx"
    val xAsr = ModelSpec("x-asr-zh-en-punct-20260603",
        "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-x-asr-zipformer-transducer-zh-en-punct-int8-2026-06-03.tar.bz2",
        136396739, "5d02c36d7b44e886b7c8f0d8e051f8713acab96c264bb6ef9e718be39a6a2224",
        "encoder-epoch-99-avg-1.int8.onnx", 161015713, "7f6aa62056efd8af9da13e0faa81cd3f284d2fb2e3b63de56fd2dfd3450910dc",
        extraFiles = listOf(
            ModelFile(xDecoder, 11309084, "72f47405d3c1033bebccbef82f90071e7b4ba3e71b9c986f2b74244b25723aed"),
            ModelFile(xJoiner, 2581422, "aedb7fa697b2ab43f20499826fff7c997eea7d67db77be97769aeeeb726e63b3"),
            ModelFile("tokens.txt", 58806, "b818a60878b9aae978cbb8ad594acbd403d76d1af2e31ef4197c84e2dbdba27c"),
        ))
    const val releaseSource = "GitHub · k2-fsa/sherpa-onnx"
    val cpu = ModelSpec("sense-cpu-v1", "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-int8-2024-07-17.tar.bz2",163002883,
        "7d1efa2138a65b0b488df37f8b89e3d91a60676e416f515b952358d83dfd347e", "model.int8.onnx",239233841,"c71f0ce00bec95b07744e116345e33d8cbbe08cef896382cf907bf4b51a2cd51")
    /** 本机芯片对应的 NPU 模型；芯片不在表里时给 SM8650 的（只作占位，npuSupported() 为假时不会下载或使用） */
    internal val singleNpu: ModelSpec by lazy { (NpuModels.forSoc(soc()) ?: NpuModels.forSoc("SM8650")!!).spec() }
    val dualNpu: ModelSpec by lazy {
        if (app.resound.BuildConfig.QNN_DUAL && NpuModels.normalize(soc()) == "SM8650")
            singleNpu.copy(id = "sense-sm8650-dual-v1", modelName = "dual.bin",
                modelBytes = QnnPool.DUAL_BYTES, modelHash = QnnPool.DUAL_HASH)
        else singleNpu
    }
    /** 系统报的芯片型号；安卓 12 以前拿不到，返回空 */
    fun soc(): String = if (Build.VERSION.SDK_INT >= 31) Build.SOC_MODEL.orEmpty() else ""
    val speakers = ModelSpec("speakers-v2", "https://github.com/k2-fsa/sherpa-onnx/releases/download/speaker-segmentation-models/sherpa-onnx-pyannote-segmentation-3-0.tar.bz2", 6958444,
        "24615ee884c897d9d2ba09bb4d30da6bb1b15e685065962db5b02e76e4996488", "model.onnx", 5992913,
        "220ad67ca923bef2fa91f2390c786097bf305bceb5e261d4af67b38e938e1079", false)
    fun speakersEnabled(context: Context) = ready(context, speakers) && context.getSharedPreferences("local-asr",0).getBoolean("speakers-enabled", true)
    /** retry=true：不管原来的下载卡在哪（排队、龟速、早已无响应），都换一个新任务从断点接着下 */
    fun enqueueSpeakers(context: Context, retry: Boolean = false) =
        enqueueDownload(context, SPEAKERS_WORK, workDataOf("speakers" to true, "manual" to true), retry)
    private fun enqueueDownload(context: Context, name: String, data: Data, retry: Boolean) {
        WorkManager.getInstance(context).enqueueUniqueWork(name, if (retry) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<ModelDownloadWork>().setInputData(data)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(if (bundled) NetworkType.NOT_REQUIRED else NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS).build())
    }
    const val SHORT_WORK = "sense-short"
    fun enqueueShort(context: Context) = enqueueDownload(context, SHORT_WORK,
        workDataOf("manual" to true, "short" to true, "backend" to LocalBackend.Npu.name), false)

    const val SPEAKERS_WORK = "speaker-model"
    fun downloadKey(backend: LocalBackend, model: LocalModel) = if (model == LocalModel.XAsr) model.name else backend.name
    fun workName(backend: LocalBackend, model: LocalModel = LocalModel.SenseVoice) = "local-model-${downloadKey(backend, model)}"
    /** 下载任务的真实状态（RUNNING/ENQUEUED 才算在下载）；界面不能只看上次写下的进度文字，进程被杀后那段文字会一直停着 */
    fun downloadActive(context: Context, name: String) = WorkManager.getInstance(context).getWorkInfosForUniqueWorkFlow(name)
        .map { infos -> infos.firstOrNull { !it.state.isFinished }?.state }
    fun spec(backend: LocalBackend, model: LocalModel = LocalModel.SenseVoice) = when (model) {
        LocalModel.XAsr -> { require(backend == LocalBackend.Cpu); xAsr }
        LocalModel.SenseVoice -> if (backend == LocalBackend.Npu) npu else cpu
    }
    fun directory(context: Context, spec: ModelSpec) = File(context.noBackupFilesDir, "asr-models/${spec.id}")
    /** NPU 检查结果的有效范围：App 版本或 NPU 模型文件变了就要重查 */
    fun npuCheckKey(context: Context): String {
        val version = context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode
        return "$version:${npu.id}:${Build.VERSION.INCREMENTAL}:${File(directory(context, npu), npu.modelName).lastModified()}"
    }
    fun ready(context: Context, spec: ModelSpec): Boolean {
        val d = directory(context, spec)
        return ModelVerification.matches(d,spec) || ModelVerification.legacy(d,spec)
    }
    internal fun missingBackends(facts: LocalFacts): List<LocalBackend> = buildList {
        if (!facts.cpuReady) add(LocalBackend.Cpu)
        if (facts.wish == LocalBackend.Npu && facts.npuSupported && !facts.npuReady)
            add(LocalBackend.Npu)
    }
    fun supportedSoc(soc: String) = NpuModels.forSoc(soc) != null
    fun npuSupported(): Boolean = Build.VERSION.SDK_INT >= 31 && supportedSoc(soc())
    /** 不支持 NPU 时给用户看的原因（#64：要说清是哪颗芯片、为什么不行） */
    fun npuUnsupportedReason(): String {
        val soc = soc()
        return when {
            Build.VERSION.SDK_INT < 31 -> "安卓 12 以下读不到芯片型号，本机识别默认使用 CPU。"
            soc.isBlank() -> "系统没有报出芯片型号，本机识别默认使用 CPU。"
            NpuModels.normalize(soc).isBlank() -> "您的手机芯片（$soc）不是骁龙，暂不支持 NPU 识别，本机识别默认使用 CPU。"
            else -> "您的手机芯片（$soc）暂无适配的 NPU 模型，本机识别默认使用 CPU。"
        }
    }
    fun hash(file: File): String = MessageDigest.getInstance("SHA-256").let { digest ->
        file.inputStream().buffered().use { input -> val b = ByteArray(128 * 1024); while (true) { val n=input.read(b);if(n<0)break;digest.update(b,0,n) } }
        digest.digest().joinToString("") { "%02x".format(it) }
    }
    fun enqueue(context: Context, backend: LocalBackend, retry: Boolean = false, model: LocalModel = LocalModel.SenseVoice) {
        if (model == LocalModel.XAsr && backend != LocalBackend.Cpu) return
        if (backend == LocalBackend.Npu && !npuSupported()) return
        enqueueDownload(context, workName(backend, model), workDataOf("backend" to backend.name, "model" to model.name, "manual" to true), retry)
    }
}

class ModelDownloadWork(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private val prefs = context.getSharedPreferences("local-asr", Context.MODE_PRIVATE)
    private lateinit var backend: LocalBackend
    private val model = LocalModel.valueOf(inputData.getString("model") ?: LocalModel.SenseVoice.name)
    private var speakers = false
    private val short = inputData.getBoolean("short", false)
    private fun status(text: String) { prefs.edit().putString("download-${if (short) "Short" else if (speakers) "Speakers" else LocalModels.downloadKey(backend, model)}",text).apply() }
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        // 旧版在授权时排队的任务没有用户主动下载标记。保留断点，等用户点击下载。
        if (!inputData.getBoolean("manual", false)) return@withContext Result.success()
        speakers = inputData.getBoolean("speakers", false)
        backend = if (speakers) LocalBackend.Cpu else runCatching { LocalBackend.valueOf(inputData.getString("backend") ?: "") }.onFailure {
            FailureNotes.record("transcribe/local/LocalModels.kt:88", it)
        }.getOrElse { return@withContext Result.failure() }
        if (backend == LocalBackend.Npu && !LocalModels.npuSupported()) { status("您的手机暂不支持 NPU 识别，请下载 CPU 模型");return@withContext Result.failure() }
        val spec=if(speakers) LocalModels.speakers else LocalModels.spec(backend, model);val dir=LocalModels.directory(applicationContext,spec)
        if(!short && LocalModels.ready(applicationContext,spec)){status("已下载并校验");return@withContext Result.success()}
        val archive=File(applicationContext.noBackupFilesDir,"${spec.id}.part")
        val staging=File(dir.parentFile,"${spec.id}.staging")
        // “重试”会替换旧任务，旧任务可能还没完全停下；同一个文件只让一个任务写
        val lock = synchronized(locks) { locks.getOrPut(spec.id) { kotlinx.coroutines.sync.Mutex() } }
        lock.lock()
        try {
            if (short) {
                setForeground(getForegroundInfo())
                val profile = requireNotNull(ShortSpeech.forDevice(LocalModels.soc(), spec))
                profile.download(applicationContext, spec, ::status)
                status("已下载并校验")
                return@withContext Result.success()
            }
            if (LocalModels.bundled && model != LocalModel.XAsr) {
                status("正在准备内置模型")
                BundledAsr.install(applicationContext, spec)
                android.util.Log.i("TaoRoute", "ready=${spec.id}")
                status("已就绪")
                return@withContext Result.success()
            }
            setForeground(getForegroundInfo())
            if(applicationContext.noBackupFilesDir.usableSpace < (if(speakers) 30_000_000L else 650_000_000L)) {status("空间不足，请预留至少 650 MB");return@withContext Result.failure()}
            status("连接 ${LocalModels.releaseSource}…")
            try { downloadModelFile(spec,archive,::status) }
            catch(e: java.io.IOException) {
                // 断网、龟速：保留已下载的部分，自动再试几次；用尽后等用户点“重试”
                if(runAttemptCount < AUTO_RETRIES) {status("下载中断，稍后自动接着下（第 ${runAttemptCount+1}/$AUTO_RETRIES 次）· 也可点重试");return@withContext Result.retry()}
                throw e
            }
            staging.deleteRecursively();staging.mkdirs()
            status("解压与校验模型…")
            TarArchiveInputStream(BZip2CompressorInputStream(archive.inputStream().buffered())).use { tar ->
                while(true) {
                    kotlin.coroutines.coroutineContext.ensureActive()
                    val entry=tar.nextTarEntry ?: break
                    val name=entry.name.substringAfterLast('/')
                    if (!entry.isFile) continue
                    val max = when (name) {
                        spec.modelName -> spec.modelBytes
                        "tokens.txt", "LICENSE" -> 1_000_000L
                        else -> spec.extraFiles.find { it.name == name }?.bytes ?: continue
                    }
                    check(entry.size in 1..max)
                    File(staging,name).outputStream().use { tar.copyTo(it) }
                }
            }
            check(File(staging,spec.modelName).length()==spec.modelBytes && LocalModels.hash(File(staging,spec.modelName))==spec.modelHash)
            if(spec.needsTokens)check(File(staging,"tokens.txt").length() in 1..1_000_000)
            check(ModelVerification.verifyExtras(staging, spec))
            ModelVerification.record(staging,spec)
            dir.parentFile?.mkdirs();dir.deleteRecursively();check(staging.renameTo(dir))
            archive.delete();status("已下载并校验")
            Result.success()
        } catch(e: kotlinx.coroutines.CancellationException){status(if (LocalModels.bundled) "准备已暂停" else "下载已暂停，可点击继续");throw e}
        catch(caught: Exception){
            FailureNotes.record("transcribe/local/LocalModels.kt:127", caught)
           status(when {
               !LocalModels.bundled -> "下载未完成，请检查网络后重试；已校验失败的文件会重新下载"
               caught.message == "space" -> "本机空间不足，请清理后重试"
               else -> "内置模型准备失败，请重试"
           });Result.failure()}
        finally{staging.deleteRecursively();lock.unlock()}
    }
    private companion object {
        const val AUTO_RETRIES = 3
        val locks = mutableMapOf<String, kotlinx.coroutines.sync.Mutex>()
    }
    override suspend fun getForegroundInfo(): ForegroundInfo {
        applicationContext.getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel("local-model","本地模型下载",NotificationManager.IMPORTANCE_LOW))
        return ForegroundInfo(3010+if(speakers)2 else if(model == LocalModel.XAsr)3 else if(::backend.isInitialized && backend==LocalBackend.Npu)1 else 0,
            NotificationCompat.Builder(applicationContext,"local-model").setSmallIcon(R.drawable.ic_notify).setContentTitle(if(
                speakers) "正在下载说话人分段模型" else "正在下载 ${model.title}").setOngoing(true).build(),ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
    }
}

/** ASR 与搜索共用的有界、可取消下载；只有完整 SHA-256 通过后才返回。 */
suspend fun downloadModelFile(spec: ModelSpec, target: File, status: (String) -> Unit = {},
    stallWindowNanos: Long = STALL_WINDOW_NANOS, stallMinBytes: Long = STALL_MIN_BYTES) {
    coroutineContext.ensureActive()
    if (target.length() >= spec.archiveBytes) {
        if (target.length() == spec.archiveBytes && LocalModels.hash(target) == spec.archiveHash) return
        target.delete()
    }
    var failure: IOException? = null
    for ((index, url) in (listOf(spec.url) + spec.fallbackUrls).distinct().withIndex()) {
        coroutineContext.ensureActive()
        if (index > 0) status("正在切换备用下载源…")
        // 跨源续传可能沿用旧任务的损坏前缀；校验失败后允许当前源完整重下一次。
        var canRestart = target.length() > 0
        while (true) {
            try {
                downloadFromSource(spec, url, target, status, stallWindowNanos, stallMinBytes)
                status("校验下载文件…")
                coroutineContext.ensureActive()
                if (LocalModels.hash(target) != spec.archiveHash) {
                    target.delete()
                    if (canRestart) {
                        canRestart = false
                        status("文件校验未通过，正在重新下载…")
                        continue
                    }
                    throw IOException("Model checksum mismatch")
                }
                coroutineContext.ensureActive()
                return
            } catch (e: IOException) {
                coroutineContext.ensureActive() // 取消任务不能触发备用源下载。
                failure = e
                break
            }
        }
    }
    throw failure ?: IOException("No model download source")
}

private suspend fun downloadFromSource(spec: ModelSpec, url: String, target: File, status: (String) -> Unit,
    stallWindowNanos: Long, stallMinBytes: Long) {
    val offset = target.length()
    val request = Request.Builder().url(url).header("Accept-Encoding", "identity")
        .apply { if (offset > 0) header("Range", "bytes=$offset-") }.build()
    val client = OkHttpClient.Builder().connectTimeout(30, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()
    val call = client.newCall(request)
    try {
        call.awaitResponse().use { response ->
            if (response.code != 200 && response.code != 206) throw IOException("HTTP ${response.code}")
            val resume = response.code == 206
            if (resume) {
                val range = Regex("bytes ([0-9]+)-([0-9]+)/([0-9]+)")
                    .matchEntire(response.header("Content-Range").orEmpty())
                val start = range?.groupValues?.get(1)?.toLongOrNull()
                val end = range?.groupValues?.get(2)?.toLongOrNull()
                val total = range?.groupValues?.get(3)?.toLongOrNull()
                if (start != offset || end == null || end < offset || end >= spec.archiveBytes || total != spec.archiveBytes)
                    throw IOException("Invalid model Content-Range")
            }
            var count = if (resume) offset else 0L
            var last = count
            var windowAt = System.nanoTime()
            var windowBytes = count
            val body = response.body ?: throw IOException("Empty model response")
            body.byteStream().use { input ->
                java.io.FileOutputStream(target, resume).buffered().use { output ->
                    val buffer = ByteArray(128 * 1024)
                    while (true) {
                        coroutineContext.ensureActive()
                        val n = input.read(buffer)
                        if (n < 0) break
                        count += n
                        if (count > spec.archiveBytes) throw IOException("Model exceeds expected size")
                        output.write(buffer, 0, n)
                        if (count - last >= 1024 * 1024) {
                            status("下载 ${count * 100 / spec.archiveBytes}% · ${count / 1_000_000}/${spec.archiveBytes / 1_000_000} MB")
                            last = count
                        }
                        if (System.nanoTime() - windowAt >= stallWindowNanos) {
                            if (count - windowBytes < stallMinBytes) throw IOException("download stalled")
                            windowAt = System.nanoTime()
                            windowBytes = count
                        }
                    }
                }
            }
            if (count != spec.archiveBytes) throw IOException("Incomplete model download")
        }
    } finally {
        call.cancel()
        client.dispatcher.executorService.shutdown()
        client.connectionPool.evictAll()
    }
}

private const val STALL_WINDOW_NANOS = 90_000_000_000L
private const val STALL_MIN_BYTES = 256 * 1024L
