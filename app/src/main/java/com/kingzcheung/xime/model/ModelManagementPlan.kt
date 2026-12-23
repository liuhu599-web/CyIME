package com.kingzcheung.xime.model

/**
 * 第二十八版模型管理页的纯逻辑：分组、旧模型扫描合并、语音选用组合、删除回退文案。
 * 不碰 Android / 文件系统，[ModelManager] 负责扫盘和删文件，这里只做可单测的判定。
 */
object ModelManagementPlan {
    /** 语音模型组（顺序即页面顺序）：Paraformer / SenseVoice / X-ASR。 */
    val speechModelIds: List<String> = listOf(
        "paraformer-zh-en-int8",
        "sensevoice-multilingual-int8",
        "xasr-zh-en-punct-int8",
    )

    /** 整句模型组三档：完整 / 精简 / 小。 */
    val sentenceModelIds: List<String> = CandidateModelCatalog.NGRAM_TIERS

    enum class Group { SPEECH, SENTENCE, LEGACY }

    fun groupOf(modelId: String): Group = when (modelId) {
        in speechModelIds -> Group.SPEECH
        in sentenceModelIds -> Group.SENTENCE
        else -> Group.LEGACY
    }

    /** 模型 id → 调度表里的短名（手动组合写法）；不是语音模型返回 null。 */
    fun speechShortName(modelId: String): String? = when (modelId) {
        "paraformer-zh-en-int8" -> "paraformer"
        "sensevoice-multilingual-int8" -> "sensevoice"
        "xasr-zh-en-punct-int8" -> "xasr"
        else -> null
    }

    fun speechModelId(shortName: String): String? =
        speechModelIds.firstOrNull { speechShortName(it) == shortName }

    /** 每行念的用途：说清干什么，不写过期指路（目录里 X-ASR 的说明还指着已删的「说完后」）。 */
    fun purposeOf(modelId: String, catalogDescription: String): String = when (modelId) {
        "paraformer-zh-en-int8" -> "中英识别，边说边出字"
        "sensevoice-multilingual-int8" -> "停顿后校正，中英日粤韩；也可以单独识别、停顿后出字"
        "xasr-zh-en-punct-int8" -> "整句定稿更准、带标点，和 Paraformer、SenseVoice 一起用"
        CandidateModelCatalog.NGRAM -> "整句候选排序，完整档最准、占地最大"
        CandidateModelCatalog.NGRAM_SMALL -> "整句候选排序，精简档，准度和占地折中"
        CandidateModelCatalog.NGRAM_LITE -> "整句候选排序，小档最省空间，推荐"
        else -> catalogDescription
    }

    /**
     * 在模型管理里点「选用」某个语音模型，写进语音页手动组合单选的是哪一个组合
     * （与语音转文本页同一设置，[com.kingzcheung.xime.speech.AsrModelManager.setManualDictation]）。
     * Paraformer 已装 SenseVoice 时带停顿校正（不把识别改差）；SenseVoice 是「只用它」；
     * X-ASR 只能跟在 Paraformer + SenseVoice 后面定稿，缺一个返回 null（页面写明先下载谁）。
     */
    fun speechChoiceFor(modelId: String, downloadedIds: Set<String>): String? = when (modelId) {
        "paraformer-zh-en-int8" ->
            if ("sensevoice-multilingual-int8" in downloadedIds) "paraformer:sensevoice" else "paraformer:"
        "sensevoice-multilingual-int8" -> ":sensevoice"
        "xasr-zh-en-punct-int8" ->
            if ("paraformer-zh-en-int8" in downloadedIds && "sensevoice-multilingual-int8" in downloadedIds)
                "paraformer:sensevoice,xasr" else null
        else -> null
    }

    /** 手动组合里用到的语音模型 id（判「当前选用」和删当前模型时清选择）。 */
    fun speechIdsInChoice(choice: String?): Set<String> {
        if (choice.isNullOrBlank()) return emptySet()
        val (draft, steps) = choice.split(":", limit = 2).let {
            it[0].ifEmpty { null } to it.getOrElse(1) { "" }.split(',').map(String::trim).filter(String::isNotEmpty)
        }
        return (listOfNotNull(draft) + steps).mapNotNull(::speechModelId).toSet()
    }

    /** 旧版保存的识别模式（selected_model）依赖哪个语音短名；删模型时据此清掉失效选择、回退自动。 */
    fun modeNeedsSpeech(mode: String?, shortName: String): Boolean = when (mode) {
        "paraformer-zh-en-int8" -> shortName == "paraformer"
        "sensevoice-multilingual-int8" -> shortName == "sensevoice"
        "paraformer-sensevoice" -> shortName == "paraformer" || shortName == "sensevoice"
        "zipformer-sensevoice" -> shortName == "sensevoice"
        else -> false
    }

