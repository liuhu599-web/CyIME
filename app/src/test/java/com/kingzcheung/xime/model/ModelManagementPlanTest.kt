package com.kingzcheung.xime.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 第二十八版模型管理：分组、旧模型扫描合并、语音选用组合、删当前回退、入口副标题。 */
class ModelManagementPlanTest {
    private val para = "paraformer-zh-en-int8"
    private val sense = "sensevoice-multilingual-int8"
    private val xasr = "xasr-zh-en-punct-int8"

    @Test fun groupsAreSpeechSentenceLegacy() {
        assertEquals(listOf(para, sense, xasr), ModelManagementPlan.speechModelIds)
        assertEquals(CandidateModelCatalog.NGRAM_TIERS, ModelManagementPlan.sentenceModelIds)
        assertEquals(ModelManagementPlan.Group.SPEECH, ModelManagementPlan.groupOf(para))
        assertEquals(ModelManagementPlan.Group.SENTENCE,
            ModelManagementPlan.groupOf(CandidateModelCatalog.NGRAM_LITE))
        assertEquals(ModelManagementPlan.Group.LEGACY, ModelManagementPlan.groupOf("ochwpro"))
        // 语音 + 整句正好是下载白名单，旧模型组不会把可下载模型吞进去。
        assertEquals(ModelCatalogPolicy.downloadableIds,
            (ModelManagementPlan.speechModelIds + ModelManagementPlan.sentenceModelIds).toSet())
    }

    @Test fun legacyScanMergesFiltersAndSorts() {
        val dirs = listOf(
            ModelManagementPlan.InstalledDir(para, 200_000_000), // 白名单，不算旧模型
            ModelManagementPlan.InstalledDir(CandidateModelCatalog.NGRAM_LITE, 24_000_000),
            ModelManagementPlan.InstalledDir(".partial", 999_000_000), // 暂存隐藏目录
            ModelManagementPlan.InstalledDir(".download-ochwpro-1", 999_000_000),
            ModelManagementPlan.InstalledDir("ochwpro", 30_000_000),
            ModelManagementPlan.InstalledDir("ochwpro", 2_000_000), // 旧路径另一份，相加
            ModelManagementPlan.InstalledDir("speaker-campplus-zh", 50_000_000),
            ModelManagementPlan.InstalledDir("qwen3-asr-0.6b-int8", 800_000_000),
            ModelManagementPlan.InstalledDir("zipformer-ja-reazonspeech-int8", 150_000_000),
            ModelManagementPlan.InstalledDir("translate-zh-en", 0), // 空目录不列
            ModelManagementPlan.InstalledDir("handwriting-rare", 10_000_000),
            ModelManagementPlan.InstalledDir("japanese-dictionary", 18_000_000),
            ModelManagementPlan.InstalledDir("t9-grammar", 390_000_000),
        )
        val legacy = ModelManagementPlan.mergeLegacyInstalled(dirs,
            mapOf("t9-grammar" to "九键语法增强(已停用)", "japanese-dictionary" to "日语词库"))
        assertEquals(
            listOf("qwen3-asr-0.6b-int8", "t9-grammar", "zipformer-ja-reazonspeech-int8",
                "speaker-campplus-zh", "ochwpro", "japanese-dictionary", "handwriting-rare"),
            legacy.map { it.id })
        assertEquals(32_000_000L, legacy.first { it.id == "ochwpro" }.sizeBytes)
        assertEquals("手写模型（已停用）", legacy.first { it.id == "ochwpro" }.name)
        assertEquals("声纹模型（已停用）", legacy.first { it.id == "speaker-campplus-zh" }.name)
        assertEquals("Qwen3 语音精修模型（已停用）", legacy.first { it.id.startsWith("qwen3") }.name)
        assertEquals("日语语音模型（已停用）", legacy.first { it.id.startsWith("zipformer-ja") }.name)
        assertEquals("生僻字手写模板（已停用）", legacy.first { it.id == "handwriting-rare" }.name)
        // 目录里有名字的用目录名。
        assertEquals("九键语法增强(已停用)", legacy.first { it.id == "t9-grammar" }.name)
        assertEquals("日语词库", legacy.first { it.id == "japanese-dictionary" }.name)
    }

