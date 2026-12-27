package com.kingzcheung.xime.ui.render

import androidx.compose.foundation.layout.width
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kingzcheung.xime.settings.SettingsPreferences
import com.kingzcheung.xime.ui.keyboard.CandidateBar
import com.kingzcheung.xime.ui.keyboard.CandidateBarCallbacks
import com.kingzcheung.xime.ui.keyboard.CandidateBarState
import com.kingzcheung.xime.ui.keyboard.CandidateBarVisuals
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 平板宽候选栏：左右滑展开已删（强制关）、分体键盘已删（强制关），旧存值开着往左划多少下都不展开，
 * 展开只靠右键 ▾。候选本身照旧能左右滑着看后面的。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w1000dp-h700dp-xhdpi")
class CandidatePullTabletTest {
    @get:Rule val rule = createAndroidComposeRule<androidx.activity.ComponentActivity>()
    private val visuals = CandidateBarVisuals(Color.White, Color.Black, Color.Gray)
    private val prefs get() = SettingsPreferences.getPrefsPublic(ApplicationProvider.getApplicationContext())
    private val words = listOf("你好", "你", "拟好", "泥", "呢", "尼", "妮", "倪", "逆", "腻", "匿", "溺", "拟", "昵", "霓",
        "你们好", "你号", "尼豪", "泥浩", "你好啊")
    private val pinyin = words.map { "ni hao" }

    @Before fun swipeExpandOn() { SettingsPreferences.setCandidateSwipeExpand(ApplicationProvider.getApplicationContext(), true) }

    @After fun reset() { prefs.edit().remove(SettingsPreferences.KEY_CANDIDATE_SWIPE_EXPAND).commit() }

    private fun setBar(opens: () -> Unit) {
        val expanded = mutableStateOf(false)
        rule.setContent {
            CandidateBar(state = CandidateBarState.ChineseCandidates(words, pinyin, inputText = "nihao", hasMore = true),
                    candidatePageExpanded = expanded.value, visuals = visuals,
                    callbacks = CandidateBarCallbacks(onCandidateSelect = {}, onCancelInput = {},
                        onShowMoreCandidates = { opens(); expanded.value = true },
                        onCollapseCandidates = { expanded.value = false }),
                showPreeditPreview = false, modifier = Modifier.width(1000.dp))
        }
    }

    /** 手指往左划一下：从 [from] 到 [to]（拉动区宽度的比例），[ms] 毫秒。 */
    private fun swipeLeft(from: Float = 0.9f, to: Float = 0.45f, ms: Long = 150) {
        rule.onNodeWithTag("candidate-pull-expand", useUnmergedTree = true).performTouchInput {
            swipe(Offset(width * from, centerY), Offset(width * to, centerY), durationMillis = ms)
        }
        rule.waitForIdle()
    }

    /** 不分体宽栏：一下一下快划、慢慢拖，划多少下都不展开；点右键 ▾ 才展开。 */
    @Test fun wideBarSwipesNeverExpandOnlyArrowDoes() {
        var opens = 0
        setBar { opens++ }
        repeat(5) { swipeLeft() }
        repeat(3) { swipeLeft(ms = 900) }
        rule.runOnIdle { assertEquals("左右滑不该展开", 0, opens) }
        rule.onNodeWithTag("candidate-expansion").performClick()
        rule.runOnIdle { assertEquals(1, opens) }
    }
}
