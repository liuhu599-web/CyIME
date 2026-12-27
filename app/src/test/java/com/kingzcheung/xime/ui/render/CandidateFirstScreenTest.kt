package com.kingzcheung.xime.ui.render

import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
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
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 候选左右滑展开已删（强制关）：不再有「一屏到头拉开」，整页候选都排在栏里能滑着看，
 * 展开只靠右键 ▾；旧存值开着也一样。宽屏一屏排不满也不再自动接上展开列表填满。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w400dp-h800dp-xhdpi")
// 「一屏」按字宽算：默认的假排版里字宽不真实，量出来的一屏和实际排出来的对不上（11-22 电脑上全量：排到了第 19 个）。
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CandidateFirstScreenTest {
    @get:Rule val rule = createAndroidComposeRule<androidx.activity.ComponentActivity>()
    private val visuals = CandidateBarVisuals(Color.White, Color.Black, Color.Gray)
    private val context get() = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val words = listOf("你好", "你", "拟好", "泥", "呢", "尼", "妮", "倪", "逆", "腻", "匿", "溺", "拟", "昵", "霓",
        "你们好", "你号", "尼豪", "泥浩", "你好啊")
    private val typing = CandidateBarState.ChineseCandidates(words, words.map { "ni hao" }, inputText = "nihao", hasMore = true)

    @After fun reset() {
        SettingsPreferences.getPrefsPublic(context).edit().remove(SettingsPreferences.KEY_CANDIDATE_SWIPE_EXPAND).commit()
    }

    private fun pullLeft() {
        rule.onNodeWithTag("candidate-pull-expand", useUnmergedTree = true).performTouchInput {
            swipe(Offset(width * 0.95f, centerY), Offset(width * 0.05f, centerY), durationMillis = 400)
        }
        rule.waitForIdle()
    }

    /** 整页 20 个候选都排在栏里，能滑到第 20 个；往左拉不展开，点右键 ▾ 才展开。 */
    @Test fun wholePageStaysInTheBarAndOnlyArrowExpands() {
        var opens = 0
        rule.setContent {
            CandidateBar(state = typing, visuals = visuals,
                callbacks = CandidateBarCallbacks(onCandidateSelect = {}, onCancelInput = {}, onShowMoreCandidates = { opens++ }),
                showPreeditPreview = false, modifier = Modifier.width(400.dp))
        }
        rule.onNodeWithTag("candidate-scroll-row", useUnmergedTree = true).performScrollToIndex(19)
        rule.onNodeWithTag("bar-candidate:19", useUnmergedTree = true).fetchSemanticsNode()
        pullLeft()
        rule.runOnIdle { assertEquals("左右滑不该展开", 0, opens) }
        rule.onNodeWithTag("candidate-expansion").performClick()
        rule.runOnIdle { assertEquals(1, opens) }
    }

    /** 旧存值把左右滑写成开：读出来仍是关，整页照旧、拉不开（联想同理）。 */
    @Test fun storedSwipeOnStillKeepsWholePage() {
        SettingsPreferences.setCandidateSwipeExpand(context, true)
        assertEquals(false, SettingsPreferences.isCandidateSwipeExpand(context))
        var opens = 0
        rule.setContent {
            CandidateBar(state = CandidateBarState.AssociationOnly(words, hasMore = true), visuals = visuals,
                callbacks = CandidateBarCallbacks(onCandidateSelect = {}, onCancelInput = {}, onAssociationSelect = {},
                    onShowMoreCandidates = { opens++ }),
                showPreeditPreview = false, modifier = Modifier.width(400.dp))
        }
        pullLeft()
        rule.runOnIdle { assertEquals("联想往左拉不该展开", 0, opens) }
    }
}

/** 平板宽屏：一屏排不满也不自动接展开列表（左右滑展开已删），展开只靠右键 ▾。 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w1000dp-h700dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CandidateFirstScreenWideTest {
    @get:Rule val rule = createAndroidComposeRule<androidx.activity.ComponentActivity>()
    private val context get() = ApplicationProvider.getApplicationContext<android.app.Application>()

    @After fun reset() {
        SettingsPreferences.getPrefsPublic(context).edit().remove(SettingsPreferences.KEY_CANDIDATE_SWIPE_EXPAND).commit()
    }

    @Test fun shortPageDoesNotAskForMore() {
        SettingsPreferences.setCandidateSwipeExpand(context, true)
        var extends = 0
        var opens = 0
        rule.setContent {
            CandidateBar(state = CandidateBarState.ChineseCandidates(listOf("你", "拟", "泥", "呢"), inputText = "ni", hasMore = true),
                visuals = CandidateBarVisuals(Color.White, Color.Black, Color.Gray),
                callbacks = CandidateBarCallbacks(onCandidateSelect = {}, onCancelInput = {},
                    onShowMoreCandidates = { opens++ },
                    onCandidateStripNearEnd = { extends++ }),
                showPreeditPreview = false, modifier = Modifier.width(1000.dp))
        }
        rule.runOnIdle { assertEquals("一屏没排满也不接后面的：$extends", 0, extends) }
        rule.onNodeWithTag("candidate-expansion").performClick()
        rule.runOnIdle { assertEquals(1, opens) }
    }
}
