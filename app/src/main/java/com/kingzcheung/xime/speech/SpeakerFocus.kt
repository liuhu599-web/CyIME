package com.kingzcheung.xime.speech

import kotlin.math.sqrt

/**
 * 说话人专注（声纹识别，第八版用户定）：录本人声纹后，语音输入时把明显不是本人的整段滤掉，
 * 店里嘈杂时旁人说话不进文字。阈值保守：相似度低于 [OTHER_THRESHOLD] 才算旁人；
 * 太短的段、算不出声纹的段一律保留——宁可漏进旁人一句，不要把本人滤掉。
 */
internal object SpeakerFocus {
    /** 余弦相似度低于此值判定为旁人。同人通常 0.5 以上，不同人通常 0.3 以下，取 0.30 保守线。 */
    const val OTHER_THRESHOLD = 0.30f
    /** 短于 0.8 秒的段声纹不可靠，直接保留。 */
    const val MIN_SAMPLES = 12800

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
