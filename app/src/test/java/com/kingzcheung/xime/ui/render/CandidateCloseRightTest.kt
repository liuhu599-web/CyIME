package com.kingzcheung.xime.ui.render

import androidx.compose.foundation.layout.width
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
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
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 候选栏右键固定默认（第二十七版删三选一）：左边「‹」取消/关联想，右边 ▾/▴ 展开收回，
 * 收起键盘只在空闲时。旧存值写成「经典」（关闭键放右边）或「右侧收起」、左右滑开着，读出来都不算。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w400dp-h800dp-xhdpi")
class CandidateCloseRightTest {
    @get:Rule val rule = createAndroidComposeRule<androidx.activity.ComponentActivity>()
    private val visuals = CandidateBarVisuals(Color.White, Color.Black, Color.Gray)
    private val context get() = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val prefs get() = SettingsPreferences.getPrefsPublic(context)

    @After fun reset() {
        prefs.edit().remove(SettingsPreferences.KEY_CANDIDATE_SWIPE_EXPAND)
            .remove(SettingsPreferences.KEY_CANDIDATE_CLOSE_ON_RIGHT)
            .remove(SettingsPreferences.KEY_CANDIDATE_RIGHT_HIDES)
            .remove(SettingsPreferences.KEY_SHOW_CANDIDATE_CANCEL_BUTTON).commit()
    }

    private val typing = CandidateBarState.ChineseCandidates(listOf("这样就很好", "这样就"), inputText = "zheyangjiuhenhao", hasMore = true)
    private val association = CandidateBarState.AssociationOnly(listOf("，", "啊", "了"), hasMore = true)

    /** 旧存值「经典」：打字、联想时左边照旧取消，右边照旧 ▾，空闲时右边收起键盘。 */
    @Test fun storedCloseOnRightKeepsLeftCancelAndRightArrow() {
        SettingsPreferences.setCandidateSwipeExpand(context, true)
        SettingsPreferences.setCandidateCloseOnRight(context, true)
        val state = mutableStateOf<CandidateBarState>(typing)
        var cancels = 0
        var hides = 0
        var opens = 0
        rule.setContent {
            CandidateBar(state = state.value, visuals = visuals,
                callbacks = CandidateBarCallbacks(onCandidateSelect = { state.value = association },
                    onCancelInput = { cancels++; state.value = CandidateBarState.Idle },
                    onShowMoreCandidates = { opens++ }, onHideKeyboard = { hides++ }),
                showPreeditPreview = false, modifier = Modifier.width(400.dp))
        }
        rule.onNodeWithTag("candidate-close-right").assertDoesNotExist()
        rule.onNodeWithTag("candidate-hide").assertDoesNotExist()
        rule.onNodeWithTag("candidate-expansion").assertExists()
        rule.onNodeWithContentDescription("取消输入", useUnmergedTree = true).assertExists()
        rule.onNodeWithTag("candidate-expansion").performClick()
        rule.runOnIdle { assertEquals(1, opens); assertEquals(0, cancels); assertEquals(0, hides) }
        // 上屏出联想：左边照旧关，右边照旧 ▾。
        rule.onNodeWithTag("bar-candidate:0", useUnmergedTree = true).performClick()
        rule.onNodeWithTag("candidate-close-right").assertDoesNotExist()
        rule.onNodeWithContentDescription("关闭联想", useUnmergedTree = true).assertExists()
        rule.onNodeWithContentDescription("关闭联想", useUnmergedTree = true).performClick()
        rule.runOnIdle { assertEquals(1, cancels); assertEquals(0, hides) }
        // 回到空闲：右边是收起键盘。
        rule.onNodeWithTag("toolbar-hide").performClick()
        rule.runOnIdle { assertEquals(1, hides) }
    }

