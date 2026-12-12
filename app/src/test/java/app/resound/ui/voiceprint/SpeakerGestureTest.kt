package app.resound.ui.voiceprint

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import app.resound.ui.theme.ResoundTheme
import app.resound.ui.theme.ThemeMode
import app.resound.voiceprint.VoiceprintPerson
import app.resound.voiceprint.VoiceprintRepository
import java.lang.reflect.Proxy
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [32], qualifiers = "w393dp-h852dp-xhdpi")
class SpeakerGestureTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun onlyDeliberateSwipesAssignExistingPeople() {
        val calls = mutableListOf<Pair<Long, Long>>()
        val people = MutableStateFlow(listOf(VoiceprintPerson(0, "我", 0, 0, false),
            VoiceprintPerson(9, "同事", 0, 0, false)))
        val type = VoiceprintRepository::class.java
        val repo = Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { proxy, method, args ->
            when (method.name) {
                "getPeople" -> people
                "assignPerson" -> {
                    calls.add((args[0] as Long) to (args[1] as Long))
                    null
                }
                "equals" -> proxy === args[0]
                "hashCode" -> System.identityHashCode(proxy)
                "toString" -> "test-repo"
                else -> error(method.name)
            }
        } as VoiceprintRepository
        val config = mutableStateOf(SpeakerGestures(false, 0, 9))
        compose.setContent {
            ResoundTheme(ThemeMode.Light) {
                SpeakerSwipeRow(42, repo, config.value) { Box(Modifier.size(300.dp, 100.dp).testTag("speech")) }
            }
        }
        val line = compose.onNodeWithTag("speech")
        line.performTouchInput { swipeLeft() }
        compose.runOnIdle { config.value = config.value.copy(enabled = true) }
        line.performTouchInput { swipeRight() }
        line.performTouchInput { swipeLeft() }
        line.performTouchInput { swipe(center, center.copy(x = center.x + 30f)) }
        line.performTouchInput { swipeUp() }
        compose.runOnIdle { people.value = people.value.take(1) }
        line.performTouchInput { swipeRight() }
        compose.runOnIdle { assertEquals(listOf(42L to 9L, 42L to 0L), calls) }
    }
}
