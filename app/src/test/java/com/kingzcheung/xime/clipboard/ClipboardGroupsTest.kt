package com.kingzcheung.xime.clipboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ClipboardGroupsTest {
    private val phrases = ClipboardGroup("g1", "常用语")
    private val work = ClipboardGroup("g2", "工作")
    private val state = ClipboardGroupState(listOf(phrases, work), mapOf("text:1" to "g1", "image:content://a" to "g2"))
    private fun text(id: Long, value: String) = ClipboardCard.Text(ClipboardItem(id, value))

    @Test fun onlyAllAndFavoritesTabsRemainAndGroupDataIsKept() {
        // 第二十七版：分类只剩全部/收藏；原分组数据不删，成员标记照旧。
        assertEquals(listOf("ALL", "FAVORITES"), clipboardTabs(state).map { it.key })
        assertEquals(listOf("全部", "收藏"), clipboardTabs(state).map { it.label })
        assertEquals(listOf("ALL", "FAVORITES"),
            clipboardTabs(state.withHidden(ClipboardFilter.EMAIL, true)).map { it.key })
        assertEquals(mapOf("text:1" to "g1", "image:content://a" to "g2"), state.members)
        // 收藏 = 固定 + 原分组成员 + 常用语；全部 = 所有记录。
        val favorites = ClipboardTab.Category(ClipboardFilter.FAVORITES)
        val all = ClipboardTab.Category(ClipboardFilter.ALL)
        assertTrue(clipboardMatches(text(1, "好的"), favorites, state))
        assertTrue(clipboardMatches(ClipboardCard.Image(ClipboardImage("content://a", "image/png", 0L)), favorites, state))
        assertTrue(clipboardMatches(text(9, "固定"), favorites, state, pins = setOf("text:9")))
        assertTrue(clipboardMatches(
            ClipboardCard.Text(ClipboardItem(8, "常用", isPinned = true)), favorites, state))
        assertFalse(clipboardMatches(text(2, "普通历史"), favorites, state))
        assertTrue(clipboardMatches(text(2, "普通历史"), all, state))
    }

    @Test fun aGroupKeepsTheOrderItsRecordsWereDraggedTo() {
        val grouped = state.assigned(listOf("text:2", "text:3", "text:4"), "g1")
        // Never sorted: newest first, as before.
        val shown = listOf(text(4, "d"), text(3, "c"), text(2, "b"), text(1, "a"))
        assertEquals(shown, grouped.inRecordOrder("g1", shown))
        val sorted = grouped.withRecordOrder("g1", listOf("text:1", "text:3", "text:2", "text:4", "image:content://a"))
        // Another group's record is not kept in this group's order.
        assertEquals(listOf("text:1", "text:3", "text:2", "text:4"), sorted.recordOrder["g1"])
        assertEquals(listOf("text:1", "text:3", "text:2", "text:4"), sorted.inRecordOrder("g1", shown).map { it.key })
        // A record put in since comes first; one taken out leaves the order.
        val later = sorted.assigned(listOf("text:5"), "g1").assigned(listOf("text:3"), null)
        assertEquals(listOf("text:1", "text:2", "text:4"), later.recordOrder["g1"])
        assertEquals(listOf("text:5", "text:1", "text:2", "text:4"),
            later.inRecordOrder("g1", listOf(text(5, "e"), text(4, "d"), text(2, "b"), text(1, "a"))).map { it.key })
        // Deleting the group drops its order; the order survives a save and reload.
        assertNull(later.withoutGroup("g1").recordOrder["g1"])
        val saved = ClipboardGroupCodec.encodeRecordOrder(later.recordOrder)
        assertEquals(later.recordOrder, ClipboardGroupCodec.decodeRecordOrder(saved, listOf(phrases, work)))
        assertTrue(ClipboardGroupCodec.decodeRecordOrder(saved, listOf(work)).isEmpty())
        assertTrue(ClipboardGroupCodec.decodeRecordOrder(null, listOf(phrases)).isEmpty())
    }

    @Test fun aGroupTabShowsOnlyItsRecords() {
        val tab = ClipboardTab.Group(phrases)
        assertTrue(clipboardMatches(text(1, "好的"), tab, state))
        assertFalse(clipboardMatches(text(2, "好的"), tab, state))
        assertFalse(clipboardMatches(ClipboardCard.Image(ClipboardImage("content://b", "image/png", 0L)), tab, state))
        // Built-in categories still match by content, groups or not.
        assertTrue(clipboardMatches(text(1, "https://example.com"), ClipboardTab.Category(ClipboardFilter.LINK), state))
    }

    @Test fun ungroupedTracksMembershipForTextAndImagesWithoutChangingAll() {
        val filter = ClipboardTab.Category(ClipboardFilter.UNGROUPED)
        val all = ClipboardTab.Category(ClipboardFilter.ALL)
        val picture = ClipboardCard.Image(ClipboardImage("content://a", "image/png", 0L))
        val pinned = ClipboardCard.Text(ClipboardItem(9, "常用", isPinned = true))
        // 未分类标签已删，只剩全部/收藏；成员判断本身保留（收藏口径用）。
        assertFalse(filter in clipboardTabs(ClipboardGroupState()))
        assertFalse(filter in clipboardTabs(state))
        assertTrue(clipboardMatches(pinned, filter, state))
        for (card in listOf(text(1, "好的"), picture)) {
            assertTrue(clipboardMatches(card, all, state))
            assertFalse(clipboardMatches(card, filter, state))
            assertTrue(clipboardMatches(card, filter, state.assigned(listOf(card.key), null)))
        }
    }

    @Test fun mixedOrderDataSurvivesButTabsStayAllAndFavorites() {
        val moved = state.reordered(listOf("ALL", "group:g2", "IMAGE", "group:g2", "missing", "group:g1"))
        assertEquals(listOf("ALL", "FAVORITES"), clipboardTabs(moved).map { it.key })
        assertEquals(listOf(work, phrases), moved.groups)
        assertEquals(state.members, moved.members)
        val changed = moved.withoutGroup("g1").withGroup(ClipboardGroup("g3", "家人"))
        assertFalse("group:g1" in changed.tabOrder)
        assertEquals(listOf("ALL", "FAVORITES"), clipboardTabs(changed).map { it.key })
        assertEquals("g2", changed.members["image:content://a"])
    }

    @Test fun swipeAndResolveOnlyCrossBetweenAllAndFavorites() {
        val tabs = clipboardTabs(state)
        val all = ClipboardTab.Category(ClipboardFilter.ALL)
        val favorites = ClipboardTab.Category(ClipboardFilter.FAVORITES)
        assertEquals("FAVORITES", tabs.afterSwipe(all, 1).key)
        assertEquals("FAVORITES", tabs.afterSwipe(favorites, 1).key)
        assertEquals("ALL", tabs.afterSwipe(favorites, -1).key)
        assertEquals("ALL", tabs.afterSwipe(all, -1).key)
        // 旧分类/分组 tabKey 不再存在，落回全部。
        assertEquals("ALL", tabs.resolve(ClipboardTab.Category(ClipboardFilter.IMAGE)).key)
        assertEquals("ALL", tabs.resolve(ClipboardTab.Group(work)).key)
        assertEquals("FAVORITES", tabs.resolve(favorites).key)
    }

    @Test fun oneGroupPerRecordAndDeletingAGroupKeepsNothingBehind() {
        val moved = state.assigned(listOf("text:1"), "g2")
        assertEquals("g2", moved.members["text:1"])
        assertNull(state.assigned(listOf("text:1"), null).members["text:1"])
        // A group that does not exist (deleted meanwhile) takes the record out instead.
        assertNull(state.assigned(listOf("text:1"), "gone").members["text:1"])
        val deleted = state.withoutGroup("g1")
        assertEquals(listOf(work), deleted.groups)
        assertEquals(mapOf("image:content://a" to "g2"), deleted.members)
        assertEquals(1, state.count("g1"))
    }

    @Test fun namesAreCheckedAgainstGroupsAndCategories() {
        assertNotNull(clipboardGroupNameError("  ", state.groups))
        assertNotNull(clipboardGroupNameError("地址", state.groups))
        assertNotNull(clipboardGroupNameError("常用语", state.groups))
        assertNull(clipboardGroupNameError("常用语", state.groups, renaming = "g1"))
        assertNull(clipboardGroupNameError(" 家人 ", state.groups))
        assertNotNull(clipboardGroupNameError("一二三四五六七八九十一", state.groups))
        assertEquals("家人", cleanClipboardGroupName("\t家人\n"))
    }

    @Test fun preferencesRoundTrip() {
        val groups = ClipboardGroupCodec.decodeGroups(ClipboardGroupCodec.encodeGroups(state.groups))
        assertEquals(state.groups, groups)
        assertEquals(state.members, ClipboardGroupCodec.decodeMembers(ClipboardGroupCodec.encodeMembers(state.members), groups))
        // Members of a group no longer listed, and broken lines, are dropped.
        assertEquals(mapOf("text:1" to "g1"),
            ClipboardGroupCodec.decodeMembers(setOf("g1\ttext:1", "g9\ttext:2", "broken", "g1\t"), listOf(phrases)))
        assertEquals(setOf(ClipboardFilter.LINK), ClipboardGroupCodec.decodeHidden(setOf("LINK", "ALL", "NOPE")))
        assertTrue(ClipboardGroupCodec.decodeGroups(null).isEmpty())
    }
}
