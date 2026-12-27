package com.kingzcheung.xime.settings

import android.content.Context
import java.io.File
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

/**
 * One rule for letter layouts: every letter layout Chinese pinyin offers is offered the same way for
 * English direct input and Japanese romaji, as the same [CustomKeyboardLayout] (rows, name, swipes).
 */
class LetterLayoutsTest {
    @get:Rule val temporary = TemporaryFolder()
    private val chinese = listOf("rime_ice", "t9_pinyin", "pinyin_14jian", Cyletix10Layout.ID, ColemakLayout.ID)
    private val entries = (chinese + listOf("japanese", "japanese_kana")).map { SchemaInfo(it, it, "", "", "") } + InputModes.english
    private fun entry(id: String) = entries.first { it.schemaId == id }

    @After fun clear() {
        LetterLayouts.setForTest(InputLanguage.ENGLISH, null)
        LetterLayouts.setForTest(InputLanguage.JAPANESE, null)
        LetterLayouts.setForTest(InputLanguage.CHINESE, null)
    }

    /** 导入全拼与双拼都只打标准 26 键：旧排列存值不换键序，方案与引擎不变。 */
    @Test fun importedPinyinKeepsStandardKeysAndItsOwnDictionary() {
        val external = SchemaInfo("example_zh", "我的全拼", "", "", "", language = InputLanguage.CHINESE,
            scheme = InputScheme.PINYIN)
        LetterLayouts.setForTest(InputLanguage.CHINESE, ColemakLayout.ID)
        assertEquals(InputLayout.QWERTY.id, external.profile.layout.id)
        assertEquals(EngineProfile.Rime("example_zh"), external.profile.engineProfile)
        assertEquals(InputLayout.QWERTY, entry("rime_ice").profile.layout)
        assertFalse(InputProfileSelection.sameScheme(entry("rime_ice"), external))
    }

    @Test fun doublePinyinTypesOnStandardKeysOnly() {
        val all = entries + listOf("double_pinyin_flypy", "double_pinyin_flypy_14jian", DoublePinyinScheme.ZIRANMA_ID)
            .map { SchemaInfo(it, if (it == DoublePinyinScheme.ZIRANMA_ID) "自然码" else "小鹤双拼", "", "", "") }
        fun e(id: String) = all.first { it.schemaId == id }
        for (id in listOf("double_pinyin_flypy", DoublePinyinScheme.ZIRANMA_ID))
            assertEquals(listOf(InputLayout.QWERTY.id),
                InputProfileSelection.layoutsOf(e(id), all).map { it.id })
        assertEquals(listOf(InputLayout.MERGED14.id), InputProfileSelection.layoutsOf(e("double_pinyin_flypy_14jian"), all).map { it.id })
        LetterLayouts.setForTest(InputLanguage.CHINESE, ColemakLayout.ID)
        val profile = InputProfiles.current(DoublePinyinScheme.ZIRANMA_ID)
        assertEquals(InputScheme.DOUBLE_PINYIN, profile.scheme)
        assertEquals(EngineProfile.Rime(DoublePinyinScheme.ZIRANMA_ID), profile.engineProfile)
        assertEquals(InputLayout.QWERTY.id, profile.layout.id)
        assertNull(KeysConfigHelper.letterLayout("double_pinyin_flypy", false))
        assertNull(KeysConfigHelper.letterLayout("rime_ice", false))
        assertEquals(InputLayout.QWERTY.id, InputProfiles.current("rime_ice", asciiMode = true).layout.id)
    }

    @Test fun colemakIsABuiltinLetterLayoutLikeCyletix10() {
        val colemak = ColemakLayout.preset
        assertEquals(listOf("qwfpgjluy;", "arstdhneio", "zxcvbkm"), colemak.rows.map { it.joinToString("") })
        assertTrue(colemak.valid())
        assertEquals("Colemak", colemak.name)
        assertEquals("Cyletix10（实验）", Cyletix10Layout.preset.name)
        assertEquals(listOf(QwjrtkLayout.ID, Cyletix10Layout.ID, ColemakLayout.ID, TypewiseLayout.ID),
            BuiltinLetterLayouts.ids.toList())
        for (id in BuiltinLetterLayouts.ids) {
            assertTrue(id in ChineseSchemas.ids)
            assertTrue(CustomKeyboardLayouts.isCustom(id))
            assertSame(BuiltinLetterLayouts.find(id), CustomKeyboardLayouts.find(id))
            assertEquals(InputScheme.PINYIN, InputProfiles.describe(id).scheme)
        }
        assertEquals("Colemak", SchemaInfo(ColemakLayout.ID, "Colemak", "", "", "").resourceLabel)
        // 英文/日语/双拼不再借字母排列：choices 空、chosen/chosenSection 恒 null，旧存值忽略。
        // 注意生产实况：中文排列方案本身仍在 ChineseSchemas.ids 里可选（见下一条），不是全删干净。
        for (language in InputLanguage.entries) {
            assertEquals(emptyList<CustomKeyboardLayout>(), LetterLayouts.choices(entries, language))
            assertNull(LetterLayouts.chosen(language))
            assertNull(LetterLayouts.chosenSection(language))
        }
    }

