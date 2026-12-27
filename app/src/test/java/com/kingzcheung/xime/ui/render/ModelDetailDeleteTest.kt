package com.kingzcheung.xime.ui.render

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kingzcheung.xime.model.ModelStorage
import com.kingzcheung.xime.settings.SettingsPreferences
import com.kingzcheung.xime.ui.settings.SettingsScreen
import com.kingzcheung.xime.ui.settings.modelDeleteNote
import com.kingzcheung.xime.ui.theme.KeyboardThemes
import com.kingzcheung.xime.ui.theme.XimeTheme
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * 模型详情页已随市场路由整删（第二十七版，旧路由落首页）；模型删除在系统 › 模型管理：
 * 语音/整句行给删除大按钮，白名单外已装旧模型（如俄语补全词表 words-ru，只留中英后已停用）
 * 在「已停用的旧模型」组只给删除。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class, qualifiers = "zh-rCN-w360dp-h680dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ModelDetailDeleteTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val modelId = "words-ru"
    private val wordList get() = File(ModelStorage.getModelDir(app, modelId), "cyime-words-ru-v1.txt")

    @Before fun setup() {
        File(app.filesDir, "rime/xime.custom.yaml").apply {
            parentFile!!.mkdirs()
            writeText("xime_index:\n  base_urls: []\n")
        }
        KeyboardThemes.initFromConfig(app)
    }

    @After fun cleanUp() {
        ModelStorage.getModelDir(app, modelId).deleteRecursively()
    }

    private fun installWordList() {
        val source = listOf(File("tools/wordlists/${wordList.name}"), File("../tools/wordlists/${wordList.name}"))
            .first { it.isFile }
        wordList.parentFile!!.mkdirs()
        source.copyTo(wordList, overwrite = true)
    }

    private fun openModelManagement() {
        rule.setContent { XimeTheme { SettingsScreen(initialRoute = "model_local") } }
        rule.waitUntil(10_000) { rule.onAllNodesWithTag("model-local-list").fetchSemanticsNodes().isNotEmpty() }
        // 等扫盘加载完（旧模型组据此出现），再滚动定位。
        rule.waitUntil(10_000) {
            rule.onAllNodesWithText("语音模型").fetchSemanticsNodes().isNotEmpty() &&
                rule.onAllNodesWithText("正在检查已下载的模型…").fetchSemanticsNodes().isEmpty()
        }
    }

    /** 旧模型组在列表底部，LazyColumn 没滚到不组合，先滚到删除按钮。 */
    private fun scrollToLegacyDelete() {
        rule.onNodeWithTag("model-local-list").performScrollToNode(hasTestTag("model-legacy-delete:$modelId"))
    }

    @Test fun installedLegacyModelCanBeDeletedFromModelManagement() {
        installWordList()
        openModelManagement()
        scrollToLegacyDelete()
        rule.onNodeWithTag("model-legacy-delete:$modelId").performClick()
        rule.onNodeWithText("删除旧模型").assertIsDisplayed()
        rule.onNodeWithTag("model-legacy-delete-confirm").performClick()
        rule.waitUntil(10_000) { rule.onAllNodesWithTag("model-legacy-row:$modelId").fetchSemanticsNodes().isEmpty() }
        assertFalse(wordList.exists())
    }

    @Test fun cancelKeepsTheModel() {
        installWordList()
        openModelManagement()
        scrollToLegacyDelete()
        rule.onNodeWithTag("model-legacy-delete:$modelId").performClick()
        rule.onNodeWithText("取消").performClick()
        rule.onNodeWithText("删除旧模型").assertDoesNotExist()
        assertTrue(wordList.isFile)
        rule.onNodeWithTag("model-legacy-delete:$modelId").assertExists()
    }

    @Test fun notInstalledShowsNoLegacyRow() {
        openModelManagement()
        // 语音模型组出来了，说明页面已加载完；没装的旧模型不出现、更没有删除按钮。
        rule.waitUntil(10_000) { rule.onAllNodesWithText("语音模型").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("model-legacy-row:$modelId").assertDoesNotExist()
        rule.onNodeWithTag("model-legacy-delete:$modelId").assertDoesNotExist()
    }

    @Test fun reDownloadNoteNeverShowsNowThatOnlyChineseAndEnglishRemain() {
        // 只留中文、英文（第二十七版）：旧存值里写了俄语也读不回来，删词表不再提示会重新下载。
        SettingsPreferences.getPrefsPublic(app).edit()
            .putStringSet(com.kingzcheung.xime.settings.LanguagePreferences.KEY, setOf("zh", "en", "ru")).commit()
        try {
            assertNull(modelDeleteNote(app, modelId))
            assertNull(modelDeleteNote(app, "not-a-word-list"))
        } finally {
            SettingsPreferences.getPrefsPublic(app).edit()
                .remove(com.kingzcheung.xime.settings.LanguagePreferences.KEY).commit()
        }
    }
}
