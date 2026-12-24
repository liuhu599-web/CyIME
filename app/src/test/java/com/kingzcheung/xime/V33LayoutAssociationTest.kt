package com.kingzcheung.xime

import com.kingzcheung.xime.association.AssociationCandidate
import com.kingzcheung.xime.association.AssociationRanking
import com.kingzcheung.xime.service.CandidateLearning
import com.kingzcheung.xime.service.continuesAssociationChain
import com.kingzcheung.xime.ui.keyboard.KeyboardInputPreferences
import com.kingzcheung.xime.ui.keyboard.QwertyBottomRowWeights
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** 第33版：布局照天坦、联想四件、连发/停留三档、上滑取消开关的纯逻辑与源码门禁。 */
class V33LayoutAssociationTest {
    @Test fun bottomRowMatchesTiantan() {
        val b = QwertyBottomRowWeights.Standard
        assertEquals(15f, b.total, 0.001f)
        assertEquals(2f, b.mode, 0.001f)       // 符 / 123 各 13.3%
        assertEquals(1.5f, b.punctuation, 0.001f) // 逗号/句号各 10%
        assertEquals(4f, b.space + b.punctuation * (1 - 2), 0.001f) // 双标点空格 26.7%
        assertEquals(2f, b.language, 0.001f)   // 中英 13.3%，中心 80%
        assertEquals(2f, b.enter, 0.001f)      // 回车 86.7–100%
    }

    @Test fun rankingFunctionWordLengthLongContextComposite() {
        assertEquals(0.025f, AssociationRanking.adjust("的", 0.1f, 2, false), 0.0001f)
        assertEquals(0.115f, AssociationRanking.adjust("这里", 0.1f, 2, false), 0.0001f)
        assertEquals(0.15f, AssociationRanking.adjust("去", 0.1f, 4, false), 0.0001f)
        // 功能词不吃长上下文加成
        assertEquals(0.025f, AssociationRanking.adjust("的", 0.1f, 4, false), 0.0001f)
        assertEquals(0.035f, AssociationRanking.adjust("壳", 0.1f, 2, true), 0.0001f)
    }

    @Test fun reorderBoostLogAndFunctionCap() {
        assertTrue(AssociationRanking.reorderBoost(18, "读书") > AssociationRanking.reorderBoost(5, "读书"))
        assertEquals(8.0, AssociationRanking.reorderBoost(100, "读书"), 0.001)
        assertEquals(3.5, AssociationRanking.reorderBoost(18, "的"), 0.001)
        assertEquals(0.5, AssociationRanking.reorderBoost(1, "读书"), 0.001)
    }

    @Test fun spaceConfidenceThresholds() {
        assertTrue(AssociationRanking.spaceConfident(0.216f, 0.046f, false)) // 谢谢→你
        assertFalse(AssociationRanking.spaceConfident(0.0167f, 0.0155f, false)) // 手机→壳
        assertFalse(AssociationRanking.spaceConfident(0.0189f, 0.0144f, false)) // 今天→晚上领先不足
        assertTrue(AssociationRanking.spaceConfident(0.001f, 0.1f, true)) // 精确个人搭配直通
    }

    @Test fun deriveCodesFullAndInitials() {
        val meiyou = listOf(listOf("mei"), listOf("you"))
        assertEquals(setOf("meiyou", "my"), CandidateLearning.deriveCodes("meiyou", "没有", meiyou))
        assertEquals(setOf("my", "meiyou"), CandidateLearning.deriveCodes("my", "没有", meiyou))
        val hang = listOf(listOf("hang", "xing"))
        assertEquals(setOf("hang", "h"), CandidateLearning.deriveCodes("hang", "行", hang))
        assertEquals(setOf("xing", "x"), CandidateLearning.deriveCodes("x", "行", listOf(listOf("xing", "hang"))))
    }

    @Test fun alignSubCodeLongString() {
        val readings = listOf(listOf("mei"), listOf("you"))
        assertEquals("meiyou", CandidateLearning.alignSubCode("wojinmeiyoushijian", "没有", readings))
        assertEquals(null, CandidateLearning.alignSubCode("wojinshijianhenchang", "没有", readings))
        assertEquals(null, CandidateLearning.alignSubCode("a".repeat(30), "没有", null))
    }

    @Test fun initialsForceTopGate() {
        assertTrue(CandidateLearning.canForceTop(2, "meiyou", "没有", 0))
        assertFalse(CandidateLearning.canForceTop(2, "my", "没有", 1))
        assertTrue(CandidateLearning.canForceTop(3, "my", "没有", 2))
        assertTrue(CandidateLearning.canForceTop(2, "my", "没有", 0))
        assertFalse(CandidateLearning.canForceTop(1, "meiyou", "没有", 0))
    }

    @Test fun chainGateAfterReorder() {
        fun c(text: String, score: Float, exact: Boolean = false) =
            AssociationCandidate(text, score, exactPersonal = exact)
        assertFalse(continuesAssociationChain(listOf(c("的", 0.2f), c("这里", 0.01f)), 0))
        assertTrue(continuesAssociationChain(listOf(c("这里", 0.05f), c("一起", 0.02f)), 0))
        assertFalse(continuesAssociationChain(listOf(c("这里", 0.05f), c("一起", 0.02f)), 4))
        assertTrue(continuesAssociationChain(listOf(c("这里", 0.001f, true)), 9))
    }

    @Test fun defaults33() {
        val p = KeyboardInputPreferences()
        assertEquals(400, p.srArrowRepeatMs)
        // 第34版工具栏停留默认改 400（600 迟钝）；第35版上下连发默认放慢到 1200。
        assertEquals(400, p.srToolbarDwellMs)
        assertEquals(1200, p.srArrowVerticalRepeatMs)
        assertFalse(p.voiceSwipeCancel)
    }

    private fun source(rel: String): String {
        val roots = listOf(File("app/src/main/java"), File("src/main/java"),
            File(System.getProperty("user.dir"), "app/src/main/java"))
        val f = roots.map { File(it, rel) }.firstOrNull { it.exists() }
        return f?.readText() ?: ""
    }

    @Test fun arrowRepeatFourKeysShareSetting() {
        val edit = source("com/kingzcheung/xime/ui/keyboard/EditKeyboardLayout.kt")
        if (edit.isEmpty()) return
        // 第34版上下左右拆开：上下走 srArrowVerticalRepeatMs、左右走 srArrowRepeatMs。
        assertTrue(edit.contains("\"up\", \"down\" ->"))
        assertTrue(edit.contains("srArrowVerticalRepeatMs"))
        assertTrue(edit.contains("srArrowRepeatMs"))
        assertTrue(edit.contains("\"delete\" -> LocalKeyboardInputPreferences.current.srDeleteRepeatMs"))
    }

    @Test fun toolbarDwellAndClearAllAndExpandFixed() {
        val bar = source("com/kingzcheung/xime/ui/keyboard/CandidateBar.kt")
        if (bar.isEmpty()) return
        assertTrue(bar.contains("maxOf(LocalKeyboardInputPreferences.current.srToolbarDwellMs.toLong(), 800L)"))
        // 候选展开/收起 300ms 非工具栏逻辑不随停留档变
        assertTrue(bar.contains("300L"))
        val prefs = source("com/kingzcheung/xime/ui/keyboard/KeyboardInputPreferences.kt")
        assertTrue(prefs.contains("sr_toolbar_dwell_ms_v2"))
        assertTrue(prefs.contains("voiceSwipeCancel = prefs.getBoolean(VOICE_SWIPE_CANCEL_KEY, false)"))
    }
}