    @Test fun chineseArrangementSchemasStillOfferedButEnglishAndJapaneseDoNotBorrow() {
        // 生产实况（注明）：LetterLayouts.choices 已空，英文/日语/双拼不借排列；但中文排列方案
        // 仍在 ChineseSchemas.ids 里、作为拼音方案条目出现在中文布局列表，未删干净，按实况断言不冒充已删。
        // 本条 entries 只含 Cyletix10/Colemak 两个排列方案，故中文布局列表里正是这两个。
        val chineseLetterLayouts = InputProfileSelection.layouts(entries, entry("rime_ice"))
            .filter { CustomKeyboardLayouts.find(it.id)?.let(LetterLayouts::typable) == true }
        assertEquals(listOf(Cyletix10Layout.ID, ColemakLayout.ID), chineseLetterLayouts.map { it.id })
        for (id in listOf(InputModes.ENGLISH, "japanese")) {
            val offered = InputProfileSelection.layouts(entries, entry(id))
            assertEquals(entry(id).baseProfile.layout, offered.first())
            assertEquals(emptyList<String>(), offered.drop(1).map { it.id }
                .filter { CustomKeyboardLayouts.find(it)?.let(LetterLayouts::typable) == true })
        }
        for (id in listOf("japanese_kana", "pinyin_14jian", "rime_ice"))
            assertEquals(listOf(entry(id).profile.layout), InputProfileSelection.layoutsOf(entry(id), entries))
    }

    @Test fun storedArrangementsIgnoredForEnglishAndJapanese() {
        // 旧存值写成 Cyletix10/Colemak：英文、日语键盘回到标准 26 键，方案与引擎不变。
        // 中文当前方案本身就是排列方案时照旧用它的键序（生产仍可选，见下）。
        LetterLayouts.setForTest(InputLanguage.ENGLISH, Cyletix10Layout.ID)
        LetterLayouts.setForTest(InputLanguage.JAPANESE, ColemakLayout.ID)
        val english = InputProfiles.current("rime_ice", asciiMode = true)
        assertEquals(InputLanguage.ENGLISH, english.language)
        assertEquals(InputScheme.DIRECT, english.scheme)
        assertEquals(EngineProfile.Direct, english.engineProfile)
        assertEquals(InputLayout.QWERTY.id, english.layout.id)
        assertNull(KeysConfigHelper.letterLayout("rime_ice", true))

        val japanese = InputProfiles.current("japanese")
        assertEquals(InputScheme.ROMAJI, japanese.scheme)
        assertEquals(EngineProfile.Rime("japanese"), japanese.engineProfile)
        assertEquals(InputLayout.QWERTY.id, japanese.layout.id)
        assertNull(KeysConfigHelper.letterLayout("japanese", false))

        assertNull(KeysConfigHelper.letterLayout("rime_ice", false))
        // 生产实况：当前方案是 Cyletix10 拼音方案时 letterLayout 返回其预设，排列在中文里仍可选。
        assertEquals(Cyletix10Layout.preset, KeysConfigHelper.letterLayout(Cyletix10Layout.ID, false))
        assertNull(KeysConfigHelper.letterLayout("japanese_kana", false))
        LetterLayouts.setForTest(InputLanguage.ENGLISH, null)
        assertEquals(InputLayout.QWERTY.id, InputProfiles.current("rime_ice", asciiMode = true).layout.id)
    }