    /**
     * 删正在用的语音模型前，确认框里写清回退到哪：[downloadedIds] 是删之前的已下载集合（含要删的）。
     * 不是当前选用的返回 null，确认框不加这句。
     */
    fun deleteCurrentSpeechNote(modelId: String, currentIds: Set<String>, downloadedIds: Set<String>): String? {
        if (modelId !in currentIds) return null
        val remaining = downloadedIds - modelId
        val para = "paraformer-zh-en-int8" in remaining
        val sense = "sensevoice-multilingual-int8" in remaining
        return when {
            para && sense -> "它正在用。删掉后自动改用剩下的 Paraformer + SenseVoice，也可以以后重新下载。"
            sense -> "它正在用。删掉后自动改用 SenseVoice，停顿后出字；也可以以后重新下载。"
            para -> "它正在用。删掉后自动改用 Paraformer，边说边出字、没有停顿校正；也可以以后重新下载。"
            else -> "它正在用，而且是手机上唯一的语音模型。删掉后按住空格说话用不了，要重新下载一个语音模型才能用。"
        }
    }

    /** 模型管理入口副标题；[count]/[bytes] 算不到（null）时不写假数字。 */
    fun entrySubtitle(count: Int?, bytes: Long?): String =
        if (count == null || bytes == null) "下载、删除、切换模型点这里"
        else "已下载${count}个，共${(bytes + 524_288) / 1_048_576}MB，下载、删除、切换模型点这里"

    /** 已停用旧模型一行：只列名称、大小，给删除。 */
    data class LegacyModelItem(val id: String, val name: String, val sizeBytes: Long)

    /** 扫盘得到的一处已装模型目录（同一模型可能在 models/、asr_models/、解包目录各有一份）。 */
    data class InstalledDir(val id: String, val sizeBytes: Long)

    /**
     * 旧模型扫描合并：绕开下载白名单，凡已装目录不在白名单里都算已停用的旧模型；
     * 隐藏目录（.partial/.download-* 等暂存）不算，空目录不算，同一模型多处大小相加，按大小降序。
     * [catalogNames] 是内置目录里认得的名字（旧条目还在目录里，只是被白名单滤掉不列）。
     */
    fun mergeLegacyInstalled(
        dirs: List<InstalledDir>,
        catalogNames: Map<String, String> = emptyMap(),
    ): List<LegacyModelItem> = dirs
        .filter { it.sizeBytes > 0 && !it.id.startsWith(".") && !ModelCatalogPolicy.isDownloadable(it.id) }
        .groupBy { it.id }
        .map { (id, parts) -> LegacyModelItem(id, legacyName(id, catalogNames[id]), parts.sumOf { it.sizeBytes }) }
        .sortedWith(compareByDescending<LegacyModelItem> { it.sizeBytes }.thenBy { it.id })

    /** 旧模型叫法：目录里有名字用目录的，没有的按 id 认（手写 ochwpro、声纹等不在目录条目里）。 */
    fun legacyName(id: String, catalogName: String?): String {
        if (!catalogName.isNullOrBlank()) return catalogName
        return when {
            id == "ochwpro" -> "手写模型（已停用）"
            id == BuiltinModelCatalog.SPEAKER_MODEL -> "声纹模型（已停用）"
            id == BuiltinModelCatalog.HANDWRITING_RARE -> "生僻字手写模板（已停用）"
            id == BuiltinModelCatalog.JAPANESE_HANDWRITING -> "日语手写模板（已停用）"
            id == BuiltinModelCatalog.OCR_MODEL -> "拍照识别模型（已停用）"
            id == BuiltinModelCatalog.OCR_ENGINE -> "拍照识别引擎（已停用）"
            id.startsWith("qwen3") -> "Qwen3 语音精修模型（已停用）"
            id.startsWith("zipformer-ja") -> "日语语音模型（已停用）"
            id.startsWith("zipformer") -> "Zipformer 语音模型（已停用）"
            id.startsWith("translate-") -> "离线翻译模型（已停用）"
            id.startsWith("words-") -> "语言补全词表（已停用）"
            id.startsWith("japanese-") -> "日语模型（已停用）"
            else -> "$id（已停用）"
        }
    }

    /** 整句档短名（最后一档同行「下载别的档」按钮用）：完整档 / 精简档 / 小档。 */
    fun sentenceTierShortName(modelId: String): String = when (modelId) {
        CandidateModelCatalog.NGRAM -> "完整档"
        CandidateModelCatalog.NGRAM_SMALL -> "精简档"
        CandidateModelCatalog.NGRAM_LITE -> "小档"
        else -> modelId
    }
}
