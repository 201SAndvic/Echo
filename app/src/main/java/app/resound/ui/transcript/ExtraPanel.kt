package app.resound.ui.transcript

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.resound.transcribe.*
import app.resound.ui.theme.*
import app.resound.ui.verify.Pill
import app.resound.ui.verify.RsCard
import app.resound.ui.verify.RsToggle
import kotlinx.coroutines.*

private enum class ServicePage(val title: String) {
    Primary("主服务设置"), Local("本地模型"), Add("添加服务"), Edit("编辑服务"), Scores("模型成绩")
}

@Composable
internal fun ExtraPanel(settings: AndroidTranscribeSettings, local: Boolean, primaryForm: @Composable () -> Unit) {
    val store = settings.extra
    val revision by store.revision.collectAsState()
    val entries = remember(revision) { runCatching { store.list() }.getOrNull() }
    val customOnly by settings.customOnly.collectAsState()
    val model by settings.localModel.collectAsState()
    val ready by settings.ready.collectAsState()
    val localStatus by settings.localStatus.collectAsState()
    var page by remember { mutableStateOf<ServicePage?>(null) }
    var edit by remember { mutableStateOf<ExtraService?>(null) }
    var error by remember { mutableStateOf("") }
    val c = Rs.colors
    val localReady = remember(model, localStatus, page) { settings.ready(TranscribeSource.Local) }
    val localAllowed = !local && !customOnly
    fun duplicate(service: ExtraService) = !local && service.url == settings.customEndpoint && service.model == settings.customModel
    val selected = 1 + entries.orEmpty().count { it.enabled && !duplicate(it) } +
        if (localAllowed && store.local) 1 else 0

    RsCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("转写服务", style = RsType.headline, color = c.text, modifier = Modifier.weight(1f))
            Text("已选 ${selected} 路", style = RsType.subhead, color = c.accent)
        }
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth().background(c.accentSoft, RoundedCornerShape(16.dp))
            .clickable { page = ServicePage.Primary }.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 8.dp)) {
                Text(if (local) "主服务 · 本地" else "主服务 · 自定义", style = RsType.subhead, color = c.accent)
                Text(if (local) model.title else settings.customModel.ifBlank { "配置转写地址" },
                    style = RsType.body, color = c.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (!ready) Text(if (local) "需下载模型" else "待配置", style = RsType.caption, color = c.warning)
            }
            Text("更换与设置 ›", color = c.accent, style = RsType.subhead)
        }
        if (!local) {
            ServiceRow("本地模型", when {
                customOnly -> "仅使用自定义转写已开启"
                !localReady -> "点此下载 · " + model.title
                else -> model.title
            }, { page = if (customOnly) ServicePage.Primary else ServicePage.Local }) {
                if (localAllowed) RsToggle(store.local) { store.local = it }
            }
        }
        if (entries == null) Text("服务读取失败，请检查手机密钥。", color = c.critical)
        entries.orEmpty().forEach { service ->
            key(service.id) {
                ServiceRow(service.name, if (duplicate(service)) "与主服务相同，自动去重" else service.model,
                    { edit = service; page = ServicePage.Edit }) {
                    if (!duplicate(service)) RsToggle(service.enabled) { enabled ->
                        error = try {
                            store.save(service, service.name, service.url, service.model, service.token, service.timeout, enabled)
                            ""
                        } catch (_: Exception) { "保存失败，请重试。" }
                    }
                }
            }
        }
        if (error.isNotBlank()) Text(error, color = c.critical)
        Spacer(Modifier.height(12.dp))
        Pill("＋ 添加服务", true, Modifier.fillMaxWidth()) { edit = null; page = ServicePage.Add }
        Spacer(Modifier.height(8.dp))
        Text(if (selected == 1) "再选一路，就能对照同一段录音的两份结果。" else "点服务名称编辑或测试，右侧开关控制是否参与。",
            style = RsType.caption, color = c.textSecondary)
    }
    RsCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("让整理模型选句", style = RsType.body, modifier = Modifier.weight(1f), color = c.text)
            RsToggle(store.merge) { store.merge = it }
        }
        Text(if (store.merge) "有分歧的句子会发给整理模型，可能产生费用。时间对不上时保留主稿。"
            else "优先采用主服务的结果。打开录音可对照各份原文。", style = RsType.caption, color = c.textSecondary)
        TextButton({ page = ServicePage.Scores }) { Text("查看模型成绩 ›", color = c.accent) }
    }
    page?.let { current ->
        val close = { page = null }
        Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Column(Modifier.fillMaxSize().background(c.background).systemBarsPadding().imePadding()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(close) { Text("‹ 返回", color = c.accent) }
                    Text(current.title, style = RsType.headline, color = c.text)
                }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    when (current) {
                        ServicePage.Primary -> primaryForm()
                        ServicePage.Local -> RsCard { LocalModelOptions(settings) }
                        ServicePage.Scores -> RsCard {
                            val report by produceState("统计中…") {
                                value = withContext(Dispatchers.IO) { store.report() }
                            }
                            Text(report, style = RsType.body, color = c.text)
                            Text("字错率越低越好。漏字、错字、多字各算一次，可能超过 100%。失败和未出字的结果不评分。", style = RsType.caption, color = c.textSecondary)
                        }
                        else -> ServiceEditor(settings, edit, close)
                    }
                }
            }
        }
    }
}