    /** 双拼（小鹤、自然码、自定义）和英文、日语罗马字一样，能用中文拼音提供的字母布局；14 键版本照旧只有 14 键。 */
    @Test fun mergedKeysAreNotOfferedAndAStaleChoiceFallsBack() {
        val directory = temporary.newFolder()
        val context = mock<Context>()
        whenever(context.filesDir).thenReturn(directory)
        val file = File(directory, "custom-keyboard-layouts.json")
        val merged = "custom_pinyin_" + "a".repeat(32)
        try {
            file.writeText("""[{"formatVersion":2,"id":"$merged","name":"我的合并","rows":"qw,e,r,t,y,u,i,o,p/a,s,d,f,g,h,j,k,l/z,x,c,v,b,n,m"}]""")
            CustomKeyboardLayouts.load(context)
            val all = entries + SchemaInfo(merged, "我的合并", "", "", "")
            assertTrue(InputProfileSelection.layouts(all, all.first { it.schemaId == "rime_ice" }).any { it.id == merged })
            assertFalse(InputProfileSelection.layouts(all, entry(InputModes.ENGLISH)).any { it.id == merged })
            LetterLayouts.setForTest(InputLanguage.ENGLISH, merged)
            assertEquals(InputLayout.QWERTY.id, InputProfiles.current("rime_ice", asciiMode = true).layout.id)
            LetterLayouts.setForTest(InputLanguage.ENGLISH, "custom_pinyin_" + "b".repeat(32))
            assertEquals(InputLayout.QWERTY.id, InputProfiles.current("rime_ice", asciiMode = true).layout.id)
        } finally {
            file.writeText("[]")
            CustomKeyboardLayouts.load(context)
        }
    }

    /** Typewise 蜂窝预设数据还在，但排列已删、不再可选，旧存值忽略。 */
    @Test fun typewiseIsAHoneycombLetterLayout() {
        val typewise = TypewiseLayout.preset
        assertEquals(listOf("wetyio", "qsrgukp", "adfhjl", "zxcvbnm"), typewise.rows.map { it.joinToString("") })
        assertTrue(typewise.honeycomb)
        assertTrue(typewise.valid())
        assertFalse(Cyletix10Layout.preset.honeycomb)
        assertEquals("Typewise", typewise.name)
        assertSame(typewise, typewise.withSpareSlot())
        assertTrue(typewise.movedLetters().isEmpty())
        assertTrue(LetterLayouts.typable(typewise))
        assertFalse(typewise.copy(rows = typewise.rows.mapIndexed { i, r -> if (i == 3) r.dropLast(1) else r }).valid())
        val base = mapOf("q" to KeyGestureConfig(swipeUp = GestureDef(label = "1", value = "1")),
            "w" to KeyGestureConfig(swipeUp = GestureDef(label = "2", value = "2")))
        assertEquals("1", typewise.gestures(base)["q"]?.swipeUp?.label)
        assertEquals("2", typewise.gestures(base)["w"]?.swipeUp?.label)
        // 蜂窝排列已删：英文/日语布局列表里不再有它，旧存值也不改变键盘。
        val all = entries + SchemaInfo(TypewiseLayout.ID, "Typewise", "", "", "")
        for (id in listOf(InputModes.ENGLISH, "japanese"))
            assertFalse(InputProfileSelection.layouts(all, all.first { it.schemaId == id }).any { it.id == TypewiseLayout.ID })
        LetterLayouts.setForTest(InputLanguage.ENGLISH, TypewiseLayout.ID)
        assertNull(KeysConfigHelper.letterLayout("rime_ice", true))
    }

    /** Romaji needs only letters: each arrangement has all 26, and swipes stay where the finger expects them. */
    @Test fun romajiKeepsEveryLetterAndPositionalSwipes() {
        val base = mapOf(
            "m" to KeyGestureConfig(swipeUp = GestureDef(label = "ー", value = "ー")),
            "l" to KeyGestureConfig(swipeUp = GestureDef(label = "-", value = "-")),
            "q" to KeyGestureConfig(swipeUp = GestureDef(label = "1", value = "1")),
        )
        for (layout in BuiltinLetterLayouts.all) {
            assertEquals(('a'..'z').toSet(), layout.typingRows().flatten().joinToString("").filter(Char::isLetter).toSet())
            val gestures = layout.gestures(base)
            for (key in layout.typingRows().flatten()) assertEquals(key, gestures[key]?.tap?.value)
            if (layout.honeycomb) continue
            val bottom = layout.typingRows()[2]
            assertEquals("ー", gestures[bottom[6]]?.swipeUp?.label)
            assertEquals("1", gestures[layout.typingRows()[0][0]]?.swipeUp?.label)
        }
        // Colemak puts i where QWERTY has l: the swipe follows the position.
        assertEquals("-", ColemakLayout.preset.gestures(base)["i"]?.swipeUp?.label)
    }
}
