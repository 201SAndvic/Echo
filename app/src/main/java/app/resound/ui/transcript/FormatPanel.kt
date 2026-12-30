package app.resound.ui.transcript

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.resound.audio.SegmentEncoder
import app.resound.transcribe.*
import app.resound.ui.theme.*
import app.resound.ui.verify.RsCard
import app.resound.ui.verify.ActionButton
import app.resound.ui.verify.ActionKind
import kotlinx.coroutines.*
import java.io.File

internal fun conversionPlan(results: Map<String, String>) =
    if (results["wav"] == "已出字") results.filterValues { it == "服务拒绝此格式" }.keys.toSet() else emptySet()

@Composable
internal fun FormatPanel(settings: AndroidTranscribeSettings) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val id = settings.formatKey()
    var busy by remember { mutableStateOf(false) }
    var status by remember(id) { mutableStateOf("") }
    var convert by remember(id) { mutableStateOf(settings.convertFormats()) }
    val c = Rs.colors
    RsCard(padding = PaddingValues(18.dp)) {
        Text("格式兼容性", style = RsType.body, color = c.text)
        Text("请先保存服务设置。测试会把一句合成语音分别用 WAV、OGG 和 M4A 发给当前服务，可能产生费用。不会使用你的录音。", style = RsType.caption, color = c.textSecondary)
        if (status.isNotEmpty()) Text(status, style = RsType.caption, color = c.text)
        ActionButton(if (busy) "测试中…" else "测试三种格式", ActionKind.Secondary, enabled = !busy) {
            busy = true
            scope.launch {
                try {
                    val results = linkedMapOf<String, String>()
                    val provider = CustomAsrProvider(settings, 60000)
                    val key = settings.credential(TranscribeSource.Custom)
                    for (format in listOf("wav", "ogg", "m4a")) {
                        if (settings.formatKey() != id) break
                        status = "正在测试 ${format.uppercase()}…"
                        results[format] = withContext(Dispatchers.IO) {
                            val raw = File.createTempFile("probe-", ".pcm", context.cacheDir)
                            val out = File(raw.path + "." + format)
                            try {
                                context.assets.open("format-demo.pcm").use { input -> raw.outputStream().use { input.copyTo(it) } }
                                when (format) {
                                    "wav" -> app.resound.digest.writeTodoWav(out, readPcm16(raw))
                                    "m4a" -> SegmentEncoder.encodeAac(raw, out)
                                    else -> {
                                        val file = SegmentEncoder.encode(raw, raw)
                                        if (file != out) { file.delete(); return@withContext "手机无法生成 OGG" }
                                    }
                                }
                                if (settings.formatKey() != id) return@withContext "设置已变化"
                                val result = provider.probeFormat(format, out.readBytes(), raw.length()/32, key)
                                if (result.sentences.any { it.text.isNotBlank() }) "已出字" else "已响应，未出字"
                            } catch (e: CancellationException) { throw e }
                            catch (e: AsrException) { if (e.status == 415) "服务拒绝此格式" else e.type.human }
                            catch (_: Exception) { "测试未完成，请检查编码和服务设置" }
                            finally { raw.delete(); out.delete() }
                        }
                    }
                    status = results.entries.joinToString("\n") { "${it.key.uppercase()} · ${it.value}" }
                    if (settings.formatKey() == id) {
                        convert = (convert - results.filterValues { it == "已出字" }.keys) + conversionPlan(results)
                        settings.saveFormats(id, convert)
                    }
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { status = "测试未完成，请检查服务设置" }
                finally { busy = false }
            }
        }
        if (convert.isNotEmpty()) {
            Text("${convert.joinToString().uppercase()} 将自动转为 WAV 再发送。流量会增加，原录音不变。", style = RsType.caption, color = c.textSecondary)
            ActionButton("关闭自动转换", ActionKind.Secondary, enabled = !busy) {
                settings.saveFormats(id, emptySet())
                convert = emptySet()
            }
        } else Text("只有服务明确拒绝格式且 WAV 能出字时，才会自动转为 WAV。", style = RsType.caption, color = c.textTertiary)
    }
}
