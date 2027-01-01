package com.kingzcheung.xime.model

import android.content.Context
import com.kingzcheung.xime.settings.SettingsPreferences

/**
 * 首次设置完成标记。原「按设备推荐配置」引导页已删（第二十七版起首次引导只剩启用/准备/选择输入法三步），
 * 这里只留「引导走完了没有」一个标记：新装用户走完首次引导后，[markShown] 才放行首次默认模型下载
 * （[DefaultModelInstaller] 靠 [isShown] 判断要不要等）。
 */
object SetupGuide {
    private const val KEY_SHOWN = "setup_guide_shown"

    /** 首次引导是否已经走完（看过、设置过或点了“以后再说”）。 */
    fun isShown(context: Context): Boolean =
        SettingsPreferences.getPrefsPublic(context).getBoolean(KEY_SHOWN, false)

    fun markShown(context: Context) {
        SettingsPreferences.getPrefsPublic(context).edit().putBoolean(KEY_SHOWN, true).apply()
        // 新装的用户走完首次引导才开始下首次默认模型。
        DefaultModelInstaller.start(context.applicationContext)
    }
}
