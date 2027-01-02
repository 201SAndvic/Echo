package app.resound.transcribe

import app.resound.data.SegmentEntity
import app.resound.location.PrivacyFence
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject

internal fun holdPrivateUpload(blocked: Boolean, customOnly: Boolean, source: TranscribeSource?) =
    blocked && customOnly && source == TranscribeSource.Custom

/** 短促的真实叠词保留。仅当短片段中同一段文字持续循环时过滤。 */
internal fun AsrResult.usableTranscript(): AsrResult {
    val valid = sentences.filter { line ->
        val text = line.text
        if (text.indices.none { Character.isLetterOrDigit(text.codePointAt(it)) }) return@filter false
        val duration = (line.endMillis - line.startMillis).coerceAtLeast(1000)
        if (text.length < 96 || text.length * 1000L <= duration * 25) return@filter true
        val compact = text.filter { it.isLetterOrDigit() }.lowercase()
        if (compact.length < 80) return@filter true
        (1..minOf(32, compact.length / 10)).none { period ->
            var run = 0
            for (i in period until compact.length) {
                run = if (compact[i] == compact[i - period]) run + 1 else 0
                if (run >= maxOf(72, period * 9)) return@none true
            }
            false
        }
    }
    return if (valid.size == sentences.size) this else copy(sentences = valid)
}

internal class Take(val name: String, val source: TranscribeSource, private val raw: AsrResult?, val failure: Exception?) {
    val response = raw?.usableTranscript()

    fun json() = JSONObject().put("name", name).put("error", if (failure == null) "" else
        (failure as? AsrException)?.type?.human ?: "未完成").put("lines",JSONArray().apply {
            raw?.sentences?.forEach { put(JSONObject().put("s",it.startMillis).put("e",it.endMillis).put("t",it.text)) }
        }).apply {
            if (raw !== response) put("filtered", true)
        }
}
internal suspend fun takeResult(name: String, source: TranscribeSource, retry: Boolean, run: suspend () -> AsrResult): Take {
    var again = retry
    while (true) {
        try { return Take(name,source,run(),null) }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            if (!again || (e as? AsrException)?.type?.retryable != true) return Take(name,source,null,e)
            again = false
            delay(1500)
        }
    }
}

