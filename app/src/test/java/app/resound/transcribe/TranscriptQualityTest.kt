package app.resound.transcribe

import org.junit.Assert.assertEquals
import org.junit.Test

class TranscriptQualityTest {
    @Test fun skipsOnlyBrokenLines() {
        val lines = listOf("Da" + "da".repeat(3999), "。。。", "𠮷", "好的好的", "我说的是 123").map {
            AsrSentence(0, 6000, it, null)
        }
        val result = AsrResult(lines, 6000, null).usableTranscript()
        assertEquals(lines.takeLast(3), result.sentences)
    }

    @Test fun keepsRawTextOnlyInComparison() {
        val broken = AsrSentence(0, 6000, "da".repeat(4000), null)
        val valid = AsrSentence(6000, 10000, "正常内容", null)
        val take = Take("test", TranscribeSource.Custom, AsrResult(listOf(broken, valid), 10000, null), null)
        assertEquals(listOf(valid), take.response?.sentences)
        val json = take.json()
        assertEquals(true, json.getBoolean("filtered"))
        assertEquals(broken.text, json.getJSONArray("lines").getJSONObject(0).getString("t"))
    }
}
