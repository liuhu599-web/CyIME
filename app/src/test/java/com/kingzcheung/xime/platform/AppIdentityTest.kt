package com.kingzcheung.xime.platform

import com.kingzcheung.xime.BuildConfig
import com.kingzcheung.xime.service.VoiceSelfLearn
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** 第42版名字版本统一：名字、版本常量、导出日志/词库名头、Manifest 字面量一字不差。 */
class AppIdentityTest {

    @Test fun nameAndVersionConstants() {
        assertEquals("离线输入法", AppIdentity.NAME)
        assertEquals("离线输入法设置", AppIdentity.SETTINGS_TITLE)
        assertEquals("关于离线输入法", AppIdentity.ABOUT_TITLE)
        assertEquals("离线输入法测试验证码通知读取", AppIdentity.NOTIFICATION_LISTENER_LABEL)
        assertEquals("1.42.0", BuildConfig.VERSION_NAME)
        assertEquals(20261650, BuildConfig.VERSION_CODE)
        assertEquals(42, BuildConfig.SR_EDITION)
        assertEquals("1.16.13", BuildConfig.UPSTREAM_VERSION)
    }

    @Test fun aboutPageThreeLines() {
        assertEquals("离线输入法", AppIdentity.NAME)
        assertEquals("第42版·版本1.42.0 (20261650)", AppIdentity.aboutVersionLine())
        assertEquals("基于CyIME 1.16.13·构建abc1234", AppIdentity.aboutUpstreamLine("abc1234"))
    }

    @Test fun diagnosticLogNameAndHeader() {
        assertEquals("离线输入法-诊断日志-2026-12-24.log",
            AppIdentity.diagnosticLogFileName("2026-12-24"))
        assertTrue(AppIdentity.isDiagnosticLogFileName("离线输入法-诊断日志-2026-12-24.log"))
        assertFalse(AppIdentity.isDiagnosticLogFileName("kime_20261224.log"))
        assertEquals("离线输入法 1.42.0 第42版 (20261650) | Xiaomi 23127PN0CC",
            AppIdentity.logHeaderLine("Xiaomi 23127PN0CC"))
    }

    @Test fun selfLearnExportNameAndHeader() {
        assertEquals("离线输入法-自学习词库.txt", AppIdentity.SELF_LEARN_FILE_NAME)
        assertEquals("# 离线输入法自学习词库", AppIdentity.SELF_LEARN_HEADER)
        // 实际导出文本的文件头就是这一行开头，旧文件导入靠跳过 # 说明行，不受改名影响。
        assertTrue(VoiceSelfLearn.exportText(emptyList())
            .startsWith("# 离线输入法自学习词库，一行一个词"))
    }

    @Test fun manifestLabelsAreLiteralsMatchingTheName() {
        val manifest = File("src/main/AndroidManifest.xml").readText()
        // 输入法服务与通知读取 label 写字面量（更新途中读不到资源也不退回类名），与常量一字不差。
        assertTrue(manifest.contains("android:label=\"离线输入法测试\""))
        assertTrue(manifest.contains("android:label=\"离线输入法测试验证码通知读取\""))
        val strings = File("src/main/res/values/strings.xml").readText()
        assertTrue(strings.contains("<string name=\"app_name\" translatable=\"false\">离线输入法测试</string>"))
        assertTrue(strings.contains("<string name=\"settings_title\">离线输入法设置</string>"))
        assertTrue(strings.contains("<string name=\"item_about_title\">关于离线输入法</string>"))
    }

    @Test fun exportPrefixIsUnified() {
        assertEquals("离线输入法-", AppIdentity.EXPORT_PREFIX)
        assertTrue(AppIdentity.SELF_LEARN_FILE_NAME.startsWith(AppIdentity.EXPORT_PREFIX))
        assertTrue(AppIdentity.diagnosticLogFileName("2026-12-24")
            .startsWith(AppIdentity.EXPORT_PREFIX))
    }
}
