package com.kingzcheung.xime.ui.settings

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.kingzcheung.xime.settings.InputLanguage
import com.kingzcheung.xime.settings.LanguagePreferences
import com.kingzcheung.xime.settings.SettingsPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** 第二十七版：日语已删，语言只剩中文、英文；旧存值里的日语读时丢弃，搜索也搜不到日语专用的设置项。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class JapaneseSettingsVisibilityTest {
    private val ctx get() = ApplicationProvider.getApplicationContext<Context>()

    @Test fun japaneseIsNeverOnAndOnlyChineseAndEnglishRemain() {
        assertEquals(listOf(InputLanguage.CHINESE, InputLanguage.ENGLISH), InputLanguage.supported)
        // 旧存值里开着日语：读出来只剩中英，日语不算开着。
        SettingsPreferences.getPrefsPublic(ctx).edit()
            .putStringSet(LanguagePreferences.KEY, setOf("zh", InputLanguage.JAPANESE.id)).commit()
        assertFalse(LanguagePreferences.japaneseOn(ctx))
        assertEquals(setOf(InputLanguage.CHINESE, InputLanguage.ENGLISH), LanguagePreferences.enabled(ctx))
        // 再想把日语打开也开不了（已删语言的 save 直接忽略）。
        LanguagePreferences.save(ctx, InputLanguage.JAPANESE, enabled = true)
        assertFalse(LanguagePreferences.japaneseOn(ctx))
        assertEquals(setOf(InputLanguage.CHINESE, InputLanguage.ENGLISH), LanguagePreferences.enabled(ctx))
        // 旧存值里的西班牙语同样丢弃，英文照常在。
        SettingsPreferences.getPrefsPublic(ctx).edit().putStringSet(LanguagePreferences.KEY, setOf("zh", "es")).commit()
        assertFalse(LanguagePreferences.japaneseOn(ctx))
        assertEquals(setOf(InputLanguage.CHINESE, InputLanguage.ENGLISH), LanguagePreferences.enabled(ctx))
    }

    @Test fun nineKeyPageSummaryDropsKanaHintsWithoutJapanese() {
        // 日语永远开不了，九键页摘要实际用的就是不带假名提示的这一版。
        assertFalse(LanguagePreferences.japaneseOn(ctx))
        assertEquals("中英混输、拂动选字母、双字母键", LayoutInputCategory.Nine.description(japanese = false))
        assertFalse(LayoutInputCategory.Nine.description(japanese = false).contains("假名"))
        assertEquals(LayoutInputCategory.Qwerty.description, LayoutInputCategory.Qwerty.description(japanese = false))
    }

    @Test fun searchFindsNoJapaneseItemsAndChineseEnglishRemain() {
        for (q in listOf("日语", "假名", "长音", "长音键", "假名 方向", "拂动 圆盘")) {
            assertTrue(q, searchSettings(q).isEmpty())
        }
        for (title in listOf("长音键", "假名方向提示", "拂动时显示方向圆盘")) {
            assertFalse(title, SettingsSearchIndex.any { it.title == title })
        }
        // 中文、英文相关的条目照常搜得到。
        assertTrue(searchSettings("中文").any { it.title == "中文输入" })
        assertTrue(searchSettings("英文").any { it.title == "英文输入" })
        assertTrue(searchSettings("语言与方案").any { it.title == "语言与方案" })
    }
}
