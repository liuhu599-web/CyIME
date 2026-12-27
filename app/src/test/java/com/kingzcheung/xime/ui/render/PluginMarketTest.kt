package com.kingzcheung.xime.ui.render

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertDoesNotExist
import androidx.compose.ui.test.assertExists
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kingzcheung.xime.R
import com.kingzcheung.xime.settings.XimeIndexSource
import com.kingzcheung.xime.ui.settings.SettingsScreen
import com.kingzcheung.xime.ui.theme.KeyboardThemes
import com.kingzcheung.xime.ui.theme.XimeTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException

/** 读屏版插件市场整删：市场/管理旧路由落设置首页，随包插件安装一律拒绝（联网开着也不装）。 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class, qualifiers = "zh-rCN-w360dp-h680dp-mdpi")
class PluginMarketTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val app get() = ApplicationProvider.getApplicationContext<Application>()

    @Before fun setup() {
        File(app.filesDir, "rime/xime.custom.yaml").apply {
            parentFile!!.mkdirs()
            writeText("xime_index:\n  base_urls: []\n")
        }
        KeyboardThemes.initFromConfig(app)
    }

    @Test fun marketRouteLandsOnSettingsHome() {
        rule.setContent { XimeTheme { SettingsScreen(initialRoute = "plugins") } }
        rule.onNodeWithText(rule.activity.getString(R.string.settings_title)).assertExists()
        rule.onNodeWithContentDescription("从文件安装插件").assertDoesNotExist()
        rule.onNodeWithContentDescription("插件市场").assertDoesNotExist()
    }

    @Test fun installingAnyBundledPluginIsRefused() = runBlocking {
        for (entry in XimeIndexSource.bundledPlugins(app).plugins) {
            try {
                XimeIndexSource.installMarketPlugin(app, entry.id, entry.resolvedVersion()!!)
                fail("${entry.id} 不该装得上")
            } catch (e: IOException) {
                assertTrue(e.message!!.contains("插件已停用"))
            }
        }
    }
}
