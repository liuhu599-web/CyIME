package com.kingzcheung.xime.ui.render

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertDoesNotExist
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kingzcheung.xime.settings.SettingsPreferences
import com.kingzcheung.xime.ui.settings.SpeechToTextSettingsContent
import com.kingzcheung.xime.ui.theme.XimeTheme
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 在线文本校正已强制关、入口从语音页删掉（第二十三/二十六版）：语音页不再显示
 * 在线校正开关、等待档位和 API 配置，旧开关存成开也读不回来。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "zh-rCN-w360dp-h920dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SpeechOnlineCorrectionRenderTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun speechPageShowsNoOnlineCorrectionSection() {
        val ctx = rule.activity
        SettingsPreferences.setSttOnlineCorrection(ctx, true)
        assertFalse(SettingsPreferences.isSttOnlineCorrection(ctx))

        rule.setContent {
            XimeTheme {
                SpeechToTextSettingsContent(onBack = {})
            }
        }

        // 页面本身在（语音输入节），在线校正整节不在。
        rule.onNodeWithText("语音输入").assertExists()
        rule.onNodeWithText("在线文本校正").assertDoesNotExist()
        rule.onNodeWithText("本地识别后在线校正").assertDoesNotExist()
        rule.onNodeWithText("校正等待上限").assertDoesNotExist()
        rule.onNodeWithText("在线语音").assertDoesNotExist()
        rule.onNodeWithTag("speech-correction-timeout:600").assertDoesNotExist()
        rule.onNodeWithTag("speech-correction-api-test").assertDoesNotExist()
    }
}
