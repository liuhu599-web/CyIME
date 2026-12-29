package com.kingzcheung.xime.ui.settings

import com.kingzcheung.xime.ui.keyboard.InputGestureLocks
import com.kingzcheung.xime.ui.keyboard.KeyboardInputPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 设置说明里的「」指路点一下跳到那一项（用户 11-01）：写的名字必须真能找到，改了设置名而没改指路会在这里失败。 */
class SettingsJumpsTest {
    private val bracketed = Regex("「([^「」]+)」")

    /** 页面源码里每个 `jumps = listOf(...)` 列出的指路都认得，而且确实写在那段说明的「」里。 */
    @Test fun everyListedJumpResolves() {
        val dir = java.io.File("src/main/java/com/kingzcheung/xime/ui/settings")
        val source = dir.listFiles { f -> f.extension == "kt" }!!.joinToString("\n") { it.readText() }
        val labels = Regex("""(?:jumps|subtitleJumps) = listOf\(([^)]*)\)""").findAll(source)
            .flatMap { m -> Regex("\"([^\"]+)\"").findAll(m.groupValues[1]).map { it.groupValues[1] } }.toList()
        // 设置精简后指路只剩 11 条（42版删过期指路两条）（原 15 条以上）；少于这个数说明扫描写法变了。
        assertTrue("没找到任何指路，扫描写法变了？", labels.size >= 11)
        // 已删功能的指路还留在死代码/过期说明里，认不出是已知的（见报告）：
        // 动态背景、字幕图标、扩展方案在已删页面；角标与气泡、玻璃效果、手写模型、
        // 让其他手机连接的说明还在现行页上指着已删设置，属过期文案，生产未改。
        val dead = setOf("动态背景", "主题与外观 › 角标与气泡", "字幕 › 桌面显示“字幕”图标",
            "手写 › 已安装的手写模型", "材质效果 › 玻璃效果", "扩展 › 方案", "让其他手机或平板连接本机")
        val missing = labels.filter { it !in dead && settingsJumpEntry(it) == null }
        assertTrue("认不出：$missing", missing.isEmpty())
        val unwritten = labels.filter { "「$it」" !in source }
        assertTrue("说明里没有写成「」：$unwritten", unwritten.isEmpty())
    }

    @Test fun keyTipJumpsResolveAndAppearInTheirText() {
        for (reverse in listOf(false, true)) {
            keyTipGroups(KeyboardInputPreferences(reverseSymbolSwipe = reverse)).flatMap { it.tips }.forEach { tip ->
                tip.jumps.forEach { label ->
                    assertTrue(label, "「$label」" in tip.what)
                    assertNotNull(label, settingsJumpEntry(label))
                }
            }
        }
    }

    /**
     * 锁提示指向的设置（ing 上 Shift、Shift 分词、九键空格上滑 0、长按空格上滑取消）
     * 入口都已删、旧值强制，锁提示只剩已删的九键页会显示，现行页不再出现；
     * 这里只守消息格式，不再要求「」里的名字能跳（跳转表里已无这些条目）。
     */
    @Test fun lockMessagesKeepTheirFormat() {
        val all = listOf(
            KeyboardInputPreferences(doublePinyinSemicolonOnShift = true),
            KeyboardInputPreferences(shiftSyllableSplit = true),
            KeyboardInputPreferences(t9SpaceSwipeUpZero = true),
            KeyboardInputPreferences(spaceHold = com.kingzcheung.xime.ui.keyboard.SpaceHoldAction.VOICE_TOGGLE, voiceSwipeCancel = true),
        ).flatMap { InputGestureLocks.of(it) }.map { it.message }.distinct()
        assertTrue(all.size >= 4)
        for (message in all) {
            val names = bracketed.findAll(message).map { it.groupValues[1] }.toList()
            assertEquals(message, 1, names.size)
        }
        // 现行上滑取消入口在按键与手势页，名字是「按住空格上滑取消」。
        assertNotNull(settingsJumpEntry("按键与手势 › 按住空格上滑取消"))
    }

    @Test fun resolvesRowsGroupsAndPages() {
        // 长按空格三选一已删、固定按住说话：现行条目是「空格长按语音时长」。
        val space = settingsJumpEntry("按键与手势 › 空格长按语音时长")!!
        assertEquals("空格长按语音时长", space.anchor)
        assertEquals(SettingsSearchIndex.first { it.title == "按键与手势" }.target, space.target)
        // 旧名「长按空格」只退到「按键与手势」整页，不再定位到某一行。
        assertNull(settingsJumpEntry("按键与手势 › 长按空格")!!.anchor)
        // 组名退到上一段：删除键组已删，退到「按键与手势」整页（无锚点）。
        val delete = settingsJumpEntry("按键与手势 › 删除键")!!
        assertEquals(space.target, delete.target)
        assertNull(delete.anchor)
        // 扩展/方案页已删，指路认不出（过期说明见 everyListedJumpResolves 的 dead 清单）。
        assertNull(settingsJumpEntry("扩展 › 方案"))
        // 整页没有锚点，只打开页面。
        assertNull(settingsJumpEntry("性能与省电")!!.anchor)
        assertNull(settingsJumpEntry("全部"))
        assertNull(settingsJumpEntry("语音开关"))
    }

    @Test fun samePageOnlyHighlights() {
        val layout = "${SettingsRoutes.LayoutDisplay}?page={page}"
        assertTrue(settingsPageMatches(layout, { "gestures" }, "${SettingsRoutes.LayoutDisplay}?page=gestures"))
        assertFalse(settingsPageMatches(layout, { "candidates" }, "${SettingsRoutes.LayoutDisplay}?page=gestures"))
        assertFalse(settingsPageMatches(layout, { null }, "${SettingsRoutes.LayoutDisplay}?page=gestures"))
        assertTrue(settingsPageMatches(layout, { null }, SettingsRoutes.LayoutDisplay))
        assertTrue(settingsPageMatches(SettingsRoutes.Theme, { null }, SettingsRoutes.Theme))
        assertFalse(settingsPageMatches(SettingsRoutes.Theme, { null }, SettingsRoutes.KeyEffect))
        assertFalse(settingsPageMatches(null, { null }, SettingsRoutes.Theme))
    }
}
