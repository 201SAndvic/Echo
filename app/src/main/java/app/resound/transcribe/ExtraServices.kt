package app.resound.transcribe

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject
import org.json.JSONArray
import java.util.UUID
import java.io.File

internal class ExtraService(val id: String, val name: String, val url: String, val model: String,
    val token: String, val timeout: Int, val enabled: Boolean, val attachHotwords: Boolean = false) {
    fun provider(settings: AndroidTranscribeSettings) =
        CustomAsrProvider(settings, timeout * 1000L, settings.extra.hotwords).also { it.extraService = this }
}

internal class ExtraServices(context: Context, private val settings: AndroidTranscribeSettings) {
    private val stats = context.getSharedPreferences("echo-parallel-stats",Context.MODE_PRIVATE)
    @Synchronized fun record(id: String, take: Take, duration: Long, elapsed: Long) {
        val day = java.time.LocalDate.now().toString()
        val totals = daily(id, day)
        val success = take.response?.sentences?.any { it.text.isNotBlank() } == true
        val result = if (success) "Done" else (take.failure as? AsrException)?.type?.name
            ?: if (take.failure == null) "Empty" else "Other"
        totals.put(result,totals.optInt(result)+1)
        if (success) {
            totals.put("audio",totals.optLong("audio")+duration)
            totals.put("elapsed",totals.optLong("elapsed")+elapsed)
        }
        val edit = stats.edit().putString(id,totals.toString())
        if (success) edit.putLong("last-$id",System.currentTimeMillis())
        edit.apply()
    }
    private fun daily(id: String, day: String): JSONObject =
        JSONObject(stats.getString(id,"{}") ?: "{}").takeIf { it.optString("day") == day }
            ?: JSONObject().put("day",day)
    fun health(): List<String> {
        val day = java.time.LocalDate.now().toString()
        return list().map { service ->
            val data = daily(service.id,day)
            val results = data.keys().asSequence().filter { it !in setOf("day","audio","elapsed") }.toList()
            val count = results.sumOf { data.optInt(it) }
            val ok = data.optInt("Done")
            val speed = if (data.optLong("elapsed") > 0) " · %.1f 倍速".format(data.optLong("audio").toDouble()/data.getLong("elapsed")) else ""
            val last = stats.getLong("last-${service.id}",0)
            val stamp = if (last > 0) java.text.SimpleDateFormat("MM-dd HH:mm",java.util.Locale.CHINA).format(java.util.Date(last)) else "暂无"
            val errors = results.filter { it != "Done" }.joinToString("、") { code ->
                val reason = if (code == "Empty") "未出字" else AsrError.entries.find { it.name == code }?.human ?: "未完成"
                "$reason ${data.optInt(code)} 段"
            }
            val rate = if (count == 0) "今日暂无记录" else "今日出字 $ok/$count 段（%.1f%%）".format(100.0*ok/count)
            "${service.name} · $rate$speed\n最近成功 $stamp" + if (errors.isEmpty()) "" else "\n$errors"
        }
    }
    private val prefs = context.getSharedPreferences("echo-asr-extra", Context.MODE_PRIVATE)
    private val root = File(context.noBackupFilesDir, "comparisons")
    fun file(id: Long, start: Long) = File(root, "c-$id-$start")
    fun load(id: Long, start: Long): JSONObject? {
        val file = file(id,start)
        return if (file.isFile) JSONObject(settings.unseal(file.readText(),file.name)) else null
    }
    @Synchronized fun write(id: Long, start: Long, row: JSONObject) {
        root.mkdirs()
        val file = file(id,start)
        val tmp = File(root,file.name + ".tmp")
        try {
            tmp.writeText(settings.seal(row.toString(),file.name))
            java.nio.file.Files.move(tmp.toPath(),file.toPath(),java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        } finally { tmp.delete() }
    }
    @Synchronized fun grade(id: Long, start: Long, expected: String, reference: String): JSONObject {
        val row = requireNotNull(load(id,start))
        val takes = row.getJSONArray("takes")
        require(takes.toString() == expected)
        if (reference.isBlank()) {
            row.remove("reference")
            row.remove("scores")
        } else {
            val answer = normalizeText(reference)
            require(answer.size in 1..5000)
            val scores = JSONArray()
            for (i in 0 until takes.length()) {
                val take = takes.getJSONObject(i)
                val lines = take.getJSONArray("lines")
                val actual = normalizeText((0 until lines.length()).joinToString("") { lines.getJSONObject(it).getString("t") })
                val score = JSONObject().put("name",take.getString("name")).put("length",answer.size)
                if (actual.isNotEmpty() && actual.size <= 10000) score.put("errors",editDistance(answer,actual))
                scores.put(score)
            }
            row.put("reference",reference).put("scores",scores)
        }
        require(file(id,start).exists())
        write(id,start,row)
        return row
    }

    fun report(): String {
        val counts = linkedMapOf<String,Totals>()
        var skipped = 0
        root.listFiles()?.filter { it.name.matches(Regex("c-[0-9]+-[0-9]+")) }?.forEach { file ->
            runCatching {
                val row = JSONObject(settings.unseal(file.readText(),file.name))
                val scores = row.optJSONArray("scores") ?: return@runCatching
                for (i in 0 until scores.length()) {
                    val score = scores.getJSONObject(i)
                    val total = counts.getOrPut(score.getString("name")) { Totals() }
                    if (score.has("errors")) {
                        total.clips++
                        total.errors += score.getInt("errors")
                        total.chars += score.getInt("length")
                    } else total.missing++
                }
            }.onFailure { skipped++ }
        }
        return counts.entries.joinToString("\n") { (name,total) -> "$name · ${total.summary()}" }
            .ifBlank { "暂无样本，先在录音的转写对照中保存标准答案。" } +
            if (skipped == 0) "" else "\n有 $skipped 份结果无法读取"
    }
    var choose: (suspend (String) -> String)? = null
    // 旧版只有各服务的开关，第一次读取时沿用原来的并行设置。
    val parallel by lazy {
        val enabled = if (prefs.contains("parallel")) prefs.getBoolean("parallel", false)
            else local || runCatching { list().any { it.enabled } }.getOrDefault(false)
        MutableStateFlow(enabled)
    }

    fun setParallel(enabled: Boolean) {
        prefs.edit().putBoolean("parallel", enabled).apply()
        parallel.value = enabled
    }

    var merge
        get() = prefs.getBoolean("merge",false)
        set(value) { prefs.edit().putBoolean("merge",value).apply(); revision.value++ }
    var local
        get() = prefs.getBoolean("local",false)
        set(value) { prefs.edit().putBoolean("local",value).apply(); revision.value++ }
    var hotwords: () -> List<String> = { emptyList() }
    val revision = MutableStateFlow(0)
    fun list() = prefs.all.keys.filter { it.startsWith("extra-") }.sorted().map { id ->
        val row = JSONObject(settings.unseal(requireNotNull(prefs.getString(id,null)),id))
        ExtraService(id,row.getString("name"),row.getString("url"),row.getString("model"),
            row.getString("token"),row.getInt("timeout"),row.getBoolean("enabled"),row.optBoolean("attachHotwords", false))
    }
    fun save(old: ExtraService?, name: String, url: String, model: String, token: String, timeout: Int, enabled: Boolean,
             attachHotwords: Boolean = old?.let { it.url == url && it.attachHotwords } ?: false) {
        require(name.isNotBlank() && model.isNotBlank() && timeout in 10..3600)
        require(list().none { it.id != old?.id && (it.name == name || (it.url == url && it.model == model)) })
        require(name !in setOf("本地","主服务"))
        val endpoint = fullEndpoint(url)
        val uri = java.net.URI(endpoint)
        require(uri.scheme in setOf("http","https") && uri.host != null && uri.userInfo == null && uri.fragment == null)
        require(token.all { it.code in 33..126 })
        val id = old?.id ?: "extra-" + UUID.randomUUID()
        val row = JSONObject().put("name",name).put("url",endpoint).put("model",model).put("token",token)
            .put("timeout",timeout).put("enabled",enabled).put("attachHotwords",attachHotwords)
        check(prefs.edit().putString(id,settings.seal(row.toString(),id)).commit())
        revision.value++
    }
    fun remove(id: String) {
        stats.edit().remove(id).remove("last-$id").apply()
        check(prefs.edit().remove(id).commit())
        revision.value++
    }
}
