package com.kingzcheung.xime

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** 第43版：审核问题、翻译全删、七项待办的源码守卫。 */
class V42AuditTranslateSevenTest {

    private fun src(path: String) = File(path).readText()

    @Test fun versionAndArm64Locked() {
        val gradle = src("build.gradle.kts")
        assertTrue(gradle.contains("versionName = \"1.43.0\""))
        assertTrue(gradle.contains("versionCode = 20261651"))
        assertTrue(gradle.contains("include(\"arm64-v8a\")"))
        assertFalse(gradle.contains("abiFilters +="))
        assertFalse(gradle.contains("isUniversalApk = true"))
    }

    @Test fun translationRemoved() {
        assertFalse(File("src/main/java/com/kingzcheung/xime/translate").exists())
        assertFalse(File("../plugins/translate").exists())
        val catalog = src("src/main/java/com/kingzcheung/xime/model/BuiltinModelCatalog.kt")
        assertFalse(catalog.contains("translate-zh-en"))
        val gradle = src("build.gradle.kts")
        assertFalse(gradle.contains("offline-translate"))
        assertFalse(gradle.contains("libcytranslate"))
    }

    @Test fun sevenItems() {
        // 联想学习数据锚点与分区标题一致
        assertTrue(src("src/main/java/com/kingzcheung/xime/ui/settings/SettingsSearch.kt")
            .contains("anchor = \"联想学习数据（键盘打字）\""))
        // 中排分号旧存值不再读取
        assertTrue(src("src/main/java/com/kingzcheung/xime/ui/keyboard/KeyboardInputPreferences.kt")
            .contains("qwertySemicolonKey = false"))
        // 验证码通知走平台守卫
        assertFalse(src("src/main/java/com/kingzcheung/xime/clipboard/VerificationCodeNotificationListenerService.kt")
            .contains("Build.VERSION.SDK_INT"))
        // 编辑长按 Tab：读屏模式不挂（白名单外）
        assertTrue(src("src/main/java/com/kingzcheung/xime/ui/keyboard/EditKeyboardLayout.kt")
            .contains("tab = if (selecting || screenReaderTyping) null else tab"))
        // 角标手势：读屏模式禁用
        assertTrue(src("src/main/java/com/kingzcheung/xime/ui/keyboard/KeyButton.kt")
            .contains("读屏打字模式下角标上下滑/长按菜单"))
        // 商店模型索引不再列已删手写模型
        val models = src("../store/models/index.yaml")
        assertFalse(models.contains("ochwpro"))
        assertTrue(models.contains("t9-ngram"))
    }
}
