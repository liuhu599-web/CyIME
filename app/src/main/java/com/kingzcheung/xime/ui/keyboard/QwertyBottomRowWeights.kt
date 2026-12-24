package com.kingzcheung.xime.ui.keyboard

internal data class QwertyBottomRowWeights(
    val mode: Float, val punctuation: Float, val space: Float, val language: Float, val enter: Float,
) {
    val total: Float get() = mode * 2 + punctuation + space + language + enter
    companion object {
        // 第33版照天坦底行：符2/123 2/逗号1.5/空格4/句号1.5/中英2/回车2，总权重15。
        // space 字段含两个标点槽位：空格实际权重 = space + punctuation*(1-标点键数)，
        // 双标点时 5.5-1.5=4，单标点 5.5，无标点 7，总宽恒为15。
        val Standard = QwertyBottomRowWeights(2f, 1.5f, 5.5f, 2f, 2f)
        val Legacy = QwertyBottomRowWeights(0.7f, 0.6f, 3f, 0.8f, 1.2f)
    }
}