@Composable
private fun ServiceRow(title: String, detail: String, open: () -> Unit, toggle: @Composable () -> Unit) {
    val c = Rs.colors
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).clickable(onClick = open).padding(vertical = 14.dp, horizontal = 4.dp)) {
            Text("$title ›", style = RsType.body, color = c.text)
            Text(detail, style = RsType.caption, color = c.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        toggle()
    }
    HorizontalDivider(color = c.separator)
}

@Composable
private fun ServiceEditor(settings: AndroidTranscribeSettings, edit: ExtraService?, close: () -> Unit) {
    val c = Rs.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = settings.extra
    var name by remember { mutableStateOf(edit?.name.orEmpty()) }
    var url by remember { mutableStateOf(edit?.url.orEmpty()) }
    var model by remember { mutableStateOf(edit?.model.orEmpty()) }
    var token by remember { mutableStateOf("") }
    var timeout by remember { mutableStateOf(edit?.timeout?.toString() ?: "900") }
    var enabled by remember { mutableStateOf(edit?.enabled ?: false) }
    var attachHotwords by remember(url.trim()) { mutableStateOf(edit?.url == url.trim() && edit?.attachHotwords == true) }
    var confirm by remember { mutableStateOf(false) }
    var testing by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("") }
    val field = Modifier.fillMaxWidth().padding(top = 8.dp)
    RsCard {
        Text("使用兼容 OpenAI 的转写接口。HTTP 为明文，请只在可信网络使用。", style = RsType.caption, color = c.textSecondary)
        OutlinedTextField(name, { name = it.take(24) }, field, label = { Text("名称，如家里的 NAS") }, singleLine = true)
        OutlinedTextField(url, { url = it }, field, label = { Text("完整转写地址") }, singleLine = true)
        OutlinedTextField(model, { model = it }, field, label = { Text("模型 ID") }, singleLine = true)
        OutlinedTextField(token, { token = it }, field, label = { Text("密钥") }, singleLine = true,
            visualTransformation = PasswordVisualTransformation())
        if (edit != null) Text("地址不变时留空沿用原密钥。更换地址后需重新填写。", style = RsType.caption, color = c.textSecondary)
        OutlinedTextField(timeout, { timeout = it.filter(Char::isDigit).take(4) }, field,
            label = { Text("超时秒数，10 到 3600") }, singleLine = true)
        Row(Modifier.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("附带热词", Modifier.weight(1f), color = c.text)
            RsToggle(attachHotwords) { attachHotwords = it }
        }
        Text("转写时把热词发给此服务，可能包含人名和话题词。只对可信服务开启。", style = RsType.caption, color = c.textSecondary)
        Row(Modifier.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("保存后参与转写", Modifier.weight(1f), color = c.text)
            RsToggle(enabled) { enabled = it }
        }
        if (enabled) Text("此服务也会收到积压录音。", style = RsType.caption, color = c.textSecondary)
        if (note.isNotBlank()) Text(note, color = c.textSecondary)
        Pill("保存", true, field) {
            try {
                val secret = token.trim().ifBlank { edit?.takeIf { it.url == url.trim() }?.token.orEmpty() }
                store.save(edit, name.trim(), url.trim(), model.trim(), secret, timeout.toInt(), enabled, attachHotwords)
                close()
            } catch (_: Exception) {
                note = "保存失败。请检查地址、模型和超时，名称及同地址的模型不能重复。"
            }
        }
        if (edit != null) {
            Row {
                TextButton({
                    testing = true
                    scope.launch {
                        try {
                            val sample = context.assets.open(TEST_SAMPLE).use { it.readBytes() }
                            val result = edit.provider(settings).testConnection(edit.token, sample)
                            note = if (result.sentences.isEmpty()) "服务已响应，未出字" else "测试成功"
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            note = (e as? AsrException)?.type?.human ?: "测试失败，请检查地址和密钥"
                        } finally {
                            testing = false
                        }
                    }
                }, enabled = !testing) { Text(if (testing) "测试中…" else "测试已保存配置", color = c.accent) }
                TextButton({
                    if (!confirm) confirm = true else try {
                        store.remove(edit.id)
                        close()
                    } catch (_: Exception) { note = "删除失败，请重试。" }
                }) { Text(if (confirm) "确认删除" else "删除", color = c.critical) }
            }
            Text("测试只发内置语音，不附带热词。", style = RsType.caption, color = c.textSecondary)
        }
    }
}
