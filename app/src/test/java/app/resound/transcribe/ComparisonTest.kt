package app.resound.transcribe

import org.junit.Assert.*
import org.junit.Test
import kotlinx.coroutines.runBlocking

class ComparisonTest {
    @Test fun matchesSplitSentencesOnlyOnce() {
        fun line(s: Long,e: Long,t: String) = AsrSentence(s,e,t,null)
        val main = listOf(line(0,2000,"甲"),line(2000,4000,"乙"))
        val alt = listOf(line(0,900,"你"),line(1000,2000,"好"),line(2000,4000,"乙"))
        assertEquals(listOf(listOf("甲","你好"),listOf("乙")),aligned(main,listOf(alt,alt,listOf(line(0,4000,"跨句")))))
    }
    @Test fun privacyNeverOverridesCustomOnly() {
        assertTrue(holdPrivateUpload(true,true,TranscribeSource.Custom))
        assertFalse(holdPrivateUpload(false,true,TranscribeSource.Custom))
        assertFalse(holdPrivateUpload(true,false,TranscribeSource.Custom))
        assertFalse(holdPrivateUpload(true,true,TranscribeSource.Local))
    }
    @Test fun scoring() {
        fun distance(a: String,b: String) = editDistance(normalizeText(a),normalizeText(b))
        assertEquals(0,distance("我 用 Echo！","我用echo"))
        assertEquals(1,distance("今天晴","今天雨"))
        assertEquals(1,distance("今天晴","今天"))
        assertEquals(2,distance("晴","今天晴"))
        assertEquals(0,distance("𠀀","𠀀"))
        assertTrue(Totals(2,3,10,1).summary().contains("3 / 10"))
    }
    @Test fun isolatedRetry() = runBlocking {
        var n = 0
        val result = takeResult("x",TranscribeSource.Custom,true) {
            if (++n == 1) throw AsrException(AsrError.Timeout)
            AsrResult(emptyList(),0,null)
        }
        assertEquals(2,n)
        assertNull(result.failure)
        val failed = takeResult("x",TranscribeSource.Custom,true) { n++; throw AsrException(AsrError.Auth) }
        assertEquals(3,n)
        assertNotNull(failed.failure)
    }
}
