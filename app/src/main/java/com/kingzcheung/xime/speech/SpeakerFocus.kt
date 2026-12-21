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
