package com.kingzcheung.xime.clipboard

import org.junit.Assert.*
import org.junit.Test

/**
 * 真列表下还留着的面板纯逻辑：图片预览高上限、「全部」图片张数收口（withRecentImageCount）。
 * 收藏折叠、图片横排、分栏投影已随第二十九版真列表删除，排序用例见 ClipboardPasteToTopTest。
 */
class ClipboardBoardContentTest {
    private fun text(id: Long, timestamp: Long = id) = ClipboardCard.Text(
        ClipboardItem(id, "记录 $id", timestamp = timestamp),
    )

    @Test fun pinPreviewLeavesMostOfTheViewportForRecentCopiesAtEveryHeight() {
        for (height in listOf(0f, 90f, 156f, 296f, 1000f)) {
            val preview = clipboardPinnedPreviewHeight(height)
            assertTrue("Pinned preview cannot exceed 35% at $height", preview <= height * .35f)
            assertTrue("Tablet preview has a readable upper bound", preview <= 112f)
            assertTrue(preview >= 0f)
        }
        assertEquals(0f, clipboardPinnedPreviewHeight(-24f), 0f)
    }

    /** 用户 11-17：「全部」只放最新几张没固定的图片，文字和固定的图片都在。 */
    @Test fun allShowsOnlyTheNewestUnfixedPictures() {
        fun image(n: Int) = ClipboardCard.Image(ClipboardImage("content://media/external/images/media/$n", "image/png", n.toLong()))
        val pinnedImage = image(1)
        val cards = clipboardCards(listOf(text(10).item, text(3).item),
            (1..9).map { image(it).item }, ClipboardFilter.ALL)
        val pins = setOf(pinnedImage.key)
        val shown = withRecentImageCount(cards, pins, 4)
        // 纯按使用时间排：收藏图片不压顶，留在它时间的位置；张数收口只删没收藏的旧图。
        assertEquals(listOf(text(10), image(9), image(8), image(7), image(6), text(3), pinnedImage), shown)
        // 不限 keeps them all.
        assertEquals(cards, withRecentImageCount(cards, pins, 0))
    }

    /** 用户 11-19：连拍几张照片，截图不能被全挤掉；4 张时 3 张照片 + 1 张截图。 */
    @Test fun eachPictureSourceKeepsItsNewestOne() {
        fun shot(n: Int) = ClipboardImage("content://media/external/images/media/$n", "image/png", n.toLong(),
            ScreenshotImageSource.SCREENSHOT_LABEL)
        fun photo(n: Int) = ClipboardImage("content://media/external/images/media/$n", "image/jpeg", n.toLong(),
            ScreenshotImageSource.PHOTO_LABEL)
        fun copied(n: Int) = ClipboardImage("content://cyime/clip/$n", "image/png", n.toLong(), source = "x", sha256 = "h$n")
        fun shown(images: List<ClipboardImage>, count: Int) = withRecentImageCount(
            clipboardCards(emptyList(), images, ClipboardFilter.ALL), emptySet(), count)
            .map { (it as ClipboardCard.Image).item.timestamp.toInt() }

        // Screenshots 1..3, then a burst of photos 10..15: the newest screenshot stays, photos fill the rest.
        val burst = (1..3).map { shot(it) } + (10..15).map { photo(it) }
        assertEquals(listOf(15, 14, 13, 3), shown(burst, 4))
        assertEquals(listOf(15, 3), shown(burst, 2))
        // A copied picture is never pushed out either; with two places the copy and the screenshot win.
        val all = burst + copied(5)
        assertEquals(listOf(15, 14, 5, 3), shown(all, 4))
        assertEquals(listOf(5, 3), shown(all, 2))
        // Only one source: simply the newest ones, as before.
        assertEquals(listOf(15, 14, 13, 12), shown((10..15).map { photo(it) }, 4))
        // A pasted screenshot copied into history counts as copied, not as a screenshot.
        assertEquals(ClipboardImageKind.COPIED, shot(1).copy(source = "content://media/external/images/media/1", sha256 = "h").kind)
    }
}