internal suspend fun compareAudio(settings: AndroidTranscribeSettings, segment: SegmentEntity, audio: AsrAudio,
    selected: TranscribeSource, primary: suspend () -> AsrResult, local: (suspend () -> AsrResult)?,
    network: () -> Boolean, exists: suspend () -> Boolean, alternate: (TranscribeSource) -> Unit): AsrResult = supervisorScope {
    val store = settings.extra
    if (!store.parallel.value) return@supervisorScope primary().usableTranscript()
    val extras = runCatching { store.list() }.getOrDefault(emptyList()).filter { it.enabled &&
        !(selected == TranscribeSource.Custom && it.url == settings.customEndpoint && it.model == settings.customModel) }
    if (extras.isEmpty() && local == null) return@supervisorScope primary().usableTranscript()
    val jobs = mutableListOf(async {
        takeResult(if (selected == TranscribeSource.Local) "本地 · " + settings.localModel.value.title else "主服务 · " + settings.customModel,selected,false,primary)
    })
    if (local != null) jobs += async { takeResult("本地 · " + settings.localModel.value.title,TranscribeSource.Local,true,local) }
    for (service in extras) jobs += async(Dispatchers.IO) {
        val started = android.os.SystemClock.elapsedRealtime()
        val take = takeResult(service.name + " · " + service.model, TranscribeSource.Custom,true) {
            if (!store.parallel.value || PrivacyFence.blocked || !exists() || !network()) throw AsrException(AsrError.Interrupted)
            fun current() = store.list().firstOrNull { it.id == service.id && it.enabled && it.url == service.url && it.model == service.model }
            val active = current() ?: throw AsrException(AsrError.Interrupted)
            active.provider(settings).recognize(audio, active.token) {
                if (!store.parallel.value || PrivacyFence.blocked || !exists() ||
                    current()?.attachHotwords != active.attachHotwords) throw AsrException(AsrError.Interrupted)
            }
        }
        runCatching { store.record(service.id,take,audio.durationMillis,android.os.SystemClock.elapsedRealtime()-started) }
        take
    }
    val takes = jobs.awaitAll()
    val winner = takes.firstOrNull { it.response?.sentences?.any { line -> line.text.isNotBlank() } == true } ?: takes.first()
    val document = JSONObject().put("takes",JSONArray(takes.map { it.json() }))
    val original = winner.response
    val merged = if (original != null && store.parallel.value && store.merge && !PrivacyFence.blocked && network() && exists()) {
        try {
            withTimeoutOrNull(45000) {
                val choose = store.choose ?: return@withTimeoutOrNull null
                val alternatives = takes.filter { it !== winner }.mapNotNull { it.response?.sentences }
                val candidates = aligned(original.sentences,alternatives)
                val input = JSONObject()
                var chars = 0
                candidates.forEachIndexed { i, options ->
                    if (options.size > 1 && chars + options.sumOf { it.length } <= 12000) {
                        input.put(i.toString(),JSONArray(options))
                        chars += options.sumOf { it.length }
                    }
                }
                if (input.length() == 0 || !store.parallel.value || !store.merge || PrivacyFence.blocked) {
                    document.put("decision","没有可安全对齐的分歧，保留原稿")
                    return@withTimeoutOrNull original
                }
                val choices = JSONObject(choose(input.toString()))
                var changes = 0
                val result = original.sentences.mapIndexed { i, sentence ->
                    val key = i.toString()
                    val index = choices.opt(key) as? Int
                    if (input.has(key) && index != null && index in 1 until candidates[i].size) {
                        changes++
                        sentence.copy(text=candidates[i][index], originalText=sentence.text)
                    } else sentence
                }
                document.put("decision","对照 ${input.length()} 处，采用其他说法 $changes 处")
                original.copy(sentences=result)
            } ?: original.also { document.put("decision","选句超时，保留原稿") }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { document.put("decision","选句未完成，保留原稿"); original }
    } else original
    if (exists()) withContext(Dispatchers.IO) {
        runCatching { store.write(segment.id,segment.startAt,document) }
        if (!exists()) store.file(segment.id,segment.startAt).delete()
    }
    if (winner != takes.first()) alternate(winner.source)
    merged ?: throw (winner.failure ?: AsrException(AsrError.Protocol))
}

internal fun aligned(base: List<AsrSentence>, alternatives: List<List<AsrSentence>>): List<List<String>> {
    val options = base.map { linkedSetOf(it.text) }
    for (lines in alternatives) {
        val groups = mutableMapOf<Int,MutableList<AsrSentence>>()
        var cursor = 0
        for (line in lines.sortedBy { it.startMillis }) {
            val duration = line.endMillis - line.startMillis
            if (duration <= 0 || line.text.isBlank()) continue
            while (cursor < base.size && base[cursor].endMillis <= line.startMillis) cursor++
            var i = cursor
            while (i < base.size && base[i].startMillis < line.endMillis) {
                val b = base[i]
                val overlap = minOf(b.endMillis,line.endMillis) - maxOf(b.startMillis,line.startMillis)
                if (overlap >= duration * 0.75) {
                    groups.getOrPut(i) { mutableListOf() }.add(line)
                    break
                }
                i++
            }
        }
        for ((i, group) in groups) {
            val b = base[i]
            val span = b.endMillis - b.startMillis
            if (span <= 0 || kotlin.math.abs(group.first().startMillis-b.startMillis) > span*0.25 ||
                kotlin.math.abs(group.last().endMillis-b.endMillis) > span*0.25) continue
            if (group.zipWithNext().any { (left,right) -> right.startMillis-left.endMillis > span*0.25 }) continue
            options[i].add(group.joinToString("") { it.text })
        }
    }
    return options.map { it.toList() }
}
