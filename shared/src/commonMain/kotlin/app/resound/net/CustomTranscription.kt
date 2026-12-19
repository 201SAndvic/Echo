package app.resound.net

import app.resound.transcribe.AsrSentence
import kotlinx.serialization.json.*
import kotlin.math.roundToLong

/** 服务时间单位为秒；输出相对录音起点的毫秒，标签按有效段在原响应中的首次出现编号。 */
fun customTranscription(body: String, duration: Long, separateSpeakers: Boolean, mossModel: Boolean = false): List<AsrSentence> {
    val root = Json.parseToJsonElement(body) as? JsonObject ?: error("响应不是对象")
    val speakers = mutableMapOf<String, String>()
    fun tag(speaker: String?): String? =
        speaker?.takeIf { separateSpeakers }?.let { speakers.getOrPut(it) { speakers.size.toString() } }
    fun time(seconds: Double) = (seconds.coerceIn(0.0, duration.coerceAtLeast(0) / 1000.0) * 1000).roundToLong()
    val sentences = (root["segments"] as? JsonArray).orEmpty().mapNotNull { element ->
        val row = element as? JsonObject ?: return@mapNotNull null
        fun seconds(key: String) = (row[key] as? JsonPrimitive)?.doubleOrNull?.takeIf { it.isFinite() && it >= 0 }
        val startSeconds = seconds("start") ?: return@mapNotNull null
        val endSeconds = seconds("end") ?: return@mapNotNull null
        if (endSeconds <= startSeconds) return@mapNotNull null
        val start = (startSeconds.coerceAtMost(duration.coerceAtLeast(0) / 1000.0) * 1000).roundToLong()
        val end = (endSeconds.coerceAtMost(duration.coerceAtLeast(0) / 1000.0) * 1000).roundToLong()
        val bodyText = (row["text"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()
            ?.replace(speakerPrefix, "")?.trim().orEmpty()
        fun speaker(key: String) = (row[key] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() && it != "null" }
        val explicit = speaker("speaker") ?: speaker("speaker_id")
        val useMoss = mossModel || explicit?.matches(mossSpeakerId) == true
        val inline = if (useMoss) mossSpeaker.find(bodyText)?.groupValues?.get(1) else null
        val text = if (useMoss) mossSpeaker.replace(bodyText, "").trim() else bodyText
        if (end <= start || text.isEmpty()) return@mapNotNull null
        AsrSentence(start, end, cleanCustomText(text), tag(explicit ?: inline))
    }.sortedBy { it.startMillis }
    if (sentences.isNotEmpty()) return sentences
    val fullText = customTranscriptionText(body)
    val compact = mossSpan.findAll(fullText).mapNotNull { match ->
        val start = time(match.groupValues[1].toDouble())
        val end = time(match.groupValues[4].toDouble())
        val text = mossSpeaker.replace(match.groupValues[3], "").trim()
        if (end <= start || text.isEmpty()) null else
            AsrSentence(start, end, cleanCustomText(text), tag(match.groupValues[2]))
    }.toList()
    if (compact.isNotEmpty()) return compact.sortedBy { it.startMillis }
    val inline = if (mossModel) mossSpeaker.find(fullText)?.groupValues?.get(1) else null
    val text = cleanCustomText(if (mossModel) mossSpeaker.replace(fullText, "").trim() else fullText)
    return if (text.isBlank()) emptyList() else listOf(AsrSentence(0, duration, text, tag(inline)))
}
private val speakerPrefix = Regex("^(?:\\[\\d+:\\d{2}\\]\\s*)?说话人\\d+\\s*[:：]\\s*")

private val mossSpeakerId = Regex("""S[0-9]{2,4}""")
private val mossSpeaker = Regex("""\[(S[0-9]{2,4})\]""")
private val mossSpan = Regex("""\[([0-9]+(?:\.[0-9]+)?)\]\s*\[(S[0-9]{2,4})\]([\s\S]*?)\[([0-9]+(?:\.[0-9]+)?)\]""")