    /** 「经典」开了左右滑（11-23 他选：滑单独做开关，经典也能滑）：右边照旧是 ▾，左边照旧是「‹」。 */
    @Test fun classicWithSwipeKeepsTheArrow() {
        SettingsPreferences.setCandidateSwipeExpand(context, true)
        assertEquals(false, SettingsPreferences.isCandidateCloseOnRight(context))
        rule.setContent {
            CandidateBar(state = typing, visuals = visuals,
                callbacks = CandidateBarCallbacks(onCandidateSelect = {}, onCancelInput = {}, onShowMoreCandidates = {}, onHideKeyboard = {}),
                showPreeditPreview = false, modifier = Modifier.width(400.dp))
        }
        rule.onNodeWithTag("candidate-close-right").assertDoesNotExist()
        rule.onNodeWithTag("candidate-hide").assertDoesNotExist()
        rule.onNodeWithTag("candidate-expansion").assertExists()
        rule.onNodeWithContentDescription("取消输入", useUnmergedTree = true).assertExists()
    }

    /** 取消键开关照旧管左边的「‹」：关掉就没有取消键，右边 ▾ 不受影响（旧「经典」存值不算）。 */
    @Test fun cancelSwitchStillGovernsLeftKey() {
        SettingsPreferences.setCandidateSwipeExpand(context, true)
        SettingsPreferences.setCandidateCloseOnRight(context, true)
        SettingsPreferences.setShowCandidateCancelButton(context, false)
        rule.setContent {
            CandidateBar(state = typing, visuals = visuals,
                callbacks = CandidateBarCallbacks(onCandidateSelect = {}, onCancelInput = {}, onShowMoreCandidates = {}, onHideKeyboard = {}),
                showPreeditPreview = false, modifier = Modifier.width(400.dp))
        }
        rule.onNodeWithTag("candidate-close-right").assertDoesNotExist()
        rule.onNodeWithContentDescription("取消输入", useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithTag("candidate-expansion").assertExists()
    }

    /** 旧存值「右侧收起」：打字、联想时右边照旧 ▾ 不收键盘，左边「‹」取消。 */
    @Test fun storedHideModeKeepsRightArrow() {
        SettingsPreferences.setCandidateRightKey(context, com.kingzcheung.xime.settings.CandidateRightKey.HIDE)
        assertEquals(false, SettingsPreferences.isCandidateSwipeExpand(context))
        val state = mutableStateOf<CandidateBarState>(typing)
        var cancels = 0
        var hides = 0
        var opens = 0
        rule.setContent {
            CandidateBar(state = state.value, visuals = visuals,
                callbacks = CandidateBarCallbacks(onCandidateSelect = { state.value = association },
                    onCancelInput = { cancels++ }, onShowMoreCandidates = { opens++ }, onHideKeyboard = { hides++ }),
                showPreeditPreview = false, modifier = Modifier.width(400.dp))
        }
        rule.onNodeWithTag("candidate-expansion").assertExists()
        rule.onNodeWithTag("candidate-close-right").assertDoesNotExist()
        rule.onNodeWithTag("candidate-hide").assertDoesNotExist()
        rule.onNodeWithContentDescription("取消输入", useUnmergedTree = true).assertExists()
        rule.onNodeWithTag("candidate-expansion").performClick()
        rule.runOnIdle { assertEquals(1, opens); assertEquals(0, hides); assertEquals(0, cancels) }
        rule.onNodeWithTag("bar-candidate:0", useUnmergedTree = true).performClick()
        rule.onNodeWithTag("candidate-expansion").assertExists()
        rule.runOnIdle { assertEquals(0, hides) }
    }

    @Test fun rightChoiceDoesNothingWhileSwipeExpandIsOff() {
        SettingsPreferences.setCandidateCloseOnRight(context, true)
        rule.setContent {
            CandidateBar(state = typing, visuals = visuals,
                callbacks = CandidateBarCallbacks(onCandidateSelect = {}, onCancelInput = {}, onShowMoreCandidates = {}, onHideKeyboard = {}),
                showPreeditPreview = false, modifier = Modifier.width(400.dp))
        }
        rule.onNodeWithTag("candidate-close-right").assertDoesNotExist()
        rule.onNodeWithTag("candidate-hide").assertDoesNotExist()
        rule.onNodeWithTag("candidate-expansion").assertExists()
    }

}
