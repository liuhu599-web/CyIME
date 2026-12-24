package com.kingzcheung.xime.service

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import androidx.test.core.app.ApplicationProvider
import com.kingzcheung.xime.settings.IncognitoState
import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 第31版自学习选词学习全流程：联想选词上屏前捕获光标、删选不等长、七字正词成对、
 * 隔离一键删除不联动删独立热词。用临时 filesDir，不碰真实词库。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class VoiceSelfLearnCandidateTest {
    private lateinit var dir: File
    private lateinit var context: Context

    @Before fun setUp() {
        dir = Files.createTempDirectory("voice-self-learn").toFile()
        val base = ApplicationProvider.getApplicationContext<Context>()
        context = object : ContextWrapper(base) {
            override fun getFilesDir(): File = dir
        }
        IncognitoState.manual = false
        IncognitoState.sensitiveEditor = false
        IncognitoState.clipboardSearch = false
        VoiceSelfLearn.invalidatePending()
    }

    @After fun tearDown() {
        VoiceSelfLearn.invalidatePending()
        dir.deleteRecursively()
    }

    /** 逐字退格删掉 [wrong]（它在语音句尾），和 ImeKeyRouter.handleDeleteKey 同口径传参。 */
    private fun deleteTail(voice: String, wrong: String, atMs: Long) {
        var text = voice
        var now = atMs
        repeat(wrong.length) {
            val deleted = text.takeLast(1)
            VoiceSelfLearn.noteDeletion(deleted, text.dropLast(1), "",
                "pkg|1|1", cursorBefore = text.length, nowMs = now)
            text = text.dropLast(1)
            now += 100
        }
    }

    @Test fun associationPickFourCharsLearnsPairAndHotword() {
        // 删 4 字错词、联想选 4 字正词：学习用上屏前捕获的光标（删字处 3），
        // 不是上屏后已前移 4 格的光标（7，超容差会被误判跳走）。
        VoiceSelfLearn.recordVoiceCommit("我想用天坛毒品", nowMs = 1_000)
        deleteTail("我想用天坛毒品", "天坛毒品", atMs = 2_000)
        val learned = VoiceSelfLearn.learnFromCandidate(
            context, "天坦读屏", "pkg|1|1", cursorBefore = 3, nowMs = 3_000)
        assertEquals("天坦读屏", learned)
        assertEquals(listOf("天坛毒品" to "天坦读屏"), VoiceSelfLearn.pairs(context))
        assertTrue("天坦读屏" in VoiceSelfLearn.corrections(context))
    }

    @Test fun deleteThreeSelectFourLearnsHotword() {
        // 删 3 选 4 不等长：四字正词本身学热词，并靠左上下文扩张成对。
        VoiceSelfLearn.recordVoiceCommit("我想去推拉店", nowMs = 1_000)
        deleteTail("我想去推拉店", "推拉店", atMs = 2_000)
        val learned = VoiceSelfLearn.learnFromCandidate(
            context, "推拿店里", "pkg|1|1", cursorBefore = 3, nowMs = 3_000)
        assertEquals("去推拿店里", learned)
        assertTrue("推拿店里" in VoiceSelfLearn.corrections(context))
        // 第32版：扩张拼出的「去推拿店里」只作纠错对正边，不作热词。
        assertFalse("去推拿店里" in VoiceSelfLearn.corrections(context))
        assertEquals(listOf("去推拉店" to "去推拿店里"), VoiceSelfLearn.pairs(context))
    }

    @Test fun segmentedPickOvershootingDeletionStillLearns() {
        // 分段选 2+2、删的只有 3 字：攒过删字长度这一轮完成，不整轮作废。
        VoiceSelfLearn.recordVoiceCommit("我想去推拉店", nowMs = 1_000)
        deleteTail("我想去推拉店", "推拉店", atMs = 2_000)
        VoiceSelfLearn.learnFromCandidate(context, "推拿", "pkg|1|1", cursorBefore = 3, nowMs = 3_000)
        VoiceSelfLearn.learnFromCandidate(context, "店里", "pkg|1|1", cursorBefore = 5, nowMs = 3_500)
        assertTrue("推拿店里" in VoiceSelfLearn.corrections(context))
    }

    @Test fun selectSevenCharsLearnsPairButNotHotword() {
        // 选 7 字正词（删 6 字）：纠错对可学；热词上限六个字，不进热词表。
        VoiceSelfLearn.recordVoiceCommit("天坛毒品真的好", nowMs = 1_000)
        VoiceSelfLearn.noteDeletion("天坛毒品真的", "", "好", "pkg|1|1",
            cursorBefore = 6, nowMs = 2_000)
        val learned = VoiceSelfLearn.learnFromCandidate(
            context, "天坦读屏真的好", "pkg|1|1", cursorBefore = 0, nowMs = 3_000)
        assertEquals("天坦读屏真的好", learned)
        assertEquals(listOf("天坛毒品真的" to "天坦读屏真的好"), VoiceSelfLearn.pairs(context))
        assertFalse("天坦读屏真的好" in VoiceSelfLearn.corrections(context))
    }

    @Test fun expandedFragmentLearnsPairButNotHotword() {
        // 第32版五例之探输入法→坦输入法：删「探」选「坦」，对学、碎片热词不学。
        VoiceSelfLearn.recordVoiceCommit("探输入法", nowMs = 1_000)
        VoiceSelfLearn.noteDeletion("探", "", "输入法", "pkg|1|1", cursorBefore = 1, nowMs = 2_000)
        val learned = VoiceSelfLearn.learnFromCandidate(
            context, "坦", "pkg|1|1", cursorBefore = 0, nowMs = 3_000)
        assertEquals("坦输入法", learned)
        assertEquals(listOf("探输入法" to "坦输入法"), VoiceSelfLearn.pairs(context))
        assertFalse("坦输入法" in VoiceSelfLearn.corrections(context))
        assertTrue(VoiceSelfLearn.corrections(context).isEmpty())
    }

    @Test fun adjacentRepeatExpansionLearnsNothing() {
        // 第32版五例之离职模型→模型模型：差异段与右上下文重复，整轮不学。
        VoiceSelfLearn.recordVoiceCommit("离职模型", nowMs = 1_000)
        VoiceSelfLearn.noteDeletion("离职", "", "模型", "pkg|1|1", cursorBefore = 2, nowMs = 2_000)
        val learned = VoiceSelfLearn.learnFromCandidate(
            context, "模型", "pkg|1|1", cursorBefore = 0, nowMs = 3_000)
        assertEquals(null, learned)
        assertTrue(VoiceSelfLearn.pairs(context).isEmpty())
        assertTrue(VoiceSelfLearn.corrections(context).isEmpty())
    }

    @Test fun deleteIsolatedKeepsIndependentHotwordAndCountMatches() {
        // 隔离对的正词是独立保留的四字热词：一键删隔离不许联动带走它；
        // 删除条数与提示条数同口径（重复行去重后数）。
        val voiceDir = File(dir, "voice").apply { mkdirs() }
        File(voiceDir, "corrections.txt").writeText("天坦读屏\n问天\n问天\n")
        File(voiceDir, "correction_pairs.txt").writeText(
            "问题\t天坦读屏\n问题\t天坦读屏\n天坛毒品\t天坦读屏\n")
        assertEquals(2, VoiceSelfLearn.isolatedCount(context))
        assertEquals(2, VoiceSelfLearn.deleteIsolated(context))
        assertEquals(0, VoiceSelfLearn.isolatedCount(context))
        assertTrue("天坦读屏" in VoiceSelfLearn.corrections(context))
        assertEquals(listOf("天坛毒品" to "天坦读屏"), VoiceSelfLearn.pairs(context))
    }
}
