package com.kingzcheung.xime.ui.render

import android.graphics.Bitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertDoesNotExist
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import com.kingzcheung.xime.settings.PortableBackup
import com.kingzcheung.xime.settings.QwertySwipeSymbols
import com.kingzcheung.xime.ui.settings.PortableMergeDialog
import com.kingzcheung.xime.ui.settings.QwertySymbolEditor
import com.kingzcheung.xime.ui.settings.WebDavSettingsContent
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kingzcheung.xime.ui.settings.BackupSettingsContent
import com.kingzcheung.xime.ui.theme.XimeTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "zh-rCN-w360dp-h780dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PortableBackupRenderTest {
    @get:Rule val rule = createAndroidComposeRule<androidx.activity.ComponentActivity>()

    @Test fun backupPageOnlyHasLocalZipActions() {
        // 第二十七版备份只留本地导出/导入：按键备份、跨端 JSON、符号预设入口都已删
        // （旧文件仍可从「从备份恢复」选进来识别）。
        rule.setContent { XimeTheme { BackupSettingsContent(onBack = {}) } }
        rule.onNodeWithText("导出备份").performScrollTo().assertIsEnabled()
        rule.onNodeWithText("从备份恢复").assertIsEnabled()
        rule.onNodeWithText("导出按键").assertDoesNotExist()
        rule.onNodeWithText("导入按键").assertDoesNotExist()
        rule.onNodeWithText("管理符号预设").assertDoesNotExist()
        rule.onNodeWithText("导入 JSON").assertDoesNotExist()
        rule.onNodeWithText("导出 JSON").assertDoesNotExist()
        System.getenv("CYIME_RENDER_OUT")?.let { out ->
            rule.runOnIdle {
                val view = rule.activity.window.decorView
                val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
                view.draw(android.graphics.Canvas(bitmap))
                File(out, "portable-backup.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
        }
    }

    private fun capture(name: String) {
        System.getenv("CYIME_RENDER_OUT")?.let { out ->
            rule.runOnIdle {
                val view = android.view.inspector.WindowInspector.getGlobalWindowViews().last()
                val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
                view.draw(android.graphics.Canvas(bitmap))
                File(out, name).outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
        }
    }

    @Test fun sharedDialogCanMergePersonalDataAlone() {
        val plan = PortableBackup.decode("""{"schema":1,"preferences":{"Theme":"light","PairedSymbols":true},
            "phrases":[{"Code":"dz","Text":"我的地址"}]}""")
        var selection: PortableBackup.Plan? = null
        rule.setContent { XimeTheme { PortableMergeDialog(plan, {}) { selection = it } } }
        rule.onNodeWithText("输入偏好").performClick()
        rule.onNodeWithText("外观与显示").performClick()
        rule.onNodeWithText("个人数据").performClick()
        rule.onNodeWithText("合并").assertIsNotEnabled()
        rule.onNodeWithText("个人数据").performClick()
        capture("portable-merge.png")
        rule.onNodeWithText("合并").performClick()
        rule.runOnIdle { check(selection == plan.select(false, false, true)) }
    }

    @Test fun webDavPageOnlyShowsDisabledNotice() {
        // 第二十七版 WebDAV 云备份整删：这一页只剩停用说明，没有上传入口。
        rule.setContent { XimeTheme { WebDavSettingsContent(onBack = {}) } }
        rule.onNodeWithText("云端备份已停用，备份只保存在本机。导出、导入在「备份与恢复」里。")
            .assertIsDisplayed()
        rule.onNodeWithText("上传跨端备份（JSON）").assertDoesNotExist()
        rule.onNodeWithText("上传 ZIP").assertDoesNotExist()
        capture("portable-webdav.png")
    }

    @Test fun backupPageHasNoKeySectionAndSymbolEditorUsesPresetLabels() {
        QwertySwipeSymbols.saveVersion(rule.activity, "测试预设", QwertySwipeSymbols.slotIds.associateWith { "★" })
        val showEditor = androidx.compose.runtime.mutableStateOf(false)
        rule.setContent {
            XimeTheme {
                Surface(Modifier.requiredSize(420.dp, 1180.dp)) {
                    if (!showEditor.value) BackupSettingsContent(onBack = {})
                    else QwertySymbolEditor(onBack = {})
                }
            }
        }
        rule.onNodeWithText("自定义按键备份").assertDoesNotExist()
        rule.onNodeWithText("导出按键").assertDoesNotExist()
        rule.onNodeWithText("导入按键").assertDoesNotExist()
        rule.onNodeWithText("管理符号预设").assertDoesNotExist()
        capture("backup-key-section.png")

        rule.runOnIdle { showEditor.value = true }
        rule.waitForIdle()
        rule.onNodeWithTag("symbol-menu").performClick()
        rule.onNodeWithText("保存符号预设").assertIsDisplayed()
        rule.onNodeWithText("载入符号预设").assertIsDisplayed()
        capture("symbol-preset-menu.png")
    }
}
