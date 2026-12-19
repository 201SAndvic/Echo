package app.resound.net

import org.junit.Test
import org.junit.Assert.assertEquals

class MossSpeakerTagsTest {
    @Test fun structuredOutputKeepsSpeakerAndRemovesInlineMarker() {
        val response = """{"segments":[
          {"start":0,"end":2,"speaker":"S02","text":"正在倒车，[S03]请注意后方。"},
          {"start":2,"end":3,"speaker":"S03","text":"[S03]请注意。"}]}"""
        val lines = customTranscription(response, 3000, true)
        assertEquals(listOf("正在倒车，请注意后方。", "请注意。"), lines.map { it.text })
        assertEquals(listOf("0", "1"), lines.map { it.speakerTag })
    }

    @Test fun compactOutputRetainsTimesAndRecurringSpeaker() {
        val lines = customTranscription(
            """{"text":"[0.1][S01]你好[1.0][1.1][S02]早上好[2.0][2.1][S01]走吧[3.0]"}""",
            4000, true
        )
        assertEquals(listOf(100L, 1100L, 2100L), lines.map { it.startMillis })
        assertEquals(listOf("你好", "早上好", "走吧"), lines.map { it.text })
        assertEquals(listOf("0", "1", "0"), lines.map { it.speakerTag })
    }

    @Test fun ordinaryProviderTextCanContainLiteralTag() {
        val text = """{"text":"请记录编号[S01]"}"""
        assertEquals("请记录编号[S01]", customTranscription(text, 2000, false).single().text)
        assertEquals("请记录编号", customTranscription(text, 2000, false, mossModel = true).single().text)
    }
}
