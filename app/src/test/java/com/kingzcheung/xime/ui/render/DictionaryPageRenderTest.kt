package com.kingzcheung.xime.ui.render

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kingzcheung.xime.settings.CellDictionaryState
import com.kingzcheung.xime.settings.InstalledCellDictionary
import com.kingzcheung.xime.ui.settings.CellDictionarySettingsPanel
import com.kingzcheung.xime.ui.settings.DictionarySettingsContent
import com.kingzcheung.xime.ui.theme.KeyboardThemes
import com.kingzcheung.xime.ui.theme.XimeTheme
import com.kingzcheung.xime.viewmodel.CellDictionaryUiState
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * 重构后的词库页：左为整页（我的短语 / 查词标签），右为「导入的词库」开了一个 12 万条的词库时底部的代价和删除按钮。
 * 浅色、深色各一张。只在设置了 CYIME_RENDER_OUT 时出图。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w880dp-h900dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DictionaryPageRenderTest {
    @get:Rule val rule = createAndroidComposeRule<androidx.activity.ComponentActivity>()

    @Test fun installedDictionaryExplainsWhenRemovalIsAvailable() {
        val id = "import_test"
        val item = InstalledCellDictionary(id, "测试词库", "导入", 10, sha256 = "test")
        val state = mutableStateOf(CellDictionaryState(installed = listOf(item), selected = setOf(id), applied = setOf(id)))
        val removed = mutableListOf<String>()
        rule.setContent {
            CellDictionarySettingsPanel(CellDictionaryUiState(dictionaries = state.value, busy = false), {}, {}, { _, _ -> }, {},
                {}, {}, onRemove = { removed.add(it) }, embedded = true)
        }
        rule.onNode(hasSetTextAction()).performTextInput(item.name)
        rule.onNodeWithContentDescription("${item.name}的更多操作").performClick()
        rule.onNodeWithText("删除前请关闭词库并应用更改").assertIsNotEnabled()
        System.getenv("CYIME_RENDER_OUT")?.let { out ->
            rule.runOnIdle {
                val popup = android.view.inspector.WindowInspector.getGlobalWindowViews().last()
                val bitmap = Bitmap.createBitmap(popup.width, popup.height, Bitmap.Config.ARGB_8888)
                popup.draw(android.graphics.Canvas(bitmap))
                File(out, "dictionary-remove.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
        }
        rule.runOnIdle { state.value = state.value.copy(selected = emptySet()) }
        rule.onNodeWithText("应用更改后可删除").assertIsNotEnabled()
        rule.runOnIdle { state.value = state.value.copy(applied = emptySet()) }
        rule.onNodeWithText("删除词库").assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick)
        rule.runOnIdle { org.junit.Assert.assertEquals(listOf(id), removed) }
    }

    /** 第三十二版五标签顺序与语音自学习标签：全名、选中语义、错词反馈常驻、空词库只留导入新建。 */
    @Test fun dictionaryTabsOrderAndSelfLearnTab() {
        rule.setContent {
            XimeTheme(darkTheme = false) {
                DictionarySettingsContent(onBack = {}, initialTab = 1)
            }
        }
        val titles = listOf("我的短语", "语音自学习", "下载/导入词库", "删掉的候选", "查词")
        var previousLeft = -1f
        titles.forEachIndexed { index, title ->
            val node = rule.onNodeWithTag("dictionary-tab-$index")
            node.assertIsDisplayed()
            val left = node.fetchSemanticsNode().boundsInRoot.left
            org.junit.Assert.assertTrue("$title 应排在前一标签右边", left > previousLeft)
            previousLeft = left
            rule.onAllNodesWithText(title)[0].assertIsDisplayed()
        }
        rule.onNodeWithTag("dictionary-tab-1").assertIsSelected()
        // 错词反馈常驻行不随标签消失；状态行与四字规则在。
        rule.onNodeWithText("错词反馈").assertIsDisplayed()
        rule.onNodeWithTag("self-learn-status").assertIsDisplayed()
        rule.onNodeWithText("只学四个字以上的完整词和纠错对", substring = true).assertIsDisplayed()
        // 打字候选学习单独成组、标明只管打字排位。
        rule.onNodeWithText("打字候选学习").assertIsDisplayed()
        rule.onNodeWithText("选词记忆").assertIsDisplayed()
        rule.onNodeWithText("只管打字候选排位", substring = true).assertIsDisplayed()
        // 空词库（全新 filesDir）只留导入与新建，没有导出/编辑/删除假入口。
        rule.onNodeWithTag("self-learn-import").assertExists()
        rule.onNodeWithTag("self-learn-new").assertExists()
        rule.onNodeWithTag("self-learn-export").assertDoesNotExist()
        rule.onNodeWithTag("self-learn-edit").assertDoesNotExist()
        rule.onNodeWithTag("self-learn-delete").assertDoesNotExist()
    }

    @Test fun renderDictionaryPage() {
        val out = System.getenv("CYIME_RENDER_OUT")
        assumeTrue(!out.isNullOrEmpty())
        val context = ApplicationProvider.getApplicationContext<Context>()
        KeyboardThemes.initFromConfig(context)
        val dark = mutableStateOf(false)
        val cells = CellDictionaryUiState(
            dictionaries = CellDictionaryState(
                installed = listOf(
                    InstalledCellDictionary("builtin_arknights", "明日方舟", "电子游戏", 5645, sha256 = "a"),
                    InstalledCellDictionary("builtin_dota2", "Dota2", "电子游戏", 1599, english = 634, sha256 = "b"),
                    InstalledCellDictionary("builtin_genshin", "原神", "电子游戏", 507, english = 123, sha256 = "c"),
                    InstalledCellDictionary("builtin_programming", "编程常用", "编程与 AI", 1530, english = 478, sha256 = "d"),
                    InstalledCellDictionary("local_aaaaaaaaaaaaaaaaaaaaaaaa", "我的行业词库", "本地导入", 120_000, 35, sha256 = "e"),
                ),
                selected = setOf("builtin_arknights", "builtin_dota2", "local_aaaaaaaaaaaaaaaaaaaaaaaa"),
                applied = setOf("builtin_arknights"),
            ),
            busy = false,
        )
        rule.setContent {
            XimeTheme(darkTheme = dark.value) {
                Row {
                    Box(Modifier.width(420.dp).fillMaxHeight()) { DictionarySettingsContent(onBack = {}) }
                    Spacer(Modifier.width(40.dp))
                    Box(Modifier.width(420.dp).fillMaxHeight()) {
                        CellDictionarySettingsPanel(cells, {}, {}, { _, _ -> }, {}, {}, {}, onRemove = {}, embedded = true)
                    }
                }
            }
        }
        File(out!!).mkdirs()
        fun shot(name: String) {
            rule.waitForIdle()
            val root = rule.activity.window.decorView
            val bitmap = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
            rule.runOnIdle { root.draw(android.graphics.Canvas(bitmap)) }
            File(out, "dictionary-$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        for (theme in listOf("light", "dark")) {
            rule.runOnIdle { dark.value = theme == "dark" }
            rule.onAllNodesWithText("我的短语")[0].performClick()
            shot("phrases-$theme")
            rule.onAllNodesWithText("查词")[0].performSemanticsAction(SemanticsActions.OnClick)
            shot("lookup-$theme")
            rule.onAllNodesWithText("删掉的候选")[0].performSemanticsAction(SemanticsActions.OnClick)
            shot("removed-$theme")
        }
    }
}
