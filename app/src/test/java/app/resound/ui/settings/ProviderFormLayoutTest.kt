package app.resound.ui.settings

import androidx.activity.ComponentActivity
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.test.*
import androidx.compose.ui.geometry.Offset
import app.resound.digest.HeaderEntry
import app.resound.digest.LlmProviders
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import app.resound.digest.AndroidLlmProviders
import app.resound.digest.LlmClient
import app.resound.ui.theme.ResoundTheme
import app.resound.ui.theme.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [32], qualifiers = "w393dp-h850dp-mdpi")
class ProviderFormLayoutTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun openProviders() {
        val providers = AndroidLlmProviders(compose.activity, LlmClient())
        compose.setContent { ResoundTheme(ThemeMode.Dark) { ProvidersCard(providers) } }
    }

    private fun assertNameAndAddressGap() {
        val fields = compose.onAllNodes(hasSetTextAction())
        val name = fields[0].fetchSemanticsNode().layoutInfo
        val address = fields[1].fetchSemanticsNode().layoutInfo
        compose.runOnIdle {
            // 编辑语义在文字层。沿布局树找到两个框的共同父容器，取它直接排列的外框。
            fun ancestors(start: LayoutCoordinates) = generateSequence(start) { it.parentCoordinates }.toList()
            val namePath = ancestors(name.coordinates)
            val addressPath = ancestors(address.coordinates)
            val parent = namePath.first { it in addressPath }
            val nameBox = namePath.first { it.parentCoordinates == parent }
            val addressBox = addressPath.first { it.parentCoordinates == parent }
            val nameBottom = nameBox.positionInRoot().y + nameBox.size.height
            val gap = addressBox.positionInRoot().y - nameBottom
            assertEquals("名称与地址之间的可见间距", with(name.density) { 12.dp.toPx() }, gap, 1f)
        }
    }

    @Test fun downwardSwipeAtModelListBoundaryKeepsProviderDraft() {
        val real = AndroidLlmProviders(compose.activity, LlmClient())
        val providers = object : LlmProviders by real {
            override suspend fun models(id: String?, baseUrl: String, key: String?, headers: List<HeaderEntry>?) =
                List(65) { "model-$it" }
        }
        compose.setContent { ResoundTheme(ThemeMode.Dark) { ProvidersCard(providers) } }
        compose.onNodeWithText("＋ 添加服务商").performClick()
        compose.onNodeWithText("自己填写").performClick()
        val fields = compose.onAllNodes(hasSetTextAction())
        fields[0].performTextReplacement("测试供应商")
        fields[1].performTextReplacement("http://127.0.0.1:11434/v1")
        compose.onNodeWithText("拉取模型").performClick()
        val list = compose.onNodeWithTag("provider-model-list")
        list.performTouchInput { swipeUp() }
        repeat(4) { list.performTouchInput { swipeDown() } }
        compose.onNodeWithText("model-0").performClick()
        compose.onNodeWithText("添加 自定义").assertExists()
        compose.onNodeWithText("测试供应商").assertExists()
        fields[2].assertTextContains("model-0")
    }

    @Test fun draggingHandleMovesProviderAndKeepsActiveSelection() {
        val providers = AndroidLlmProviders(compose.activity, LlmClient())
        fun add(name: String) = providers.saveNow(null, null, name, "http://127.0.0.1/v1", "demo", null, "", "", true)
        val first = add("甲")
        val second = add("乙")
        compose.setContent { ResoundTheme(ThemeMode.Light) { ProvidersCard(providers) } }
        val handle = compose.onNodeWithContentDescription("调整乙顺序")
        val dy = compose.onNodeWithContentDescription("调整甲顺序").fetchSemanticsNode().boundsInRoot.center.y -
            handle.fetchSemanticsNode().boundsInRoot.center.y
        handle.performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(700)
        handle.performTouchInput {
            advanceEventTime(700)
            for (step in 1..10) moveTo(center + Offset(0f, dy * step / 10f), 20)
            up()
        }
        compose.waitForIdle()
        assertEquals(listOf(second, first), providers.saved.value.map { it.id }.filter { it == first || it == second })
        assertEquals(first, providers.activeId.value)
    }

    @Test fun editingSavedTemplateSeparatesFields() {
        openProviders()
        compose.onNodeWithText("编辑").performClick()
        assertNameAndAddressGap()
    }

    @Test
    @Config(qualifiers = "w320dp-h720dp-mdpi")
    fun newCustomProviderSeparatesFieldsOnNarrowScreenWithLargeText() {
        RuntimeEnvironment.setFontScale(1.5f)
        openProviders()
        compose.onNodeWithText("＋ 添加服务商").performClick()
        compose.onNodeWithText("自己填写").performClick()
        assertNameAndAddressGap()
    }
}
