package app.resound.ui.transcript
import app.resound.data.HealthAttempt
import org.junit.Test
import org.junit.Assert.assertTrue

class HealthPanelTest {
    @Test fun conversionRequiresEvidence() {
        val results = mapOf("ogg" to "服务拒绝此格式", "m4a" to "超时")
        assertTrue(conversionPlan(results).isEmpty())
        assertTrue(conversionPlan(results + ("wav" to "已出字")) == setOf("ogg"))
    }
    @Test fun retriesAndQueue() {
        val result = healthSummary(listOf(HealthAttempt("Done", null, 1000, 2000),
            HealthAttempt("Failed", "Timeout", 1000, 2000)), 60000)
        assertTrue(result[0].contains("1/2"))
        assertTrue(result[2].contains("30 秒"))
        assertTrue(result[3].contains("超时"))
        assertTrue(healthSummary(emptyList(), 1)[2].contains("无法估算"))
    }
}
