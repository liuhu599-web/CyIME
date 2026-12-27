package com.kingzcheung.xime.ui.settings

import com.kingzcheung.xime.MainActivity
import com.kingzcheung.xime.keyboard.ToolbarButtonItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 读屏版插件路由整删：旧插件入口（面板「设置」、联网被拦、键盘长按、已下架插件）一律落设置首页，不进插件页。 */
class PluginPageRouteTest {
    private val aiRewrite = "com.kingzcheung.xime.plugin.ai_rewrite"
    private val retired = "com.kingzcheung.xime.plugin.online_asr"

    @Test fun everyEntryLandsOnSettingsHome() {
        assertEquals(SettingsRoutes.Main, MainActivity.pluginLaunchRoute(aiRewrite, settings = false))
        assertEquals(SettingsRoutes.Main, MainActivity.pluginLaunchRoute(aiRewrite, settings = true))
        assertEquals(SettingsRoutes.Main, MainActivity.pluginLaunchRoute(retired, settings = true))
        // 键盘里长按旧插件按钮算出的目标是已删的插件路由，导航守卫拦下落首页。
        val button = ToolbarButtonItem.Plugin("$aiRewrite:open", "AI 改写", null, aiRewrite, "open_panel")
        assertTrue(isBlockedSettingsRoute(menuSettingsEntry(button)!!.target))
        assertTrue(isBlockedSettingsRoute(pluginPageRoute(aiRewrite)))
        assertTrue(isBlockedSettingsRoute(pluginPageRoute(retired)))
    }
}
