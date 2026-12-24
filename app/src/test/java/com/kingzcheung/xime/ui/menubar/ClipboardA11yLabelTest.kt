package com.kingzcheung.xime.ui.menubar

import com.kingzcheung.xime.clipboard.ClipboardCard
import com.kingzcheung.xime.clipboard.ClipboardImage
import com.kingzcheung.xime.clipboard.ClipboardItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 第二十七版：摸到条目念内容、双击粘贴后播报、收藏先念已收藏、敏感内容不念原文。 */
class ClipboardA11yLabelTest {
    private fun text(value: String, sensitive: Boolean = false) =
        ClipboardCard.Text(ClipboardItem(1, value, sensitive = sensitive))

    @Test fun shortRecordLabelIsItsContent() {
        assertEquals("明天上午十点开会",
            clipboardCardAccessibilityLabel(text("明天上午十点开会"), favorite = false, masked = false))
        assertEquals("已收藏，明天上午十点开会",
            clipboardCardAccessibilityLabel(text("明天上午十点开会"), favorite = true, masked = false))
    }

    @Test fun longRecordLabelIsHeadPlusCount() {
        val long = "长".repeat(300)
        val label = clipboardCardAccessibilityLabel(text(long), favorite = false, masked = false)
        assertTrue(label.endsWith("，共 300 字"))
        assertTrue(label.length < 160)
    }

    @Test fun sensitiveRecordLabelNeverReadsTheSecret() {
        val label = clipboardCardAccessibilityLabel(text("hunter2secret", sensitive = true),
            favorite = true, masked = true)
        assertEquals("已收藏，敏感内容，共 13 字", label)
        assertFalse(label.contains("hunter2"))
    }

    @Test fun imageLabelSaysImageAndFavorite() {
        val image = ClipboardCard.Image(ClipboardImage("content://a", "image/png", 0L))
        assertEquals("图片", clipboardCardAccessibilityLabel(image, favorite = false, masked = false))
        assertEquals("已收藏，图片", clipboardCardAccessibilityLabel(image, favorite = true, masked = false))
        assertEquals("已粘贴图片", clipboardPasteAnnouncement(image, masked = false))
    }

    @Test fun categoryLabelSaysSelectedOnce() {
        // 第三十一版审计：已选中只写进标签一遍，不再同时设 selected 属性让读屏念两遍。
        assertEquals("全部，已选中", clipboardCategoryAccessibilityLabel("全部", isSelected = true))
        assertEquals("收藏", clipboardCategoryAccessibilityLabel("收藏", isSelected = false))
        assertEquals(1, clipboardCategoryAccessibilityLabel("全部", isSelected = true)
            .split("已选中").size - 1)
    }

    @Test fun pasteAnnouncementShortReadsContentLongReadsCount() {
        assertEquals("已粘贴：好的", clipboardPasteAnnouncement("好的"))
        assertEquals("已粘贴 30 字", clipboardPasteAnnouncement("字".repeat(30)))
        assertEquals("已粘贴敏感内容", clipboardPasteAnnouncement("hunter2secret", sensitive = true))
        assertEquals("已粘贴敏感内容",
            clipboardPasteAnnouncement(text("hunter2secret", sensitive = true), masked = true))
    }
}
