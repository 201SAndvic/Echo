package app.resound.ui.transcript

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.resound.ResoundApp
import app.resound.AppGraph
import app.resound.transcribe.AndroidTranscribeSettings
import app.resound.data.*
import app.resound.transcribe.AsrError
import app.resound.ui.theme.*
import app.resound.ui.verify.RsCard
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import java.time.*
import java.time.format.DateTimeFormatter

internal fun healthSummary(rows: List<HealthAttempt>, queue: Long): List<String> {
    val ok = rows.filter { it.result == "Done" }
    val timed = ok.filter { it.elapsedMillis > 0 && it.duration > 0 }
    val speed = timed.sumOf { it.duration }.toDouble() / timed.sumOf { it.elapsedMillis }.coerceAtLeast(1)
    fun span(ms: Long): String {
        val sec = (ms + 999) / 1000
        return if (sec < 60) "$sec 秒" else "${sec / 60} 分 ${sec % 60} 秒"
    }
    val rate = if (rows.isEmpty()) "暂无尝试" else "%.1f%%（%d/%d 次）".format(100.0 * ok.size / rows.size, ok.size, rows.size)
    val pace = if (speed > 0) "平均 %.1f 倍速".format(speed) else "暂无速度记录"
    val eta = when {
        queue == 0L -> "没有待处理录音"
        speed == 0.0 -> "暂时无法估算"
        else -> "连续处理约需 " + span(kotlin.math.ceil(queue / speed).toLong())
    }
    val errors = rows.filter { it.result != "Done" }.groupingBy { row ->
        if (row.result == "Empty") "未识别到文字" else
            AsrError.entries.find { it.name == row.errorType }?.human ?: "其他失败"
    }.eachCount().entries.sortedByDescending { it.value }.joinToString(" · ") { "${it.key} ${it.value} 次" }
    return listOf("今日出字成功率 · $rate", pace, "待处理 ${span(queue)} · $eta",
        if (errors.isEmpty()) "今天暂无失败记录" else errors)
}

@Composable
internal fun HealthPanel() {
    val app = LocalContext.current.applicationContext as? ResoundApp ?: return
    val dao = app.database.transcribe()
    val store = (AppGraph.transcribeSettings as? AndroidTranscribeSettings)?.extra
    val revision = store?.revision?.collectAsState()?.value
    val lines by produceState(listOf("正在统计…"), dao, revision) {
        while (isActive) {
            value = withContext(Dispatchers.IO) {
                val zone = ZoneId.systemDefault()
                val day = LocalDate.now(zone)
                val start = day.atStartOfDay(zone).toInstant().toEpochMilli()
                val end = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
                val totals = dao.healthCompleted(start, end)
                val fmt = DateTimeFormatter.ofPattern("MM-dd HH:mm").withZone(zone)
                healthSummary(dao.healthAttempts(start, end), dao.observePendingMillis().first()) +
                    listOf("Local" to "本地", "Custom" to "自定义").map { (key, name) ->
                        val count = totals.find { it.engine == key }?.total ?: 0
                        val last = dao.healthLatest(key)?.let { fmt.format(Instant.ofEpochMilli(it)) } ?: "暂无"
                        "$name · 今日完成 $count 段 · 最近成功 $last"
                    } + runCatching { store?.health().orEmpty() }.getOrDefault(emptyList())
            }
            delay(60000)
        }
    }
    val c = Rs.colors
    RsCard(padding = PaddingValues(18.dp)) {
        Text("转写健康", style = RsType.body, color = c.text)
        lines.forEach {
            Spacer(androidx.compose.ui.Modifier.height(7.dp))
            Text(it, style = RsType.caption, color = c.textSecondary)
        }
        Spacer(androidx.compose.ui.Modifier.height(8.dp))
        Text("每分钟刷新。队列重试另算一次，完成量按保留的录音统计。额外服务单列，单轮重试后只计最终结果。2 倍速表示 1 分钟录音约用 30 秒。预计用时不含等待重试、充电或新录音。", style = RsType.caption, color = c.textTertiary)
    }
}
