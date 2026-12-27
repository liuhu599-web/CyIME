package com.kingzcheung.xime.ui.render

import android.app.Application
import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kingzcheung.xime.service.AuxCodeController
import com.kingzcheung.xime.service.CustomMergedSwipe
import com.kingzcheung.xime.service.InputUIState
import com.kingzcheung.xime.settings.*
import com.kingzcheung.xime.ui.keyboard.AppFonts
import com.kingzcheung.xime.ui.keyboard.CandidateBar
import com.kingzcheung.xime.ui.keyboard.CandidateBarCallbacks
import com.kingzcheung.xime.ui.keyboard.CandidateBarState
import com.kingzcheung.xime.ui.keyboard.CandidateBarVisuals
import com.kingzcheung.xime.ui.settings.AuxCodeSettingsContent
import com.kingzcheung.xime.ui.settings.InputProfileSelectors
import com.kingzcheung.xime.ui.theme.KeyboardThemes
import com.kingzcheung.xime.ui.theme.XimeTheme
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w390dp-h800dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ImportedLayoutAndAuxTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @After fun clear() {
        InputProfiles.updateInstalled(emptyList())
        LetterLayouts.setForTest(InputLanguage.CHINESE, null)
        KeysConfigHelper.clearSchemaBindingsForTest()
    }

    @Test fun directAuxStaysOffWhateverWasStored() {
        // 双拼直接辅助已强制关：旧存值开着、选过形码表，页面仍显示关闭且锁住，点不开。
        val app = rule.activity.application
        val prefs = SettingsPreferences.getPrefsPublic(app)
        prefs.edit().putString(SpellingPatches.AUX_CODE_KEY, "flypy")
            .putBoolean(AuxCodeController.AUTO_KEY, true).commit()
        KeysConfigHelper.loadConfig(app)
        KeyboardThemes.initFromConfig(app)
        AppFonts.initialize(app)
        assertFalse(AuxCodeController.directEnabled(prefs))
        rule.setContent { XimeTheme(darkTheme = false) { AuxCodeSettingsContent {} } }
        rule.onNodeWithText("关闭 · 不做无引导直接拆码").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("双拼直接辅助").performScrollTo().performClick()
        rule.onNodeWithText("关闭 · 不做无引导直接拆码").assertIsDisplayed()
        assertFalse(AuxCodeController.directEnabled(prefs))
        assertEquals("flypy", prefs.getString(SpellingPatches.AUX_CODE_KEY, null))
    }

    @Test @Config(qualifiers = "w1024dp-h640dp-mdpi")
    fun tabletExpandedStrokeRowAlignsFiveKeysAndShowsStrokesInPinyinBar() {
        val app = rule.activity.application
        KeysConfigHelper.loadConfig(app)
        KeyboardThemes.initFromConfig(app)
        AppFonts.initialize(app)
        var strokes by mutableStateOf("hs")
        val barState = CandidateBarState.ChineseCandidates(
            inputText = "wang",
            preeditText = "wang",
            candidates = listOf("王", "往", "忘", "网", "望"),
            comments = listOf("", "", "", "", ""),
            hasMore = true,
        )
        val pageState = com.kingzcheung.xime.ui.keyboard.CandidatePageState(
            candidates = listOf("王", "往", "忘", "网", "望").mapIndexed { idx, t ->
                com.kingzcheung.xime.ui.keyboard.CandidateEntry(t, globalIndex = idx)
            },
            backgroundColor = androidx.compose.ui.graphics.Color(0xFF1E1E1E),
            keyBackgroundColor = androidx.compose.ui.graphics.Color(0xFF2D2D2D),
            textColor = androidx.compose.ui.graphics.Color(0xFFEAEAEA),
            enterKeyText = "回车",
            matchT9Geometry = true,
            strokeCode = strokes,
            onStroke = { strokes += it },
            onClearStrokes = { strokes = "" },
        )
        rule.setContent {
            XimeTheme(darkTheme = true) {
                Surface(Modifier.fillMaxSize()) {
                    Column(Modifier.fillMaxSize()) {
                        CandidateBar(
                            state = barState,
                            candidatePageExpanded = true,
                            strokePreedit = com.kingzcheung.xime.ui.keyboard.candidateStrokeLabel(strokes),
                            visuals = CandidateBarVisuals(
                                backgroundColor = androidx.compose.ui.graphics.Color(0xFF1E1E1E),
                                textColor = androidx.compose.ui.graphics.Color(0xFFEAEAEA),
                                dividerColor = androidx.compose.ui.graphics.Color(0xFF3A3A3A),
                                isDarkTheme = true,
                            ),
                            callbacks = CandidateBarCallbacks(
                                onCandidateSelect = {},
                                onCancelInput = {},
                                onShowMoreCandidates = {},
                            ),
                        )
                        com.kingzcheung.xime.ui.keyboard.CandidatePage(
                            state = pageState,
                            callbacks = com.kingzcheung.xime.ui.keyboard.CandidatePageCallbacks(
                                onCandidateSelect = {},
                                onCollapse = {},
                                onToggleSingleCharFilter = {},
                            ),
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                        )
                    }
                }
            }
        }
        rule.waitForIdle()
        // 旧版右下角挤着的「笔画筛选 / 一丨 ✕」格已移除，已输笔画直接显示在顶部拼音栏。
        rule.onNodeWithTag("stroke-filter-code").assertDoesNotExist()
        rule.onNodeWithText("wang 一丨").assertIsDisplayed()
        val filterBounds = rule.onNodeWithTag("expanded-filter-key").fetchSemanticsNode().boundsInRoot
        val enterBounds = rule.onNodeWithTag("expanded-enter-key").fetchSemanticsNode().boundsInRoot
        val firstStrokeBounds = rule.onNodeWithTag("stroke-filter:h").fetchSemanticsNode().boundsInRoot
        val lastStrokeBounds = rule.onNodeWithTag("stroke-filter:z").fetchSemanticsNode().boundsInRoot
        assertEquals(filterBounds.top, firstStrokeBounds.top, 1.5f)
        assertEquals(filterBounds.bottom, firstStrokeBounds.bottom, 1.5f)
        assertEquals(enterBounds.top, lastStrokeBounds.top, 1.5f)
        assertEquals(enterBounds.bottom, lastStrokeBounds.bottom, 1.5f)
        assertEquals(firstStrokeBounds.width, lastStrokeBounds.width, 1.5f)
        shot("tablet-expanded-stroke-aligned")
    }

    @Test fun candidateBarAuxButtonMatchesEdgeStyleAndActiveState() {
        val app = rule.activity.application
        KeysConfigHelper.loadConfig(app)
        KeyboardThemes.initFromConfig(app)
        AppFonts.initialize(app)
        var open by mutableStateOf(false)
        val state = CandidateBarState.ChineseCandidates(
            inputText = "dv",
            candidates = listOf("对", "队", "堆", "兑", "怼"),
            comments = listOf("", "", "", "", ""),
            hasMore = true,
        )
        rule.setContent {
            XimeTheme(darkTheme = true) {
                Surface(Modifier.fillMaxSize()) {
                    Column {
                        CandidateBar(
                            state = state,
                            auxCodeShown = true,
                            auxCodeOpen = open,
                            onAuxCode = { open = !open },
                            visuals = CandidateBarVisuals(
                                backgroundColor = androidx.compose.ui.graphics.Color(0xFF1E1E1E),
                                textColor = androidx.compose.ui.graphics.Color(0xFFEAEAEA),
                                dividerColor = androidx.compose.ui.graphics.Color(0xFF3A3A3A),
                                isDarkTheme = true,
                            ),
                            callbacks = CandidateBarCallbacks(
                                onCandidateSelect = {},
                                onCancelInput = {},
                                onShowMoreCandidates = {},
                            ),
                        )
                    }
                }
            }
        }
        rule.onNodeWithTag("candidate-aux-code").assertIsDisplayed()
        shot("aux-bar-closed")
        rule.onNodeWithTag("candidate-aux-code").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("candidate-aux-code-open").assertIsDisplayed()
        shot("aux-bar-open")
    }

    @Test fun importedSchemeGetsNoGeneratedLayoutVariant() {
        // 自建布局/导入方案布局变体已删：同名导入方案只发现原方案，不再生成合并键变体，
        // 键盘回到标准 26 键。
        val app = rule.activity.application
        val id = "custom_pinyin_" + "3".repeat(32)
        File(app.filesDir, "custom-keyboard-layouts.json").writeText("""[
            {"formatVersion":3,"id":"$id","name":"首道19","rows":"qw,er,ty,ui,o,p/as,d,f,gh,jk,l/z,x,c,v,b,n,m"}
        ]""")
        KeysConfigHelper.loadConfig(app)
        KeyboardThemes.initFromConfig(app)
        AppFonts.initialize(app)
        val dir = SchemaManager.getRimeDir(app).apply { mkdirs() }
        val source = File(dir, "wanxiang_pro.schema.yaml")
        source.writeText("""
            schema:
              schema_id: wanxiang_pro
              name: 万象拼音PRO
            engine:
              translators: [script_translator]
            translator:
              dictionary: wanxiang_pro
            speller:
              alphabet: abcdefghijklmnopqrstuvwxyz
        """.trimIndent())
        DoublePinyinSchemes.install(app, dir)
        val discovered = SchemaManager.discoverSchemas(app)
        val original = discovered.single { it.schemaId == "wanxiang_pro" }
        assertFalse(discovered.any { it.generatedLayout })
        assertEquals(InputLayout.QWERTY.id, original.toSchemaInfo().profile.layout.id)
        assertNull(KeysConfigHelper.letterLayout(original.schemaId, false))
    }

    private fun shot(name: String) {
        val dir = System.getenv("CYIME_RENDER_OUT") ?: return
        val view = rule.activity.window.decorView
        val image = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        rule.runOnIdle { view.draw(android.graphics.Canvas(image)) }
        File(dir, "$name.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
