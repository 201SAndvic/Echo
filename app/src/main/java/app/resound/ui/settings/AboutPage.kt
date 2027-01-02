package app.resound.ui.settings

import app.resound.BuildConfig

import androidx.lifecycle.compose.collectAsStateWithLifecycle
import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import app.resound.AppGraph
import app.resound.ui.verify.Pill
import kotlinx.coroutines.launch
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.resound.R
import app.resound.ui.theme.Rs
import app.resound.ui.theme.RsType
import app.resound.ui.verify.RsCard

const val HOMEPAGE_URL = "https://github.com/201SAndvic/Echo"

/** README 的摘要；内容写在 App 里，没网也能看 */
private val HIGHLIGHTS = listOf(
    "🎙" to "全天在听，只录人声，安静时不录",
    "📴" to "可用本地模型离线转写，声音不出手机",
    "🧑‍🤝‍🧑" to "声纹认人，分得清谁在说",
    "✅" to "原话里答应的事自动变成待办",
    "💬" to "打字问一句就能找回，答案附原话出处",
    "⌨️" to "语音输入时连同聊天上下文一起记下",
    "🌙" to "每天、每周自动回顾",
    "☁️" to "可备份到本机或你配置的云存储",
)

/** 设置 → 关于 → 关于Echo */
@Composable
fun AboutPage(version: String?, bottom: Dp) {
    val c = Rs.colors
    Column(
        Modifier.verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = bottom + 24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.size(76.dp).shadow(12.dp, RoundedCornerShape(20.dp), ambientColor = c.shadow, spotColor = c.shadow)
                .clip(RoundedCornerShape(20.dp))) {
                // 与启动器一致，显示自适应图层中央的 72 dp。
                val iconLayer = Modifier.fillMaxSize().scale(108f / 72f)
                Image(painterResource(R.drawable.ic_launcher_background), null, iconLayer)
                Image(painterResource(R.drawable.ic_launcher_foreground), null, iconLayer)
            }
            Spacer(Modifier.height(14.dp))
            Text("Echo", style = RsType.title, color = c.text)
            Spacer(Modifier.height(4.dp))
            Text("替你听，替你记，替你想。", style = RsType.subhead, color = c.textSecondary)
            if (BuildConfig.VOX_CPU) {
                Spacer(Modifier.height(4.dp))
                Text("Powered by VoxNexus", style = RsType.subhead, color = c.text)
            }
            if (version != null) {
                Spacer(Modifier.height(4.dp))
                Text("版本 ${displayVersion(version)}", style = RsType.caption, color = c.textTertiary)
            }
        }

        AboutCard("Echo是什么") {
            Text("一部安卓手机就够：全天收音 → 自动转写 → 认出谁在说 → AI 整理成待办、约定和记忆。",
                style = RsType.body, color = c.text)
            Spacer(Modifier.height(6.dp))
            Text("手机麦克风即可记录，本机识别可离线使用。", style = RsType.body, color = c.textSecondary)
        }

        AboutCard("主要能做什么") {
            HIGHLIGHTS.forEachIndexed { i, (icon, text) ->
                if (i > 0) Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.Top) {
                    Text(icon, style = RsType.body, modifier = Modifier.width(28.dp))
                    Text(text, style = RsType.body, color = c.text)
                }
            }
        }

        AboutCard("隐私") {
            Text("本机识别在手机上处理录音。启用云端转写时，音频会发送给你选的转写服务；启用模型整理时，相关文字会发送给模型供应商。密钥由系统密钥库保护。",
                style = RsType.body, color = c.text)
            RelatedSetting("改原录音保留几天", SettingsPage.Capture, "audio-retention")
        }

        AboutCard("更新日志") {
            if (AppGraph.channel.selfUpdateEnabled) {
                Text("每个版本改了什么，都能在“版本更新”里回看。", style = RsType.body, color = c.textSecondary)
                Spacer(Modifier.height(12.dp))
                Pill("查看更新日志", filled = false) { app.resound.ui.ShellNav.openSettings(SettingsPage.Update) }
            } else ChangelogCard(version ?: "")
        }

        AboutCard("问题记录") { ExportProblemPill() }

        AboutCard("原项目与致谢") {
            Text("Echo 衍生自涛声（TaoSheng）。感谢 0xCoach 和所有贡献者。原项目采用 FSL-1.1-MIT 许可。", style = RsType.body, color = c.textSecondary)
            Spacer(Modifier.height(12.dp))
            HomepageLink("原项目", "https://github.com/0xCoach/TaoSheng")
        }
    }
}

