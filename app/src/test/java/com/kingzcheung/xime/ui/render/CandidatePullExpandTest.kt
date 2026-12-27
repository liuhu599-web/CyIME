package com.kingzcheung.xime.ui.render

import androidx.compose.foundation.layout.width
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.core.app.ApplicationProvider
import com.kingzcheung.xime.settings.SettingsPreferences
import com.kingzcheung.xime.ui.keyboard.CandidateBar
import com.kingzcheung.xime.ui.keyboard.CandidateBarCallbacks
import com.kingzcheung.xime.ui.keyboard.CandidateBarState
import com.kingzcheung.xime.ui.keyboard.CandidateBarVisuals
import org.junit.Assert.assertEquals
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 候选左右滑展开已删（第二十三版强制关，读屏摸选时滑过误展开/误收起）：旧存值开着也不拉，
 * 展开收回只靠候选栏右键 ▾/▴（右键用法三选一同删、固定默认，见 CandidateRightKeySettingTest）。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w900dp-h1400dp-hdpi")
class CandidatePullExpandTest {
    @get:Rule val rule = createAndroidComposeRule<androidx.activity.ComponentActivity>()
    private val visuals = CandidateBarVisuals(Color.White, Color.Black, Color.Gray)
    private val prefs get() = SettingsPreferences.getPrefsPublic(ApplicationProvider.getApplicationContext())

    @Before fun swipeExpandOn() { SettingsPreferences.setCandidateSwipeExpand(ApplicationProvider.getApplicationContext(), true) }

    @After fun resetSwipeExpand() {
        prefs.edit().remove(SettingsPreferences.KEY_CANDIDATE_SWIPE_EXPAND).remove(SettingsPreferences.KEY_CANDIDATE_CLOSE_ON_RIGHT)
            .remove(SettingsPreferences.KEY_SHOW_CANDIDATE_CANCEL_BUTTON)
            .remove(SettingsPreferences.KEY_CANDIDATE_PULL_THRESHOLD_DP).commit()
    }

    /** 第二十三版起左右滑展开强制关（摸选候选时滑过误展开）：旧存值写成开也不算，往左拉、往右拉都不展开不收回，展开收回只靠右边 ▾/▴。 */
    @Test fun swipeExpandIsOffByDefault() {
        SettingsPreferences.setCandidateSwipeExpand(ApplicationProvider.getApplicationContext(), true)
        assertEquals(false, SettingsPreferences.isCandidateSwipeExpand(ApplicationProvider.getApplicationContext()))
        val expanded = mutableStateOf(false)
        var opens = 0
        var closes = 0
        var backs = 0
        rule.setContent {
            CandidateBar(state = CandidateBarState.ChineseCandidates(listOf("你好", "你"), inputText = "nihao", hasMore = true),
                candidatePageExpanded = expanded.value, visuals = visuals,
                callbacks = CandidateBarCallbacks(onCandidateSelect = {},
                    onShowMoreCandidates = { opens++; expanded.value = true },
                    onCollapseCandidates = { closes++; expanded.value = false },
                    onBack = { backs++; expanded.value = false }),
                showPreeditPreview = false, modifier = Modifier.width(360.dp))
        }
        val pull = rule.onNodeWithTag("candidate-pull-expand", useUnmergedTree = true)
        pull.pullAcross()
        rule.runOnIdle { assertEquals(0, opens) }
        rule.onNodeWithTag("candidate-expansion").performClick()
        rule.runOnIdle { assertEquals(1, opens); assertEquals(true, expanded.value) }
        pull.pullAcross(leftward = false)
        rule.runOnIdle { assertEquals(0, closes); assertEquals(true, expanded.value) }
        rule.onNodeWithTag("candidate-expansion").performClick()
        rule.runOnIdle { assertEquals(1, backs); assertEquals(false, expanded.value) }
    }

}
