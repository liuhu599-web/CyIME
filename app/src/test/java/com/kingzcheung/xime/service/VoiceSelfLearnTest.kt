package com.kingzcheung.xime.service

import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceSelfLearnTest {
    // 第三十版四字门槛：热词至少四字、必须先删过字、60 秒窗内。
    @Test fun correctionWithinWindowLearned() =
        assertTrue(VoiceSelfLearn.shouldLearn("天坦读屏", "我想用天坛毒品", 1000, 2000, deletedAfterVoice = true))
    @Test fun typingAfterVoiceWithoutDeletionNotLearned() =
        // 第十六版：语音后随手打的词不学，防热词污染。
        assertFalse(VoiceSelfLearn.shouldLearn("天坦读屏", "我想用天坛毒品", 1000, 2000))
    @Test fun expiredWindowNotLearned() =
        assertFalse(VoiceSelfLearn.shouldLearn("天坦读屏", "天坛毒品", 0,
            VoiceSelfLearn.WINDOW_MS + 1, deletedAfterVoice = true))
    @Test fun windowIsSixtySeconds() = assertEquals(60_000L, VoiceSelfLearn.WINDOW_MS)

    @Test fun threeCharThreshold() {
        // 三字对学、两字不学；热词三字入、两字不入（用户定三字以上就学习）。
        assertEquals("天坛毒" to "天坦读",
            VoiceSelfLearn.pairFor("天坛毒", "天坦读", "天坛毒"))
        assertNull(VoiceSelfLearn.pairFor("天坛", "天坦", "天坛"))
        assertTrue(VoiceSelfLearn.learnedEligible("天坦读"))
        assertFalse(VoiceSelfLearn.learnedEligible("天坦"))
        assertTrue(VoiceSelfLearn.shouldLearn("天坦读", "天坛毒", 1000, 2000, deletedAfterVoice = true))
        assertTrue(VoiceSelfLearn.safePair("推拉店" to "推拿店"))
        assertFalse(VoiceSelfLearn.safePair("推拉" to "推拿"))
        // 存量三字可应用导出，一二字仍隔离。
        assertEquals(listOf("推拉店" to "推拿店"),
            VoiceSelfLearn.safePairs(listOf("推拉店" to "推拿店", "问题" to "问天")))
        assertEquals(listOf("问天"), VoiceSelfLearn.isolatedWordsOf(listOf("问天", "天坦读")))
    }

    @Test fun expandRightFirstWithContext() {
        // 用户例子：「日志打给你」删「打」选「发」，优先向右扩张再向左补，
        // 学「日志打给你→日志发给你」，不是单字「打→发」全局替换。
        // 三字门槛：优先向右扩到三字即可，不再整段五字。
        assertEquals("打给你" to "发给你",
            VoiceSelfLearn.expandedPairFor("打", "发", "日志", "给你", "日志打给你"))
        assertEquals("日志打给" to "日志发给",
            VoiceSelfLearn.expandedPairFor("打", "发", "日志", "给", "日志打给你"))
        // 两字错词优先向右扩一字到三字。
        assertEquals("推拉店里" to "推拿店里",
            VoiceSelfLearn.expandedPairFor("推拉", "推拿", "我想去", "店里", "我想去推拉店里"))
    }

    @Test fun expandFailsWhenContextTooShortOrFunctionOnly() {
        // 扩不到三字不学；左右各一字能扩到三字就学。
        assertEquals("志打给" to "志发给",
            VoiceSelfLearn.expandedPairFor("打", "发", "志", "给", "志打给"))
        assertNull(VoiceSelfLearn.expandedPairFor("打", "发", "志", "", "志打"))
        assertNull(VoiceSelfLearn.expandedPairFor("打", "发", "", "", "打"))
        // 锚点全是功能字不拼碎片：「的打→的发」式不学。
        assertNull(VoiceSelfLearn.expandedPairFor("打", "发", "的", "了是", "的打了是"))
        // 上下文对不上语音原文不猜。
        assertNull(VoiceSelfLearn.expandedPairFor("打", "发", "日志", "给你", "今天吃饭"))
    }

    @Test fun directionIsDeletedToSelectedNeverReverse() {
        // 语音原文「问天」，删「天」选「题」改成「问题」：扩不到四字不学，
        // 绝不生成反向的「问题→问天」。
        val pair = VoiceSelfLearn.expandedPairFor("天", "题", "问", "", "问天")
        assertNull(pair)
        // 有足够上下文时方向仍是删掉的错段→选上的正段。
        assertEquals("请问天坛" to "请问题坛",
            VoiceSelfLearn.expandedPairFor("天", "题", "请问", "坛", "请问天坛"))
        // apply 方向：只把错词换成正词，不反着换。
        val corrections = VoiceSelfLearn.correctionsFor(listOf("日志打给你" to "日志发给你"))
        assertEquals("日志发给你", corrections.apply("日志打给你"))
        assertEquals("日志发给你", corrections.apply("日志发给你"))
    }

    @Test fun mutualInverseLatestWins() {
        // 先学 A→B 再学 B→A：只剩后者，且可导出；不再两条成对静默消失。
        val first = VoiceSelfLearn.mergePair(emptyList(), "天坛毒品" to "天坦读屏")
        val second = VoiceSelfLearn.mergePair(first, "天坦读屏" to "天坛毒品")
        assertEquals(listOf("天坦读屏" to "天坛毒品"), second)
        assertEquals(listOf("天坦读屏" to "天坛毒品"),
            VoiceSelfLearn.parseImportPairs(VoiceSelfLearn.exportText(emptyList(), second)))
        // 读取存量互逆对：留先出现的一条（文件里新的在前，即最新一次纠错）。
        assertEquals(listOf("天坦读屏" to "天坛毒品"),
            VoiceSelfLearn.safePairs(listOf("天坦读屏" to "天坛毒品", "天坛毒品" to "天坦读屏")))
        // 同错词新对顶掉旧对。
        assertEquals(listOf("天坛毒品" to "天坦读屏"),
            VoiceSelfLearn.mergePair(listOf("天坛毒品" to "天天读屏"), "天坛毒品" to "天坦读屏"))
    }

    @Test fun legacyShortPairsIsolated() {
        // 存量短对（问题→问天、的打→的发、里草啊→里长按）隔离：
        // 不应用、不导出、不导入；有效四字对照常。
        val legacy = listOf("问题" to "问天", "的打" to "的发", "里草啊" to "里长按",
            "日志打给你" to "日志发给你")
        assertEquals(listOf("里草啊" to "里长按", "日志打给你" to "日志发给你"),
            VoiceSelfLearn.safePairs(legacy))
        assertEquals(legacy.take(2), VoiceSelfLearn.isolatedPairsOf(legacy))
        val corrections = VoiceSelfLearn.correctionsFor(legacy)
        assertEquals("问题", corrections.apply("问题"))
        assertEquals("日志发给你", corrections.apply("日志打给你"))
        val exported = VoiceSelfLearn.exportText(listOf("问天", "天坦读屏"), legacy)
        assertEquals(listOf("里草啊" to "里长按", "日志打给你" to "日志发给你"),
            VoiceSelfLearn.parseImportPairs(exported))
        assertEquals(listOf("天坦读屏", "里长按", "日志发给你"), VoiceSelfLearn.parseImport(exported))
        assertEquals(emptyList<Pair<String, String>>(),
            VoiceSelfLearn.parseImportPairs("问题→问天\n的打→的发\n"))
        assertEquals(listOf("问天"), VoiceSelfLearn.isolatedWordsOf(listOf("问天", "天坦读屏")))
    }

    @Test fun hotwordUnderThreeCharsNotLearnedOrImported() {
        assertEquals(listOf("天坦读", "天坦读屏"),
            VoiceSelfLearn.parseImport("推拿\n天坦读\n天坦读屏\n拿\nabc\n"))
        // 对的正词不足三字整对不学；三字正词可学。
        assertFalse(VoiceSelfLearn.safePair("天坛毒品" to "天坦"))
        assertEquals("天坛毒品" to "天坦读",
            VoiceSelfLearn.pairFor("天坛毒品", "天坦读", "天坛毒品"))
    }

    @Test fun exportImportRoundTrip() {
        val text = VoiceSelfLearn.exportText(
            listOf("天坦读屏", "日志发给你", "天坦读屏"),
            listOf("天坛毒品" to "天坦读屏"))
        assertEquals(listOf("天坦读屏", "日志发给你"), VoiceSelfLearn.parseImport(text))
        assertEquals(listOf("天坛毒品" to "天坦读屏"), VoiceSelfLearn.parseImportPairs(text))
    }

    @Test fun bindingRequiresSameEditorAndCursor() {
        // 同框同位置放行；换框、光标跳走拦下；标识/位置不知道时不靠它拦。
        assertTrue(VoiceSelfLearn.bindingOk("pkg|1|1", "pkg|1|1", 10, 11))
        assertFalse(VoiceSelfLearn.bindingOk("pkg|1|1", "other|1|1", 10, 10))
        assertFalse(VoiceSelfLearn.bindingOk("pkg|1|1", "pkg|1|1", 10, 30))
        assertTrue(VoiceSelfLearn.bindingOk("", "pkg|1|1", -1, 30))
    }

    @Test fun deletionRoundExpiresAndInvalidates() {
        VoiceSelfLearn.invalidatePending()
        VoiceSelfLearn.recordVoiceCommit("日志打给你", nowMs = 1_000)
        VoiceSelfLearn.noteDeletion("打", "日志", "给你", "pkg|1|1", cursorBefore = 3, nowMs = 2_000)
        assertTrue(VoiceSelfLearn.hasPendingDeletion(nowMs = 3_000))
        // 删字后 60 秒没选词：待学习过期。
        assertFalse(VoiceSelfLearn.hasPendingDeletion(nowMs = 2_000 + VoiceSelfLearn.WINDOW_MS + 1))
        // 发送/光标跳走使待学习失效。
        VoiceSelfLearn.invalidatePending()
        assertFalse(VoiceSelfLearn.hasPendingDeletion(nowMs = 3_000))
        // 语音上屏 60 秒后才开始删字：不算纠错这句，不记待学习（举例打字不误学）。
        VoiceSelfLearn.noteDeletion("打", "日志", "给你", "pkg|1|1", cursorBefore = 3,
            nowMs = 1_000 + VoiceSelfLearn.WINDOW_MS + 1)
        assertFalse(VoiceSelfLearn.hasPendingDeletion(nowMs = 1_000 + VoiceSelfLearn.WINDOW_MS + 2))
        VoiceSelfLearn.invalidatePending()
    }

    @Test fun unequalLengthsCanPair() {
        // 第31版：删选不等长也能成对——两边四字以上直接成对（删 6 选 7、删 7 选 8），
        // 一边不足四字靠上下文扩张（删 3 选 4），锚点取得多超八个字时少取一点再试。
        assertEquals("天坛毒品真的" to "天坦读屏真的好",
            VoiceSelfLearn.pairFor("天坛毒品真的", "天坦读屏真的好", "天坛毒品真的好"))
        assertEquals("天坛毒品真的好" to "天坦读屏真的很好",
            VoiceSelfLearn.pairFor("天坛毒品真的好", "天坦读屏真的很好", "天坛毒品真的好"))
        // 三字门槛：删3选4、删3选7两边都够三字，直接成对不扩张。
        assertEquals("推拉店" to "推拿店里",
            VoiceSelfLearn.expandedPairFor("推拉店", "推拿店里", "我想去", "", "我想去推拉店"))
        assertEquals("天坛毒" to "天坦读屏真的好",
            VoiceSelfLearn.expandedPairFor("天坛毒", "天坦读屏真的好", "我想", "品啊", "我想天坛毒品啊"))
    }

    @Test fun learnCursorCaptureAndCompositionCorrection() {
        // 联想选词上屏前捕获的光标在删字处，绑定通过；上屏后前移 4 格的旧读法超容差。
        assertTrue(VoiceSelfLearn.bindingOk("pkg|1|1", "pkg|1|1", expectedCursor = 3, cursor = 3))
        assertFalse(VoiceSelfLearn.bindingOk("pkg|1|1", "pkg|1|1", expectedCursor = 3, cursor = 7))
        // 限长读 ExtractedText：绝对位置 = startOffset + selectionStart，读不到为 -1。
        assertEquals(103, VoiceSelfLearn.absoluteCursor(startOffset = 100, selectionStart = 3))
        assertEquals(-1, VoiceSelfLearn.absoluteCursor(startOffset = -1, selectionStart = 3))
        assertEquals(-1, VoiceSelfLearn.absoluteCursor(startOffset = 100, selectionStart = -1))
        // 输入串在输入框里：拼音组合串占光标前几格，减掉才是删字处；对不上返回 -1 不拦。
        assertEquals(3, VoiceSelfLearn.learnCursor(rawCursor = 11, compositionCaret = 8))
        assertEquals(3, VoiceSelfLearn.learnCursor(rawCursor = 3, compositionCaret = 0))
        assertEquals(-1, VoiceSelfLearn.learnCursor(rawCursor = 2, compositionCaret = 8))
        assertEquals(-1, VoiceSelfLearn.learnCursor(rawCursor = -1, compositionCaret = 0))
    }

    @Test fun fragmentGuardFiveExamples() {
        // 第三十二版五例（按删短段靠上下文扩张还原）：纠错对与热词分开判。
        // 1) 你的上下→里的上下：删「你」选「里」靠右上下文扩张，替换对在原句里对得上，学对；
        //    扩张出的「里的上下」是截断碎片，不作热词。
        val p1 = VoiceSelfLearn.expandedPairFor("你", "里", "", "的上下", "你的上下")
        assertEquals("你的上" to "里的上", p1)
        assertEquals(emptyList<String>(), VoiceSelfLearn.hotwordsFor("里", p1))
        // 2) 离职模型→模型模型：删「离职」选「模型」，右上下文正是「模型」，相邻重复、
        //    差异段与上下文对不齐，整轮不学对、不学热词。左上下文重复同样拦。
        assertNull(VoiceSelfLearn.expandedPairFor("离职", "模型", "", "模型", "离职模型"))
        assertNull(VoiceSelfLearn.expandedPairFor("离职", "模型", "模型", "", "模型离职"))
        assertEquals(emptyList<String>(), VoiceSelfLearn.hotwordsFor("模型", null))
        // 换一种切分拼出模型模型（删「离职模」选「模型模」+右「型」）同样不学。
        // 三字门槛：删3选3两边够三字直接成对，不再靠扩张判碎片。
        assertEquals("离职模" to "模型模",
            VoiceSelfLearn.expandedPairFor("离职模", "模型模", "", "型", "离职模型"))
        assertTrue(VoiceSelfLearn.isExactDouble("模型模型"))
        assertFalse(VoiceSelfLearn.isExactDouble("妈妈"))
        assertFalse(VoiceSelfLearn.isExactDouble("长按触发"))
        // 3) 上品分居→上品分句：删「居」选「句」靠左上下文扩张，学对；「上品分句」不作热词。
        val p3 = VoiceSelfLearn.expandedPairFor("居", "句", "上品分", "", "上品分居")
        assertEquals("上品分居" to "上品分句", p3)
        assertEquals(emptyList<String>(), VoiceSelfLearn.hotwordsFor("句", p3))
        // 4) 探输入法→坦输入法：删「探」选「坦」靠右上下文扩张，学对（天探输入法里换完正好
        //    是天坦输入法）；「坦输入法」截断碎片不作热词。整段选上完整词才学热词。
        val p4 = VoiceSelfLearn.expandedPairFor("探", "坦", "", "输入法", "探输入法")
        assertEquals("探输入法" to "坦输入法", p4)
        assertEquals(emptyList<String>(), VoiceSelfLearn.hotwordsFor("坦", p4))
        assertEquals(listOf("天坦输入法"),
            VoiceSelfLearn.hotwordsFor("天坦输入法", "天探输入法" to "天坦输入法"))
        // 5) 剪贴板栗→剪贴板里：删「栗」选「里」靠左上下文扩张，学对；「剪贴板里」不作热词。
        val p5 = VoiceSelfLearn.expandedPairFor("栗", "里", "剪贴板", "", "剪贴板栗")
        assertEquals("剪贴板栗" to "剪贴板里", p5)
        assertEquals(emptyList<String>(), VoiceSelfLearn.hotwordsFor("里", p5))
    }

    @Test fun fragmentGuardDoesNotKillGoodCorrections() {
        // 日志打给你→日志发给你：扩张对照常学（热词只认整段选上的词，单字「发」不入热词）。
        val pair = VoiceSelfLearn.expandedPairFor("打", "发", "日志", "给你", "日志打给你")
        assertEquals("打给你" to "发给你", pair)
        assertEquals(emptyList<String>(), VoiceSelfLearn.hotwordsFor("发", pair))
        // 长按触发：整段删选四字完整词，对与热词都学，不被相邻重复守卫误杀。
        assertEquals("长按触法" to "长按触发",
            VoiceSelfLearn.pairFor("长按触法", "长按触发", "长按触法"))
        assertEquals(listOf("长按触发"),
            VoiceSelfLearn.hotwordsFor("长按触发", "长按触法" to "长按触发"))
        // 删 3 选 4 的完整正词照常作热词，扩张正边（去推拿店里）不作热词。
        val expanded = VoiceSelfLearn.expandedPairFor("推拉店", "推拿店里", "我想去", "", "我想去推拉店")
        assertEquals("推拉店" to "推拿店里", expanded)
        assertEquals(listOf("推拿店里"), VoiceSelfLearn.hotwordsFor("推拿店里", expanded))
    }

    @Test fun pruneHotwordWhenPairRemoved() {
        // 删对联动：正词无其他对支撑一并删；有其他对支撑保留；无关热词保留。
        val words = listOf("天坦读屏", "日志发给你", "推拿店里")
        val remaining = listOf("日志打给你" to "日志发给你")
        val removed = listOf("天坛毒品" to "天坦读屏", "旧日志打" to "日志发给你")
        assertEquals(listOf("日志发给你", "推拿店里"),
            VoiceSelfLearn.pruneUnsupportedHotwords(words, remaining, removed))
    }
}
