package com.kingzcheung.xime.clipboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

/**
 * 第二十九版排序与粘贴置顶（用户定）：全部、收藏纯按使用时间降序，收藏只作标记不压顶；
 * 刚粘贴的那条按记录 id/图片 uri 移到第一行，重复文本只动目标，收藏条也动。
 * 面板即时重排走 [clipboardCardsWithPasteTimes]，落库走 ClipboardManager.moveToTop(id)
 * 的 DAO updateTimestamp by id 与 [clipboardImagesMovedToTop]，这里测可测的纯逻辑部分。
 */
class ClipboardPasteToTopTest {
    private val oldFavorite = ClipboardItem(1, "家里地址", timestamp = 10, isPinned = true)
    private val groupedFavorite = ClipboardItem(2, "公司地址", timestamp = 20, grouped = true)
    private val history = ClipboardItem(3, "随手复制", timestamp = 40)
    private val favoriteImage = ClipboardImage("content://favorite", "image/png", 5)

    @Test fun favoritesDoNotPinToTopInAllOrFavorites() {
        val text = listOf(oldFavorite, groupedFavorite, history)
        assertEquals(listOf("text:3", "text:2", "text:1", "image:content://favorite"),
            clipboardCards(text, listOf(favoriteImage), ClipboardFilter.ALL).map { it.key })
        // 收藏页内同样按使用时间排，不按收藏先后、不用以前拖好的固定顺序。
        assertEquals(listOf("text:2", "text:1"),
            clipboardCards(text, emptyList(), ClipboardFilter.FAVORITES).map { it.key })
    }

    @Test fun pastingAnOldFavoriteMovesItToTheFirstRow() {
        val cards = clipboardCardsWithPasteTimes(
            listOf(oldFavorite, groupedFavorite, history), listOf(favoriteImage),
            ClipboardFilter.ALL, mapOf("text:1" to 100L))
        assertEquals(listOf("text:1", "text:3", "text:2", "image:content://favorite"), cards.map { it.key })
        // 收藏标记还在，时间是粘贴时刻；其他条目一条不动。
        val moved = (cards.first() as ClipboardCard.Text).item
        assertEquals(true, moved.isPinned)
        assertEquals(100L, moved.timestamp)
    }

    @Test fun pastingOneOfDuplicateTextsMovesOnlyThatRecord() {
        val first = ClipboardItem(11, "同一段文字", timestamp = 10)
        val second = ClipboardItem(12, "同一段文字", timestamp = 30)
        val newer = ClipboardItem(13, "更新的一条", timestamp = 50)
        // 粘贴的是旧的那条（id 11）：只有它到最前，同文的 id 12 位置和时间都不变。
        val cards = clipboardCardsWithPasteTimes(listOf(first, second, newer), emptyList(),
            ClipboardFilter.ALL, mapOf("text:11" to 100L))
        assertEquals(listOf("text:11", "text:13", "text:12"), cards.map { it.key })
        assertEquals(30L, (cards.last() as ClipboardCard.Text).item.timestamp)
    }

    @Test fun pastingAnImageMovesThatImageRowToTheTop() {
        val recent = ClipboardImage("content://recent", "image/png", 90)
        val cards = clipboardCardsWithPasteTimes(listOf(history), listOf(favoriteImage, recent),
            ClipboardFilter.ALL, mapOf("image:content://favorite" to 100L))
        assertEquals(listOf("image:content://favorite", "image:content://recent", "text:3"),
            cards.map { it.key })
    }

    @Test fun imageHistoryMoveToTopIncludesFavoritesAndKeepsTheRest() {
        val a = ClipboardImage("content://a", "image/png", 30)
        val b = ClipboardImage("content://b", "image/png", 20)
        // b 是收藏图片（固定标记在 board prefs，不进这份历史）：照样移到最前，条数不变。
        val moved = clipboardImagesMovedToTop(listOf(a, b, favoriteImage), "content://b", 100)
        assertEquals(listOf("content://b", "content://a", "content://favorite"), moved.map { it.uri })
        assertEquals(100L, moved.first().timestamp)
        assertEquals(3, moved.size)
        // 不在历史里的图（相册原图）不动原列表，等粘贴成功对缓存副本再置顶。
        val history = listOf(a, b)
        assertSame(history, clipboardImagesMovedToTop(history, "content://elsewhere", 100))
        // 时间只往前挪：粘贴时刻比已有时间旧时不回退。
        assertEquals(30L, clipboardImagesMovedToTop(history, "content://a", 10).first().timestamp)
    }

    @Test fun noPasteTimesKeepsPlainUseTimeOrder() {
        assertEquals(
            clipboardCards(listOf(oldFavorite, history), emptyList(), ClipboardFilter.ALL).map { it.key },
            clipboardCardsWithPasteTimes(listOf(oldFavorite, history), emptyList(),
                ClipboardFilter.ALL, emptyMap()).map { it.key })
    }
}
