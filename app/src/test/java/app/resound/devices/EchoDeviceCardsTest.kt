package app.resound.devices

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.json.JSONObject

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], application = Application::class)
class EchoDeviceCardsTest {
    @Test fun dateVersionLoadsBundledCardsAndEnforcesDriverCompatibility() {
        val context = RuntimeEnvironment.getApplication()
        val cards = createDeviceCards(context)
        assertEquals(setOf("omi", "adeus-esp32c3"), cards.cards.value.map { it.card.id }.toSet())
        val omi = context.assets.open("devices/omi.json").bufferedReader().use { JSONObject(it.readText()) }
        assertTrue(cards.parse(omi.put("minApp", "0.8.2").toString()).isSuccess)
        assertTrue(cards.parse(omi.put("minApp", "0.8.3").toString()).isFailure)
    }
}
