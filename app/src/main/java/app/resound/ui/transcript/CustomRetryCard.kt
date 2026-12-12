package app.resound.ui.transcript

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.resound.transcribe.AndroidTranscribeSettings
import app.resound.transcribe.CustomRetry
import app.resound.transcribe.SegmentTranscript
import app.resound.ui.theme.Rs
import app.resound.ui.theme.RsType
import app.resound.ui.verify.*
import kotlinx.coroutines.delay

@Composable
internal fun CustomRetryCard(settings: AndroidTranscribeSettings) {
    val c = Rs.colors
    val policy by settings.customRetry.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf(false) }
    val count = when (policy.maxRetries) {
        -1 -> "无限重试"
        0 -> "已关闭"
        else -> "最多重试 ${policy.maxRetries} 次"
    }
    RsCard(padding = PaddingValues(horizontal = 20.dp, vertical = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 10.dp)) {
                Text("转写失败自动重试", style = RsType.body, color = c.text)
                Text(if (policy.maxRetries == 0) count else "每 ${policy.minutes} 分钟 · $count",
                    style = RsType.caption, color = c.textSecondary)
            }
            Pill("设置", filled = false) { editing = true }
        }
    }
    if (editing) {
        var minutes by remember { mutableStateOf(policy.minutes.toString()) }
        var limit by remember { mutableStateOf(if (policy.maxRetries < 0) "4" else policy.maxRetries.toString()) }
        var unlimited by remember { mutableStateOf(policy.maxRetries == -1) }
        val interval = minutes.toIntOrNull()
        val maximum = if (unlimited) -1 else limit.toIntOrNull()
        val valid = interval != null && interval in 1..1440 && maximum != null && maximum in -1..999
        RsSheet("转写失败自动重试", "自定义服务超时、网络中断或返回格式异常时，会按设置重试。", onDismiss = { editing = false }) {
            RetryNumber("重试间隔（分钟）", minutes) { minutes = it }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("无限重试", style = RsType.body, color = c.text, modifier = Modifier.weight(1f))
                RsToggle(unlimited) { unlimited = it }
            }
            if (!unlimited) RetryNumber("最多重试次数", limit) { limit = it }
            Text(if (unlimited) "原录音可用时持续重试。每次请求都可能产生费用。"
                else "间隔可填 1～1440 分钟，次数可填 0～999。首次请求不计入重试，填 0 关闭。", style = RsType.caption, color = c.textSecondary)
            if (!valid) Text("请检查间隔和次数", style = RsType.caption, color = c.critical)
            Pill("保存", filled = valid, modifier = Modifier.align(Alignment.End)) {
                if (valid) {
                    settings.setCustomRetry(CustomRetry(requireNotNull(interval), requireNotNull(maximum)))
                    editing = false
                }
            }
        }
    }
}

@Composable
private fun RetryNumber(label: String, number: String, set: (String) -> Unit) {
    val c = Rs.colors
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = RsType.body, color = c.text, modifier = Modifier.weight(1f))
        BasicTextField(number, { set(it.filter(Char::isDigit).take(4)) },
            modifier = Modifier.width(90.dp).background(c.fill, CircleShape).padding(12.dp),
            textStyle = RsType.body.copy(color = c.text, textAlign = TextAlign.Center),
            cursorBrush = SolidColor(c.accent), singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
    }
}

@Composable
internal fun RetryStatus(segment: SegmentTranscript) {
    val due = segment.nextRetryAt
    val now by produceState(System.currentTimeMillis(), due) {
        value = System.currentTimeMillis()
        while (due != null && value < due) {
            delay(minOf(15_000L, due - value))
            value = System.currentTimeMillis()
        }
    }
    val next = when {
        due == null -> "已停止自动重试"
        due <= now -> "等待调度或网络恢复"
        else -> "预计 " + ((due - now + 59_999) / 60_000) + " 分钟后重试"
    }
    Text("已重试 " + (segment.attempts - 1).coerceAtLeast(0) + " 次 · " + next,
        style = RsType.caption, color = Rs.colors.textSecondary)
}
