package com.kingzcheung.xime.ui.render

import android.app.Application
import android.content.res.Configuration
import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kingzcheung.xime.settings.ColemakLayout
import com.kingzcheung.xime.settings.Cyletix10Layout
import com.kingzcheung.xime.settings.EngineProfile
import com.kingzcheung.xime.settings.FrostedGlassConfig
import com.kingzcheung.xime.settings.InputLanguage
import com.kingzcheung.xime.settings.InputLayout
import com.kingzcheung.xime.settings.InputModes
import com.kingzcheung.xime.settings.InputProfileSelection
import com.kingzcheung.xime.settings.KeysConfigHelper
import com.kingzcheung.xime.settings.LetterLayouts
import com.kingzcheung.xime.settings.QwertySwipeSymbols
import com.kingzcheung.xime.settings.SchemaInfo
import com.kingzcheung.xime.settings.TypewiseLayout
import com.kingzcheung.xime.ui.keyboard.KeyboardCallbacks
import com.kingzcheung.xime.ui.keyboard.KeyboardInputPreferences
import com.kingzcheung.xime.ui.keyboard.KeyboardLayout
import com.kingzcheung.xime.ui.keyboard.LocalKeyboardExplicitWidth
import com.kingzcheung.xime.ui.keyboard.LocalKeyboardInputPreferences
import com.kingzcheung.xime.ui.menubar.SchemaListView
import com.kingzcheung.xime.ui.theme.KeyboardThemes
import com.kingzcheung.xime.ui.theme.LocalKeyboardPalette
import com.kingzcheung.xime.ui.theme.keyboardBackground
import com.kingzcheung.xime.ui.theme.resolveKeyboardPalette
import com.kingzcheung.xime.viewmodel.KeyboardUiState
import com.kingzcheung.xime.viewmodel.KeyboardViewModel
import org.junit.Assume.assumeTrue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Cyletix10 / Colemak / Typewise typed in Chinese, English and Japanese romaji: 4 themes × glass, phone and tablet,
 * plus the layout picker for English and Japanese. Only renders when CYIME_RENDER_OUT is set.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w1000dp-h900dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LetterLayoutRenderTest {
    @get:Rule val rule = createAndroidComposeRule<androidx.activity.ComponentActivity>()

    @Test fun englishWordsKeepStandardKeysDespiteSavedArrangement() {
        // 字母排列已删：自建 26 键文件还在，英文单词也只列标准 qwerty，键盘照标准行排。
        val app = ApplicationProvider.getApplicationContext<Application>()
        val id = "custom_pinyin_" + "b".repeat(32)
        val merged = "custom_pinyin_" + "c".repeat(32)
        File(app.filesDir, "custom-keyboard-layouts.json").writeText("""[
            {"formatVersion":3,"id":"$id","name":"我的26键","rows":"w,q,e,r,t,y,u,i,o,p/a,s,d,f,g,h,j,k,l/z,x,c,v,b,n,m"},
            {"formatVersion":3,"id":"$merged","name":"合并","rows":"qw,e,r,t,y,u,i,o,p/a,s,d,f,g,h,j,k,l/z,x,c,v,b,n,m"}
        ]""")
        KeysConfigHelper.loadConfig(app)
        KeyboardThemes.reload(app)
        com.kingzcheung.xime.ui.keyboard.AppFonts.initialize(app)
        val words = SchemaInfo(InputModes.ENGLISH_WORDS, "英文单词", "", "", "")
        val english = listOf(InputModes.english, words)
        val layouts = InputProfileSelection.languageLayouts(english, words)
        assertEquals(listOf(words.baseProfile.layout.id), layouts.map { it.id })
        val vm = KeyboardViewModel(app)
        vm.resetKeyboard(false, words.schemaId)
        rule.setContent {
            val palette = resolveKeyboardPalette("soft_blue", false)
            CompositionLocalProvider(LocalKeyboardExplicitWidth provides true, LocalKeyboardPalette provides palette,
                LocalKeyboardInputPreferences provides KeyboardInputPreferences()) {
                MaterialTheme {
                    Box(Modifier.requiredSize(380.dp, 280.dp).testTag("layout-body").background(palette.background)) {
                        KeyboardLayout({}, vm, KeyboardCallbacks(onKeyPress = { _, _ -> }, onCandidateSelect = {}),
                            KeyboardUiState(currentSchemaId = words.schemaId, isAsciiMode = false), false,
                            Modifier.requiredSize(380.dp, 280.dp))
                    }
                }
            }
        }
        rule.waitForIdle()
        assertEquals(EngineProfile.Rime(words.schemaId), words.profile.engineProfile)
        assertEquals(InputLayout.QWERTY.id, words.profile.layout.id)
        assertEquals("qwertyuiop", KeysConfigHelper.getKeyRows(false).first().joinToString(""))
        fun x(key: String) = rule.onNodeWithTag("qwerty-key:$key", true).fetchSemanticsNode().boundsInRoot.left
        assertTrue(x("q") < x("w"))
        shot("keyboard-english-words")
    }

    private fun shot(name: String) {
        val out = System.getenv("CYIME_RENDER_OUT")?.takeIf { it.isNotBlank() } ?: return
        File(out).mkdirs()
        val body = rule.onNodeWithTag("layout-body", true).fetchSemanticsNode().boundsInRoot
        val root = rule.activity.window.decorView
        val full = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        rule.runOnIdle { root.draw(android.graphics.Canvas(full)) }
        val crop = Bitmap.createBitmap(full, body.left.toInt().coerceAtLeast(0), body.top.toInt().coerceAtLeast(0),
            body.width.toInt().coerceAtMost(full.width), body.height.toInt().coerceAtMost(full.height))
        File(out, "$name.png").outputStream().use { crop.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
