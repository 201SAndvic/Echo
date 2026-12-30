package app.resound.ui.verify

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import app.resound.ui.theme.ResoundTheme
import app.resound.ui.theme.ThemeMode
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [32], qualifiers = "w393dp-h852dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class InputWaveRenderTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun listeningShowsPeakThenPauseClearsIt() {
        val active = mutableStateOf(true)
        val level = mutableStateOf(0f)
        compose.mainClock.autoAdvance = false
        compose.setContent {
            ResoundTheme(ThemeMode.Light) {
                BreathingWave(level.value, active.value, false,
                    Modifier.size(240.dp, 64.dp).background(Color.Black), Color.Red)
            }
        }
        fun redPixels(): Int {
            repeat(8) {
                compose.mainClock.advanceTimeBy(64)
                org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            }
            return compose.runOnUiThread {
                val view = compose.activity.window.decorView
                val image = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
                view.draw(Canvas(image))
                val pixels = IntArray(image.width * image.height)
                image.getPixels(pixels, 0, image.width, 0, 0, image.width, image.height)
                image.recycle()
                pixels.count { android.graphics.Color.red(it) > android.graphics.Color.green(it) + 24 }
            }
        }
        val quiet = redPixels()
        level.value = 0.5f
        val loud = redPixels()
        active.value = false
        val paused = redPixels()
        assertTrue("quiet=$quiet loud=$loud paused=$paused", quiet > 0 && loud > quiet && paused <= quiet)
    }
}
