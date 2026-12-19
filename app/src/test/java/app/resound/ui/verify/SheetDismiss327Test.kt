package app.resound.ui.verify

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import app.resound.ui.theme.ResoundTheme
import app.resound.ui.theme.ThemeMode
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** 327：不让关的面板被划走后要回来，不能留下看不见的窗口挡住整页。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = android.app.Application::class, sdk = [35], qualifiers = "w393dp-h852dp-xhdpi")
class SheetDismiss327Test {
    @get:Rule val compose = createAndroidComposeRule<androidx.activity.ComponentActivity>()
    private fun swipeAway(title: String) {
        compose.onNodeWithText(title).performTouchInput { swipeDown(startY = 0f, endY = 1800f, durationMillis = 150) }
        compose.mainClock.advanceTimeBy(3_000)
        compose.waitForIdle()
    }

    @Test fun refusedDismissBringsTheSheetBack() {
        var asked = 0
        compose.setContent { ResoundTheme(ThemeMode.Light) { RsSheet("不能关", onDismiss = { asked++ }) { Text("内容"); Spacer(Modifier.height(200.dp)) } } }
        compose.waitForIdle()
        swipeAway("不能关")
        assertEquals(1, asked)
        compose.onNodeWithText("不能关").assertIsDisplayed()
    }

}