    @Test fun speechChoiceMapsToVoicePageManualCombo() {
        // Paraformer 已装 SenseVoice 时带停顿校正，不把识别改差；没装就只用它。
        assertEquals("paraformer:sensevoice",
            ModelManagementPlan.speechChoiceFor(para, setOf(para, sense)))
        assertEquals("paraformer:", ModelManagementPlan.speechChoiceFor(para, setOf(para)))
        assertEquals(":sensevoice", ModelManagementPlan.speechChoiceFor(sense, setOf(para, sense)))
        // X-ASR 只能跟在 Paraformer + SenseVoice 后定稿，缺一个不能选。
        assertEquals("paraformer:sensevoice,xasr",
            ModelManagementPlan.speechChoiceFor(xasr, setOf(para, sense, xasr)))
        assertNull(ModelManagementPlan.speechChoiceFor(xasr, setOf(sense, xasr)))
        assertNull(ModelManagementPlan.speechChoiceFor(xasr, setOf(para, xasr)))
        assertNull(ModelManagementPlan.speechChoiceFor(CandidateModelCatalog.NGRAM_LITE, setOf(para)))
    }

    @Test fun speechIdsInChoiceParsesCombo() {
        assertEquals(setOf(para, sense, xasr),
            ModelManagementPlan.speechIdsInChoice("paraformer:sensevoice,xasr"))
        assertEquals(setOf(sense), ModelManagementPlan.speechIdsInChoice(":sensevoice"))
        assertEquals(setOf(para), ModelManagementPlan.speechIdsInChoice("paraformer:"))
        assertTrue(ModelManagementPlan.speechIdsInChoice(null).isEmpty())
        assertTrue(ModelManagementPlan.speechIdsInChoice("zipformer:sensevoice").contains(sense))
    }

    @Test fun deleteCurrentSpeechNoteExplainsFallback() {
        val all = setOf(para, sense, xasr)
        // 删正在用的 X-ASR：回退 Paraformer + SenseVoice。
        assertTrue(ModelManagementPlan.deleteCurrentSpeechNote(xasr, all, all)!!.contains("Paraformer + SenseVoice"))
        // 删 Paraformer、还剩 SenseVoice：停顿后出字。
        assertTrue(ModelManagementPlan.deleteCurrentSpeechNote(para, setOf(para, sense), setOf(para, sense))!!
            .contains("改用 SenseVoice"))
        // 删 SenseVoice、还剩 Paraformer：边说边出字、无停顿校正。
        assertTrue(ModelManagementPlan.deleteCurrentSpeechNote(sense, setOf(para, sense), setOf(para, sense))!!
            .contains("没有停顿校正"))
        // 唯一语音模型：写明删了说话用不了。
        assertTrue(ModelManagementPlan.deleteCurrentSpeechNote(sense, setOf(sense), setOf(sense))!!
            .contains("唯一的语音模型"))
        // 不是当前选用的不加这句。
        assertNull(ModelManagementPlan.deleteCurrentSpeechNote(xasr, setOf(para, sense), all))
    }

    @Test fun modeNeedsSpeechForClearingStaleChoice() {
        assertTrue(ModelManagementPlan.modeNeedsSpeech("paraformer-sensevoice", "paraformer"))
        assertTrue(ModelManagementPlan.modeNeedsSpeech("paraformer-sensevoice", "sensevoice"))
        assertTrue(ModelManagementPlan.modeNeedsSpeech(sense, "sensevoice"))
        assertTrue(!ModelManagementPlan.modeNeedsSpeech(para, "sensevoice"))
        assertTrue(!ModelManagementPlan.modeNeedsSpeech(null, "paraformer"))
    }

    @Test fun entrySubtitleCountsOrFallsBack() {
        assertEquals("已下载3个，共500MB，下载、删除、切换模型点这里",
            ModelManagementPlan.entrySubtitle(3, 500L * 1_048_576))
        assertEquals("已下载0个，共0MB，下载、删除、切换模型点这里",
            ModelManagementPlan.entrySubtitle(0, 0L))
        // 算不到不写假数字。
        assertEquals("下载、删除、切换模型点这里", ModelManagementPlan.entrySubtitle(null, null))
        assertEquals("下载、删除、切换模型点这里", ModelManagementPlan.entrySubtitle(3, null))
    }
}
