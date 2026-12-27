package com.kingzcheung.xime.ui.render

import android.content.Context
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kingzcheung.xime.settings.SettingsPreferences
import com.kingzcheung.xime.ui.settings.LayoutDisplaySettingsContent
import com.kingzcheung.xime.ui.theme.KeyboardThemes
import com.kingzcheung.xime.ui.theme.XimeTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 候选栏右键用法三选一（默认/经典/右侧收起）已删（第二十七版）：右键固定默认展开/收起，
 * 左右滑展开强制关，旧存值（经典/右侧收起/左右滑开）读出来一律不算；候选词页只剩
 * 每页候选词数与左边取消键、关联想叉号两个开关。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w360dp-h760dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CandidateRightKeySettingTest {
    @get:Rule val rule = createAndroidComposeRule<androidx.activity.ComponentActivity>()
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    @Before @After fun reset() {
        SettingsPreferences.getPrefsPublic(context).edit()
            .remove(SettingsPreferences.KEY_CANDIDATE_SWIPE_EXPAND)
            .remove(SettingsPreferences.KEY_CANDIDATE_CLOSE_ON_RIGHT)
            .remove(SettingsPreferences.KEY_CANDIDATE_SWIPE_BEFORE_CLOSE)
            .remove(SettingsPreferences.KEY_CANDIDATE_RIGHT_HIDES)
            .remove(SettingsPreferences.KEY_SHOW_CANDIDATE_CANCEL_BUTTON).commit()
    }

    @Test fun candidatesPageHasNoRightKeyCards() {
        KeyboardThemes.initFromConfig(context)
        rule.setContent { XimeTheme(darkTheme = false, themeId = "soft_blue") {
            LayoutDisplaySettingsContent(onBack = {}, initialPage = "candidates") } }
        rule.waitForIdle()
        for (mode in listOf("expand", "close", "hide"))
            rule.onNodeWithTag("candidate-right-key:$mode").assertDoesNotExist()
        rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasTestTag("settings-search-anchor:显示 ‹ 取消键"))
        rule.onNodeWithText("显示 ‹ 取消键").assertExists()
        rule.onNodeWithText("右侧收起").assertDoesNotExist()
        assertEquals(com.kingzcheung.xime.settings.CandidateRightKey.EXPAND,
            SettingsPreferences.candidateRightKey(context))
    }

    /** 旧存值写成经典/右侧收起、左右滑开：读出来仍是默认展开、左右滑关、关闭键不在右边。 */
    @Test fun storedClassicAndHideAreIgnored() {
        for (mode in com.kingzcheung.xime.settings.CandidateRightKey.entries) {
            SettingsPreferences.setCandidateRightKey(context, mode)
            SettingsPreferences.setCandidateSwipeExpand(context, true)
            assertEquals(mode.name, com.kingzcheung.xime.settings.CandidateRightKey.EXPAND,
                SettingsPreferences.candidateRightKey(context))
            assertEquals(mode.name, false, SettingsPreferences.isCandidateSwipeExpand(context))
            assertEquals(mode.name, false, SettingsPreferences.isCandidateCloseOnRight(context))
        }
        SettingsPreferences.setCandidateRightKeyCloses(context, true)
        assertEquals(false, SettingsPreferences.isCandidateSwipeExpand(context))
        assertEquals(false, SettingsPreferences.isCandidateCloseOnRight(context))
    }
}