@Composable
private fun AboutCard(title: String, content: @Composable () -> Unit) {
    val c = Rs.colors
    RsCard(padding = PaddingValues(horizontal = 18.dp, vertical = 16.dp)) {
        Text(title, style = RsType.section, color = c.textSecondary)
        Spacer(Modifier.height(10.dp))
        content()
    }
}

/** 点一下用浏览器打开；长按复制（国内打不开时方便发到电脑上） */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HomepageLink(title: String, url: String) {
    val c = Rs.colors
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).combinedClickable(
            onClick = { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } },
            onLongClick = {
                clipboard.setText(AnnotatedString(url))
                Toast.makeText(context, "已复制链接", Toast.LENGTH_SHORT).show()
            },
        ).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("原项目主页", style = RsType.body, color = c.text)
            Text(HOMEPAGE_URL.removePrefix("https://"), style = RsType.subhead, color = c.accent)
        }
        Text("›", style = RsType.headline.copy(fontWeight = FontWeight.Normal), color = c.textTertiary, textAlign = TextAlign.End)
    }
}

/** “0.2.12-preview.1” 显示成“0.2.12 预览版 1”；正式版原样 */
fun displayVersion(version: String): String =
    Regex("""^(.+)-preview\.(\d+)$""").matchEntire(version)?.let { "${it.groupValues[1]} 预览版 ${it.groupValues[2]}" } ?: version

/** 导出问题记录并交给系统分享；底层没装配时不显示 */
@Composable
internal fun ExportProblemPill(label: String = "导出问题记录", onDone: () -> Unit = {}) {
    if (!AppGraph.isProblemReportsReady) return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    Pill(if (busy) "正在导出…" else label, filled = false) {
        if (busy) return@Pill
        busy = true
        scope.launch {
            runCatching {
                val file = AppGraph.problemReports.export()
                val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
                val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_STREAM, uri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                context.startActivity(Intent.createChooser(send, "发送问题记录"))
                AppGraph.problemReports.dismissCrashNotice()
                onDone()
            }.onFailure { Toast.makeText(context, "没能导出，请稍后再试", Toast.LENGTH_SHORT).show() }
            busy = false
        }
    }
}

/** 今天页顶部：上次闪退了，提示一次去反馈（问题记录自动附上） */
@Composable
fun CrashNotice(topGap: Dp = 0.dp) {
    if (!AppGraph.isProblemReportsReady) return
    val c = Rs.colors
    val at by AppGraph.problemReports.lastCrashAt.collectAsStateWithLifecycle()
    if (at == null) return
    Spacer(Modifier.height(topGap))
    RsCard(padding = PaddingValues(horizontal = 18.dp, vertical = 14.dp)) {
        Text("Echo上次意外退出了", style = RsType.body, color = c.text)
        Spacer(Modifier.height(2.dp))
        Text("反馈给开发者，问题记录会自动附上，方便查原因。", style = RsType.caption, color = c.textSecondary)
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (AppGraph.feedback != null) Pill("反馈这个问题", filled = true) {
                AppGraph.problemReports.dismissCrashNotice()
                FeedbackNav.open("crash")
            } else ExportProblemPill()
            if (AppGraph.feedback != null) Text("导出记录", style = RsType.subhead, color = c.textSecondary,
                modifier = Modifier.clip(RoundedCornerShape(50)).clickable {
                    app.resound.ui.ShellNav.openSettings(SettingsPage.Advanced)
                }.padding(horizontal = 10.dp, vertical = 8.dp))
            Text("知道了", style = RsType.subhead, color = c.textSecondary,
                modifier = Modifier.clip(RoundedCornerShape(50)).clickable { AppGraph.problemReports.dismissCrashNotice() }
                    .padding(horizontal = 12.dp, vertical = 8.dp))
        }
    }
}
