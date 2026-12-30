package app.resound.transcribe.local

import com.k2fsa.sherpa.onnx.*
import java.io.File

internal fun localRecognizerKey(spec: ModelSpec, dir: File, language: LocalAsrLanguage) =
    "${spec.id}:${File(dir, spec.modelName).lastModified()}:${language.code}"

/** CPU 和 QNN 共用语言参数，不更换模型权重。 */
internal fun localRecognizerConfig(backend: LocalBackend, language: LocalAsrLanguage, spec: ModelSpec, dir: File, libs: String) =
    if (spec == LocalModels.xAsr) {
        require(backend == LocalBackend.Cpu)
        OfflineRecognizerConfig(modelConfig = OfflineModelConfig(
            transducer = OfflineTransducerModelConfig(encoder = File(dir, spec.modelName).path,
                decoder = File(dir, LocalModels.xDecoder).path, joiner = File(dir, LocalModels.xJoiner).path),
            tokens = File(dir, "tokens.txt").path, modelType = "transducer", provider = "cpu", numThreads = 2))
    } else OfflineRecognizerConfig(modelConfig = OfflineModelConfig(
        provider = if (backend == LocalBackend.Npu) "qnn" else "cpu", numThreads = 2, debug = false,
        tokens = File(dir, "tokens.txt").path,
        senseVoice = OfflineSenseVoiceModelConfig(model = File(dir, spec.modelName).path, language = language.code,
            useInverseTextNormalization = true, qnnConfig = if (backend == LocalBackend.Npu)
                QnnConfig(backendLib = "$libs/libQnnHtp.so", systemLib = "$libs/libQnnSystem.so", contextBinary = File(dir, spec.modelName).path)
            else QnnConfig())))

/** Zipformer 的分词可能在每个汉字前带空格。按最终文本对齐，保留中英混排与逐词时间。 */
internal fun alignedXAsrTokens(text: String, tokens: Array<String>): List<String> {
    var offset = 0
    val aligned = tokens.map { token ->
        val word = token.trim()
        if (word.isEmpty()) return@map ""
        val start = offset
        while (offset < text.length && text[offset].isWhitespace()) offset++
        if (!text.startsWith(word, offset)) return emptyList()
        offset += word.length
        text.substring(start, offset)
    }
    return if (text.substring(offset).isBlank()) aligned else emptyList()
}
