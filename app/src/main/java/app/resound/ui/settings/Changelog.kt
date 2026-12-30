package app.resound.ui.settings

import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.resound.diagnostics.FailureNotes
import app.resound.update.ChangelogRules
import app.resound.ui.theme.Rs
import app.resound.ui.theme.RsType
import app.resound.ui.verify.Pill
import app.resound.ui.verify.RsCard
import app.resound.ui.verify.RsSheet
import app.resound.ui.verify.springClick

/** 安装包里的 CHANGELOG.md（打包时从仓库根目录复制）；读一次缓存起来 */
internal object Changelog {
    @Volatile private var cached: List<ChangelogRules.Entry>? = null
    fun entries(context: Context): List<ChangelogRules.Entry> = cached ?: runCatching {
        context.assets.open("CHANGELOG.md").bufferedReader().use { ChangelogRules.parse(it.readText()) }
    }.onFailure { FailureNotes.record("ui/settings/Changelog.kt:entries", it) }.getOrDefault(emptyList()).also { cached = it }

    fun currentVersion(context: Context): String =
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull().orEmpty()
}

/** 版本更新页里的“更新日志”：每版一行，当前版本默认展开；先列 8 版，可往前看 */
@Composable
internal fun ChangelogCard(current: String) {
    val c = Rs.colors
    val context = LocalContext.current
    val all = remember { ChangelogRules.visible(Changelog.entries(context), current) }
    if (all.isEmpty()) return
    var shown by remember { mutableIntStateOf(8) }
    var open by remember { mutableStateOf(setOf(ChangelogRules.entry(all, current)?.version ?: all.first().version)) }
    RsCard(padding = PaddingValues(horizontal = 18.dp, vertical = 14.dp)) {
        Text("更新日志", style = RsType.section, color = c.textSecondary)
        Spacer(Modifier.height(6.dp))
        all.take(shown).forEachIndexed { i, e ->
            if (i > 0) Box(Modifier.fillMaxWidth().height(0.5.dp).background(c.separator))
            val expanded = e.version in open
            val arrow by animateFloatAsState(if (expanded) 180f else 0f, label = "logArrow")
            Column(Modifier.fillMaxWidth().springClick { open = if (expanded) open - e.version else open + e.version }.padding(vertical = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(app.resound.ui.settings.displayVersion(e.version), style = RsType.headline, color = c.text)
                    if (e.version == current) {
                        Spacer(Modifier.width(8.dp))
                        Text("当前", style = RsType.caption.copy(fontWeight = FontWeight.SemiBold), color = c.accent,
                            modifier = Modifier.clip(CircleShape).background(c.accentSoft).padding(horizontal = 8.dp, vertical = 2.dp))
                    }
                    Spacer(Modifier.weight(1f))
                    e.date?.let { Text(it, style = RsType.caption, color = c.textTertiary) }
                    Spacer(Modifier.width(6.dp))
                    Text("⌄", style = RsType.headline, color = c.textTertiary, modifier = Modifier.rotate(arrow))
                }
                if (!expanded && e.title.isNotBlank()) Text(e.title, style = RsType.subhead, color = c.textSecondary, maxLines = 1,
                    modifier = Modifier.padding(top = 2.dp))
                AnimatedVisibility(expanded, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
                    Box(Modifier.padding(top = 8.dp)) { app.resound.ui.ask.AnswerText(e.body) }
                }
            }
        }
        if (all.size > shown) {
            Spacer(Modifier.height(4.dp))
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { Pill("查看更早的版本", filled = false) { shown += 10 } }
        }
    }
}

internal fun legacyEchoVersion(code: Long): String? = when (code) {
    143L -> "2026.12.19"
    144L -> "2026.12.19-r2"
    145L -> "2026.12.26"
    in 146L..154L -> "2026.12.26-r${code-144}"
    155L -> "2026.12.30"
    in 156L..157L -> "2026.12.30-r${code-154}"
    else -> null
}

/** 日期版的 r10 必须排在 r9 之后。允许从没有单独发布说明的中间版本升级。 */
internal fun echoVersion(value: String): Long? {
    val m = Regex("""(\d{4})\.(\d{2})\.(\d{2})(?:-r(\d{1,5}))?""").matchEntire(value) ?: return null
    return m.groupValues.slice(1..3).joinToString("").toLong() * 100000 + (m.groupValues[4].toLongOrNull() ?: 1)
}

internal fun changesSince(entries: List<ChangelogRules.Entry>, previous: String?, current: String): List<ChangelogRules.Entry> {
    val end = echoVersion(current) ?: return emptyList()
    val start = previous?.let(::echoVersion) ?: return entries.filter { it.version == current }
    return entries.filter { (echoVersion(it.version) ?: return@filter false) in (start+1)..end }
        .sortedByDescending { echoVersion(it.version) }
}

@Composable
internal fun UpgradeNotice(replay: Boolean = false) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("home-notices", Context.MODE_PRIVATE) }
    val current = remember { Changelog.currentVersion(context) }
    val last = remember { prefs.getString("echoOpened", null) ?: prefs.getString("whatsNewSeen", null) }
    val fresh = remember {
        last == null && context.packageManager.getPackageInfo(context.packageName, 0).let { it.firstInstallTime == it.lastUpdateTime }
    }
    val from = remember {
        if (last == current) prefs.getString("echoUpgradeFrom", null)
        else last?.takeIf { echoVersion(it) != null }
    }
    val entries = remember { changesSince(Changelog.entries(context), from, current) }
    var open by remember { mutableStateOf(!replay && !fresh && last != current && entries.isNotEmpty()) }
    if (!replay) androidx.compose.runtime.LaunchedEffect(current) {
        if (last != current) prefs.edit().putString("echoOpened",current).putString("echoUpgradeFrom",from)
            .putString("whatsNewSeen",current).apply()
    }
    if (entries.isEmpty()) return
    if (replay) Pill("查看本次更新", filled = false) { open = true }
    if (open) RsSheet("本次更新", from?.let { "$it → $current" } ?: "Echo $current · 仅显示当前版本", onDismiss = { open = false }) {
        entries.forEach { item ->
            Text(item.version, style = RsType.headline, color = Rs.colors.accent)
            app.resound.ui.ask.AnswerText(item.body)
            Spacer(Modifier.height(12.dp))
        }
        Text("可在「设置 → 版本更新」回看。", style = RsType.caption, color = Rs.colors.textSecondary)
        Pill("知道了", filled = true) { open = false }
    }
}
