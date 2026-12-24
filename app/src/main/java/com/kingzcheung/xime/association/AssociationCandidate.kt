package com.kingzcheung.xime.association

data class AssociationCandidate(
    val text: String,
    val score: Float,
    /** 精确个人上下文命中（学过的词组搭配/字三元）：可注入前 20 外、空格置信直通（第33版）。 */
    val exactPersonal: Boolean = false,
)