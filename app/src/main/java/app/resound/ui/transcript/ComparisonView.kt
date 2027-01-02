package app.resound.ui.transcript

import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.*
import app.resound.AppGraph
import app.resound.transcribe.*
import app.resound.ui.theme.*
import kotlinx.coroutines.*
import org.json.JSONObject

internal fun takeText(row: JSONObject): String {
    val lines = row.getJSONArray("lines")
    return (0 until lines.length()).joinToString("") { lines.getJSONObject(it).getString("t") }
}

@Composable
internal fun TranscriptBody(id: Any, content: AnnotatedString, color: Color, modifier: Modifier = Modifier) {
    var expanded by remember(id, content.text) { mutableStateOf(false) }
    var overflow by remember(id, content.text) { mutableStateOf(false) }
    Text(content, style = RsType.body, color = color, modifier = modifier,
        maxLines = if (expanded) Int.MAX_VALUE else 6,
        overflow = TextOverflow.Ellipsis,
        onTextLayout = { if (!expanded) overflow = it.hasVisualOverflow })
    if (expanded || overflow) {
        TextButton(onClick = { expanded = !expanded }) {
            Text(if (expanded) "收起" else "展开全文", color = Rs.colors.accent)
        }
    }
}

@Composable
internal fun ComparisonView(seg: SegmentTranscript) {
    val settings = runCatching { AppGraph.transcribeSettings as? AndroidTranscribeSettings }.getOrNull() ?: return
    val store = settings.extra
    val doc by produceState<JSONObject?>(null,seg.segmentId,seg.startAt,seg.status) {
        value = withContext(Dispatchers.IO) { runCatching { store.load(seg.segmentId,seg.startAt) }.getOrNull() }
    }
    var updated by remember(doc) { mutableStateOf<JSONObject?>(null) }
    val document = updated ?: doc ?: return
    val rows = document.getJSONArray("takes")
    var open by remember(seg.segmentId) { mutableStateOf(false) }
    TextButton({open = !open}) { Text(if (open) "收起对照" else "查看 ${rows.length()} 路转写") }
    if (open) {
        if (document.has("decision")) Text(document.getString("decision"),style=RsType.caption,color=Rs.colors.textSecondary)
        val scope = rememberCoroutineScope()
        var editing by remember { mutableStateOf(false) }
        var saving by remember { mutableStateOf(false) }
        var message by remember { mutableStateOf("") }
        var answer by remember(document) { mutableStateOf(document.optString("reference").ifBlank { seg.lines.joinToString("") { it.text } }) }
        fun save(reference: String) {
            saving = true
            scope.launch {
                try {
                    updated = withContext(Dispatchers.IO) { store.grade(seg.segmentId,seg.startAt,rows.toString(),reference) }
                    message = if (reference.isBlank()) "已移出评测集" else "已保存到本机评测集"
                    editing = false
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { message = "保存失败，请检查录音是否仍存在，标准答案限 1 至 5000 字。" }
                finally { saving = false }
            }
        }
        for (i in 0 until rows.length()) {
            val row = rows.getJSONObject(i)
            Text(row.getString("name"),style=RsType.caption,color=Rs.colors.accent)
            if (row.optBoolean("filtered")) {
                Text("已跳过纯标点或异常重复的句子，以下为原文", style = RsType.caption, color = Rs.colors.textSecondary)
            }
            val text = takeText(row).ifBlank { row.optString("error").ifBlank { "未识别到文字" } }
            TranscriptBody(seg.segmentId to i, AnnotatedString(text), Rs.colors.text)
            document.optJSONArray("scores")?.optJSONObject(i)?.let { score ->
                Text(if (score.has("errors")) Totals(1,score.getLong("errors"),score.getLong("length")).summary()
                    else "本段未评分",style=RsType.caption,color=Rs.colors.textSecondary)
            }
        }
        if (!editing) TextButton({ editing=true }) { Text(if (document.has("reference")) "修改标准答案" else "加入评测集") }
        else {
            Text("听原录音，把整段改成实际说的话。忽略标点、空格和英文大小写。只在本机评分，不会改动正式逐字稿。重转可能覆盖本段评测。",style=RsType.caption,color=Rs.colors.textSecondary)
            OutlinedTextField(answer,{answer=it},label={Text("标准答案")},minLines=2,maxLines=8,enabled=!saving)
            TextButton({save(answer)},enabled=!saving && answer.isNotBlank()) { Text("保存并评分") }
            if (document.has("reference")) TextButton({save("")},enabled=!saving) { Text("移出评测集") }
            TextButton({editing=false},enabled=!saving) { Text("取消") }
        }
        if (message.isNotEmpty()) Text(message,style=RsType.caption,color=Rs.colors.textSecondary)
    }
}
