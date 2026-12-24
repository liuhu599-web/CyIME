package com.kingzcheung.xime.speech

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 第31版蓝牙预启动不吞句首：预启动手机麦已录缓冲非阻塞读出作识别前缀，
 * 再接耳机麦后续。读出逻辑与切块是纯函数，在这里验。
 */
class PreStartPrefixTest {

    @Test fun drainReadsUntilEmptyAndKeepsOrder() {
        // 假麦克风：先给两批样本，之后没数据（返回 0）。
        val batches = ArrayDeque(listOf(
            shortArrayOf(1, -2, 300), shortArrayOf(4000, -5000)))
        val pcm = drainPcmPrefix(maxBytes = 192_000) { buffer, _ ->
            val batch = batches.removeFirstOrNull() ?: return@drainPcmPrefix 0
            batch.copyInto(buffer)
            batch.size
        }
        // 16 位小端、顺序不变：句首样本一个不少。
        assertArrayEquals(
            byteArrayOf(1, 0, -2, -1, 44, 1, -96, 15, 120, -20), pcm)
    }

    @Test fun drainStopsAtCapAndOnError() {
        // 一直有数据时读到上限就停，不无限读拖住交接。
        var reads = 0
        val capped = drainPcmPrefix(maxBytes = 6400) { buffer, count ->
            reads++
            for (i in 0 until count) buffer[i] = 7
            count
        }
        assertEquals(6400, capped.size)
        assertEquals(2, reads)
        // 读出错（负数）立刻停，已读到的保留；一开始就出错返回空，前缀不送。
        var call = 0
        val partial = drainPcmPrefix(maxBytes = 192_000) { buffer, _ ->
            if (++call == 1) { buffer[0] = 9; 1 } else -3
        }
        assertArrayEquals(byteArrayOf(9, 0), partial)
        assertTrue(drainPcmPrefix(maxBytes = 192_000) { _, _ -> -1 }.isEmpty())
        assertTrue(drainPcmPrefix(maxBytes = 0) { _, _ -> 1 }.isEmpty())
    }

    @Test fun chunksPreserveWholePrefixInOrder() {
        val pcm = ByteArray(7000) { (it % 251).toByte() }
        val chunks = pcmChunks(pcm)
        assertEquals(listOf(3200, 3200, 600), chunks.map { it.size })
        assertArrayEquals(pcm, chunks.fold(ByteArray(0)) { acc, chunk -> acc + chunk })
        assertTrue(pcmChunks(ByteArray(0)).isEmpty())
    }
}
