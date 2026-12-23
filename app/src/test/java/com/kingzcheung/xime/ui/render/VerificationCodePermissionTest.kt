package com.kingzcheung.xime.ui.render

import android.Manifest.permission.RECEIVE_SMS
import android.app.Application
import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.Canvas
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kingzcheung.xime.clipboard.VerificationCodeNotificationListenerService
import com.kingzcheung.xime.settings.SettingsPreferences
import com.kingzcheung.xime.ui.settings.VerificationCodeSettings
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class, qualifiers = "zh-rCN-w360dp-h400dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class VerificationCodePermissionTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    /** 主路改通知读取：拨开开关先记下意愿并引导去系统设置，允许通知读取回来即生效并朗读提示。 */
    @Test fun enablingGuidesToNotificationAccessAndCompletesOnReturn() {
        val app = rule.activity.application
        val scenario = rule.activityRule.scenario
        shadowOf(app).denyPermissions(RECEIVE_SMS)
        SettingsPreferences.setSmsCodeEnabled(app, false)
        rule.setContent { MaterialTheme { VerificationCodeSettings() } }
        // 第一个开关是「验证码自动获取」；下面还有「验证码发到其他设备」。
        val toggle = rule.onAllNodes(isToggleable())[0]
        val guide = rule.onNodeWithText("还差一步", substring = true)
        toggle.assertIsOff().performClick()
        // 意愿已记下、开关开着，引导行出现，并已打开系统通知读取设置。
        toggle.assertIsOn()
        assertTrue(SettingsPreferences.isSmsCodeEnabled(app))
        guide.assertIsDisplayed()
        rule.runOnIdle {
            val started = shadowOf(rule.activity).nextStartedActivity
            assertEquals(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS, started.action)
        }
        saveImage("guide")

        // 用户在系统设置里允许了通知读取，回来：引导消失，朗读提示行出现。
        scenario.moveToState(Lifecycle.State.CREATED)
        Settings.Secure.putString(app.contentResolver, "enabled_notification_listeners",
            ComponentName(app, VerificationCodeNotificationListenerService::class.java).flattenToString())
        scenario.moveToState(Lifecycle.State.RESUMED)
        guide.assertDoesNotExist()
        rule.onNodeWithText("通知读取权限已开启", substring = true).assertIsDisplayed()
        toggle.assertIsOn()
        saveImage("allowed")

        toggle.performClick()
        scenario.moveToState(Lifecycle.State.CREATED)
        scenario.moveToState(Lifecycle.State.RESUMED)
        guide.assertDoesNotExist()
        toggle.assertIsOff()
        assertFalse(SettingsPreferences.isSmsCodeEnabled(app))
    }

    private fun saveImage(state: String) {
        val out = System.getenv("CYIME_RENDER_OUT") ?: return
        val root = rule.activity.window.decorView
        val image = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        rule.runOnIdle { root.draw(Canvas(image)) }
        File(out, "sms-$state.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
