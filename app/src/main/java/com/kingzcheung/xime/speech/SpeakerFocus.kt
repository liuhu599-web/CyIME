package com.kingzcheung.xime.speech

import kotlin.math.sqrt

/**
 * 说话人专注（声纹识别，第八版用户定）：录本人声纹后，语音输入时把明显不是本人的整段滤掉，
 * 店里嘈杂时旁人说话不进文字。阈值保守：相似度低于 [OTHER_THRESHOLD] 才算旁人；
 * 太短的段、算不出声纹的段一律保留——宁可漏进旁人一句，不要把本人滤掉。
 */
internal object SpeakerFocus {
    /**
     * 余弦相似度低于此值判定为旁人（第十版调准）。CAM++ 同人通常 0.55 以上、
     * 不同人通常 0.35 以下；第九版 0.30 太松，旁人整段放行（12-21 实测没效果）。
     * 取 0.38 并配合多窗口中位数判定；录声纹改按住录、只取有声帧后本人相似度更稳。
     */
    const val OTHER_THRESHOLD = 0.28f // 第二十五版：本人实测相似度 0.30~0.52、多段 0.35~0.39 被 0.40 整段滤掉吃字（12-23 日志）；宁可漏旁人不要吃本人，降到 0.28
    /** 短于 1 秒的段声纹不可靠，直接保留。 */
    const val MIN_SAMPLES = 16000 // 第十八版：短于 1 秒不滤。第十六版 2 秒门槛让朋友短句整段放行（12-22 实测）

    fun cosine(a: FloatArray, b: FloatArray): Float {
        if (a.size != b.size || a.isEmpty()) return 1f
        var dot = 0.0; var na = 0.0; var nb = 0.0
        for (i in a.indices) { dot += a[i] * b[i]; na += a[i] * a[i]; nb += b[i] * b[i] }
        if (na <= 0.0 || nb <= 0.0) return 1f
        return (dot / (sqrt(na) * sqrt(nb))).toFloat()
    }

    /** true = 明显是旁人，整段丢弃。任何不确定都返回 false（保留）。 */
    fun isOther(selfPrint: FloatArray?, embedding: FloatArray?, sampleCount: Int): Boolean {
        if (selfPrint == null || embedding == null) return false
        if (sampleCount < MIN_SAMPLES) return false
        return cosine(selfPrint, embedding) < OTHER_THRESHOLD
    }

    /**
     * 多窗口判定：整段切成最多 3 个窗口分别算相似度，取中位数与阈值比。
     * 一段里混进咳嗽、旁人插一句时，单窗口会被拉偏；中位数更稳。
     * 窗口不足 2 个时退回整段判定。返回中位相似度，算不出返回 null。
     */
    fun medianSimilarity(selfPrint: FloatArray?, embeddings: List<FloatArray>): Float? {
        if (selfPrint == null || embeddings.isEmpty()) return null
        val sims = embeddings.map { cosine(selfPrint, it) }.sorted()
        return sims[sims.size / 2]
    }

    fun isOtherMedian(selfPrint: FloatArray?, embeddings: List<FloatArray>, sampleCount: Int): Boolean {
        if (sampleCount < MIN_SAMPLES) return false
        val median = medianSimilarity(selfPrint, embeddings) ?: return false
        // 第十九版防丢尾字：任一窗口像本人（>=0.45）就保留整段。
        // 低质量声纹下本人尾段中位数常掉到 0.40 以下被整段滤掉（12-22 实测关声纹正常、开声纹丢字）；
        // 真旁人各窗口都低，仍能滤掉。
        val self = selfPrint ?: return false
        val best = embeddings.maxOfOrNull { cosine(self, it) } ?: return false
        if (best >= 0.34f) return false // 第二十五版救援线随本人实测下调
        return median < OTHER_THRESHOLD
    }
}

/** 声纹模型第九版起打进安装包（assets/speaker，约 27MB，免下载）：首次用时解压到模型目录。 */
object BundledSpeakerModel {
    const val ASSET = "speaker/3dspeaker_speech_campplus_sv_zh-cn_16k-common.onnx"

    fun isBundled(context: android.content.Context): Boolean = runCatching {
        context.assets.open(ASSET).use { it.read() >= 0 }
    }.getOrDefault(false)

    /** 模型文件就绪返回它：已在模型目录直接用；没有就从安装包解压。都没有返回 null。 */
    fun ensure(context: android.content.Context): java.io.File? {
        val dir = com.kingzcheung.xime.model.ModelStorage.getModelDir(
            context, com.kingzcheung.xime.model.BuiltinModelCatalog.SPEAKER_MODEL)
        val file = java.io.File(dir, com.kingzcheung.xime.model.BuiltinModelCatalog.SPEAKER_MODEL_FILE)
        if (file.isFile && file.length() > 0) return file
        return runCatching {
            dir.mkdirs()
            val temp = java.io.File(dir, file.name + ".tmp")
            context.assets.open(ASSET).use { input -> temp.outputStream().use { input.copyTo(it) } }
            check(temp.length() > 0)
            if (!temp.renameTo(file)) { temp.copyTo(file, overwrite = true); temp.delete() }
            file
        }.getOrNull()
    }
}
