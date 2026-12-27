package com.kingzcheung.xime.ui.render

import android.content.ClipData
import android.content.Context
import androidx.compose.runtime.collectAsState
import com.kingzcheung.xime.clipboard.ClipboardManager
import com.kingzcheung.xime.ui.menubar.ConnectedClipboardBoard
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import com.kingzcheung.xime.ui.theme.XimeTheme
import com.kingzcheung.xime.ui.settings.ClipboardGroupSettingsContent
import androidx.compose.ui.test.onNodeWithText
import com.kingzcheung.xime.clipboard.clipboardTabs
import androidx.compose.ui.test.onNodeWithContentDescription
import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.click
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollTo
import com.kingzcheung.xime.clipboard.ClipboardBoardPosition
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kingzcheung.xime.clipboard.ClipboardFilter
import com.kingzcheung.xime.clipboard.ClipboardGroup
import com.kingzcheung.xime.clipboard.ClipboardGroupState
import com.kingzcheung.xime.clipboard.ClipboardItem
import com.kingzcheung.xime.settings.FrostedGlassConfig
import com.kingzcheung.xime.ui.keyboard.KeyboardInputPreferences
import com.kingzcheung.xime.ui.keyboard.LocalKeyboardInputPreferences
import com.kingzcheung.xime.ui.menubar.ClipboardBoardView
import com.kingzcheung.xime.ui.theme.KeyboardThemes
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * 剪贴板面板只剩全部/收藏后的行为：原分组数据算收藏、旧标签位置回落全部、纯时间序、
 * 长按菜单无分组入口、粘贴后重开从头。手机和平板宽度、深浅色、玻璃各一张出图；
 * 记录全是假数据。出图只在设置了环境变量 CYIME_RENDER_OUT=<目录> 时跑（平时跳过 renderGroups）。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w1400dp-h1600dp-hdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ClipboardGroupRenderTest {
    @get:Rule val rule = createAndroidComposeRule<androidx.activity.ComponentActivity>()

    private val phrases = listOf("好的，收到", "我在路上，十分钟到", "麻烦发一下发票抬头", "上海市南京东路100号 3楼")
    private val text = phrases.mapIndexed { i, t -> ClipboardItem(i + 1L, t, timestamp = 100L - i, isPinned = true) } +
        (11L..14L).map { ClipboardItem(it, "最近复制的示例文字 $it", timestamp = 1000 - it) }
    private val pins = (1L..4L).mapTo(mutableSetOf()) { "text:$it" }
    private val groups = ClipboardGroupState(
        groups = listOf(ClipboardGroup("g1", "常用语"), ClipboardGroup("g2", "工作")),
        members = mapOf("text:1" to "g1", "text:2" to "g1", "text:3" to "g2"),
        hidden = setOf(ClipboardFilter.EMAIL),
    )

    /** 第二十七版分组已停用：设置页只剩停用说明，没有拖动排序/改名/删除入口，标签只剩全部/收藏。 */
    @Test fun groupSettingsPageOnlyShowsDiscontinuedNotice() {
        rule.setContent { XimeTheme(darkTheme = true) { ClipboardGroupSettingsContent(onBack = {}) } }
        rule.onNodeWithText("剪贴板分组已停用", substring = true).assertIsDisplayed()
        rule.onNodeWithTag("clipboard-order:TEXT").assertDoesNotExist()
        rule.onNodeWithContentDescription("改名").assertDoesNotExist()
        rule.onNodeWithContentDescription("删除").assertDoesNotExist()
        // 原分组数据还在也不成页：不管存了什么分组，面板标签恒为全部/收藏。
        assertEquals(listOf("ALL", "FAVORITES"), clipboardTabs(groups).map { it.key })
    }

    /** 只剩全部/收藏：存着的原分组和旧分类顺序都不成标签；原分组成员在收藏里，全部里按时间排。 */
    @Test fun boardShowsOnlyAllAndFavoritesTabs() {
        KeyboardThemes.initFromConfig(rule.activity)
        val moved = groups.reordered(listOf("group:g2", "IMAGE", "TEXT", "group:g1"))
        rule.setContent { ClipboardGroupTestBoard(800, text, pins, moved, "ALL") }
        val centers = listOf("ALL", "FAVORITES").map {
            rule.onNodeWithTag("clipboard-filter:$it").fetchSemanticsNode().boundsInRoot.center.x
        }
        assertTrue(centers.zipWithNext().all { (a, b) -> a < b })
        listOf("group:g2", "group:g1", "IMAGE", "TEXT", "UNGROUPED").forEach {
            rule.onNodeWithTag("clipboard-filter:$it").assertDoesNotExist()
        }
        // 全部纯按使用时间：最近复制的 11 在第一行，收藏的 1 不压顶。
        rule.onNodeWithTag("clipboard-card:text:11").assertIsDisplayed()
        rule.onNodeWithTag("clipboard-filter:FAVORITES").performClick()
        // 原分组 g2 的成员 3 在收藏里；没收藏的历史 11 不在。
        rule.onNodeWithTag("clipboard-card:text:3").assertExists()
        rule.onNodeWithTag("clipboard-card:text:11").assertDoesNotExist()
    }

    @Test fun longPressMenuAsksBeforeDeletingOnlyThatRecord() {
        var removed = emptyList<String>()
        rule.setContent { ClipboardGroupTestBoard(360, text, pins, groups, "ALL",
            onPaste = { _, _ -> error("菜单不能触发粘贴") }, remove = { removed = it }) }
        rule.onNodeWithTag("clipboard-card:text:11").performTouchInput { longClick() }
        rule.onNodeWithContentDescription("删除").assertIsDisplayed().performTouchInput { click() }
        assertTrue(removed.isEmpty())
        rule.onNodeWithTag("clipboard-confirm-delete").performTouchInput { click() }
        rule.waitForIdle()
        assertEquals(listOf("text:11"), removed)
    }

    /** 旧版本存下的分组位置恢复时分组标签已不存在：回落全部，原分组成员照样在全部里。 */
    @Test fun restoredGroupTabFallsBackToAll() {
        rule.setContent { ClipboardGroupTestBoard(360, text, pins, groups, null,
            resume = ClipboardBoardPosition("group:g2", false, null, 0, 0, 0)) }
        rule.onNodeWithTag("clipboard-filter:group:g2").assertDoesNotExist()
        rule.onNodeWithTag("clipboard-filter:ALL").assertContentDescriptionEquals("全部，已选中").assertIsDisplayed()
        rule.onNodeWithTag("clipboard-card:text:11").assertIsDisplayed()
        rule.onNodeWithTag("clipboard-filter:FAVORITES").performClick()
        rule.onNodeWithTag("clipboard-card:text:3").assertExists()
        System.getenv("CYIME_RENDER_OUT")?.let { saveBoard(File(it, "clipboard-restored-group.png")) }
    }

    @Test fun longPressMenuDoesNotPasteAndTopBarMultiSelectHidesMoreButton() {
        var pastes = 0
        rule.setContent { ClipboardGroupTestBoard(360, text, pins, groups, "ALL", onPaste = { _, _ -> pastes++ }) }
        // 纯时间序：第一行是最近复制的 11，收藏的 1 不压顶（不在首屏）。
        rule.onNodeWithTag("clipboard-card:text:11").performTouchInput { longClick() }
        // 第40版长按菜单全宽列表只剩收藏/删除/编辑/朗读；分组/分词/翻译/片段已删，
        // 多选不在菜单里（在顶栏原三点位置，菜单盖住时语义节点还在，不能拿文字找它）。
        rule.onNodeWithTag("clipboard-item-favorite").assertExists()
        rule.onNodeWithTag("clipboard-item-group").assertDoesNotExist()
        for (gone in listOf("分词", "翻译", "片段")) rule.onNodeWithContentDescription(gone).assertDoesNotExist()
        // 点菜单外空白关菜单，再点顶栏多选进多选。
        rule.onNodeWithTag("clipboard-item-menu-dismiss").performTouchInput { click(Offset(2f, 210f)) }
        rule.waitForIdle()
        rule.onNodeWithTag("clipboard-item-menu").assertDoesNotExist()
        rule.onNodeWithTag("clipboard-select").performClick()
        rule.onNodeWithTag("clipboard-exit-selection").assertIsDisplayed()
        rule.onNodeWithTag("clipboard-card-more:text:11").assertDoesNotExist()
        rule.onNodeWithTag("clipboard-card:text:11").performClick()
        assertEquals(0, pastes)
    }

    @Test fun systemCopyReachesHistoryAndOrdinaryBoardAfterLeavingAnEmptyFilter() {
        val context = rule.activity
        KeyboardThemes.initFromConfig(context)
        // 前面的测试可能留下绑着旧连接、旧 Context 的单例，它收不到这次的系统复制：前后各丢一次。
        com.kingzcheung.xime.clipboard.ClipboardTestReset.reset()
        val manager = ClipboardManager.getInstance(context)
        try { systemCopyReachesBoard(manager) } finally { com.kingzcheung.xime.clipboard.ClipboardTestReset.reset() }
    }

    private fun systemCopyReachesBoard(manager: ClipboardManager) {
        val context = rule.activity
        val system = context.getSystemService(android.content.ClipboardManager::class.java)
        manager.rememberBoardPosition(ClipboardBoardPosition("IMAGE", false, null, 0, 0, 0))
        val sample = "普通复制示例 1205"
        system.setPrimaryClip(ClipData.newPlainText("test", sample))
        rule.waitUntil(10_000) { manager.clipboardItems.value.any { it.text == sample } }
        assertEquals(sample, manager.getRecentItems().first().text)
        rule.setContent {
            XimeTheme(darkTheme = true) {
                ConnectedClipboardBoard(manager.clipboardItems.collectAsState().value, false, false,
                    onBack = {}, onQuickSend = {}, onSelectText = { _, _ -> }, onRemoveText = {}, onAddQuick = {},
                    onImageSelect = {}, onImageShare = { _, _ -> }, onSystemPaste = {},
                    modifier = Modifier.width(360.dp).height(220.dp))
            }
        }
        rule.onNodeWithTag("clipboard-filter:ALL").assertContentDescriptionEquals("全部，已选中")
        // 整行一个无障碍节点，标签就是内容；行内子文本不单独成节点。
        rule.onNodeWithContentDescription(sample).assertIsDisplayed()
        assertEquals(null, manager.pendingBoardCopy.value)
        System.getenv("CYIME_RENDER_OUT")?.let { saveBoard(File(it, "clipboard-system-copy.png")) }
    }

    /** 旧图片标签位置恢复时回落全部（图片也混在全部里一行一条）；迟到的新复制到了一样在全部第一行定位。 */
    @Test fun freshCopyShowsInAllWhenRestoredImageTabIsGone() {
        val items = mutableStateOf(text)
        val remaining = mutableStateOf<Long?>(2000L)
        rule.setContent {
            ClipboardGroupTestBoard(360, items.value, pins, groups, null,
                resume = ClipboardBoardPosition("IMAGE", false, null, 0, 0, 0),
                newCopyAt = remaining.value, onCopyLocated = { remaining.value = null })
        }
        rule.onNodeWithTag("clipboard-filter:IMAGE").assertDoesNotExist()
        rule.onNodeWithTag("clipboard-filter:ALL").assertContentDescriptionEquals("全部，已选中")
        rule.runOnIdle { items.value = listOf(ClipboardItem(999, "刚复制的普通文字", timestamp = 2000L)) + text }
        rule.onNodeWithTag("clipboard-filter:ALL").assertContentDescriptionEquals("全部，已选中")
        rule.onNodeWithTag("clipboard-card:text:999").assertIsDisplayed()
        assertEquals(null, remaining.value)
        System.getenv("CYIME_RENDER_OUT")?.let { saveBoard(File(it, "clipboard-new-copy.png")) }
    }

    @Test fun userChosenTabWinsOverDelayedCopy() {
        val copyAt = mutableStateOf<Long?>(null)
        rule.setContent {
            ClipboardGroupTestBoard(360, text, pins, groups, null,
                resume = ClipboardBoardPosition("group:g2", false, null, 0, 0, 0), newCopyAt = copyAt.value)
        }
        // 旧分组位置回落全部；用户主动切到收藏后，迟到的普通复制不把人拽回全部。
        rule.onNodeWithTag("clipboard-filter:FAVORITES").assertIsDisplayed().performClick()
        rule.onNodeWithTag("clipboard-filter:FAVORITES").assertContentDescriptionEquals("收藏，已选中")
        rule.runOnIdle { copyAt.value = text.last().timestamp }
        rule.waitForIdle()
        rule.onNodeWithTag("clipboard-filter:FAVORITES").assertContentDescriptionEquals("收藏，已选中")
        rule.onNodeWithTag("clipboard-card:text:14").assertDoesNotExist()
    }

    /**
     * 没粘贴就关：重开恢复到离开的那条（旧锚点照旧）。
     * 粘贴后关（第二十九版新规格）：不再存旧锚点，粘贴的那条按使用时间移到最前，
     * 重开从头看、第一行就是刚粘贴的，不再回到深处原位。
     */
    @Test fun reopenRestoresPlaceUnlessPastedThenStartsAtFirstRow() {
        val history = (1L..380L).map { ClipboardItem(it, "历史消息 $it", timestamp = 1000L - it) }
        val visible = mutableStateOf(true)
        val items = mutableStateOf(history)
        val resume = mutableStateOf<ClipboardBoardPosition?>(null)
        var saved: ClipboardBoardPosition? = null
        var saveCalls = 0
        var paste = ""
        rule.setContent {
            if (visible.value) ClipboardGroupTestBoard(360, items.value, emptySet(), groups, null,
                onPaste = { text, _ -> paste = text; visible.value = false }, resume = resume.value,
                save = { saved = it; saveCalls++ }, list = true, total = 381)
        }
        rule.onNodeWithTag("clipboard-filter:ALL").assertContentDescriptionEquals("全部，已选中")
        rule.onNodeWithTag("clipboard-records").performScrollToIndex(333)
        rule.waitForIdle()
        val key = rule.onNodeWithTag("clipboard-card:text:334")
        key.assertIsDisplayed()
        val top = key.fetchSemanticsNode().boundsInRoot.top
        // 没粘贴关掉：存下深处锚点，重开回到同一条同一位置。
        rule.runOnIdle { visible.value = false }
        rule.waitForIdle()
        assertEquals("ALL", saved?.tabKey)
        assertEquals("text:334", saved?.anchor)
        assertTrue(saved.toString(), (saved?.index ?: 0) >= 300)
        rule.runOnIdle { resume.value = saved; visible.value = true }
        rule.waitForIdle()
        key.assertIsDisplayed()
        assertEquals(top, key.fetchSemanticsNode().boundsInRoot.top, 2f)
        // 粘贴这条后关掉：面板不再存旧锚点（生产里 manager 同时清掉已存位置）。
        val savesBeforePaste = saveCalls
        key.performClick()
        rule.waitForIdle()
        assertEquals("历史消息 334", paste)
        assertEquals(savesBeforePaste, saveCalls)
        // 粘贴置顶后的数据重开：从头看，第一行就是刚粘贴的 334，原来第一条 1 排它下面。
        rule.runOnIdle {
            items.value = history.map { if (it.id == 334L) it.copy(timestamp = 2000L) else it }
            resume.value = null
            visible.value = true
        }
        rule.waitForIdle()
        rule.onNodeWithTag("clipboard-filter:ALL").assertContentDescriptionEquals("全部，已选中")
        key.assertIsDisplayed()
        val first = rule.onNodeWithTag("clipboard-card:text:1")
        first.assertIsDisplayed()
        assertTrue(key.fetchSemanticsNode().boundsInRoot.top < first.fetchSemanticsNode().boundsInRoot.top)
        System.getenv("CYIME_RENDER_OUT")?.let { saveBoard(File(it, "clipboard-reopen.png")) }
    }

    @Test fun renderGroups() {
        val out = System.getenv("CYIME_RENDER_OUT")
        assumeTrue(!out.isNullOrEmpty())
        KeyboardThemes.initFromConfig(ApplicationProvider.getApplicationContext<Context>())
        val frame = mutableIntStateOf(0)
        rule.setContent {
            Column(Modifier.background(Color(0xFF808080)).padding(4.dp)) {
                if (frame.intValue == 0) {
                    for (width in listOf(360, 800)) for (dark in listOf(true, false)) for (glass in listOf(false, true)) {
                        Row(Modifier.padding(vertical = 2.dp)) {
                            Label(width, dark, glass)
                            Board(width, dark, glass, "FAVORITES")
                        }
                    }
                } else {
                    val (dark, glass) = listOf(false to false, true to true)[frame.intValue - 1]
                    Row { Label(360, dark, glass); Board(360, dark, glass, "ALL") }
                }
            }
        }
        rule.waitForIdle()
        File(out!!).mkdirs()
        save(File(out, "clipboard-groups-tabs.png"))
        for (index in 1..2) {
            rule.runOnIdle { frame.intValue = index }
            rule.waitForIdle()
            saveBoard(File(out, "clipboard-all-$index.png"))
            // 纯时间序第一行是最近复制的 11；长按菜单已无分组入口。
            rule.onNodeWithTag("clipboard-card:text:11").performTouchInput { longClick() }
            rule.waitForIdle()
            save(File(out, "clipboard-groups-item-menu-$index.png"))
            rule.onNodeWithTag("clipboard-item-menu-dismiss").performClick()
            rule.waitForIdle()
        }
    }

    /** 常用语入口第二十七版直接落在「收藏」标签：没有分组也不弹新建分组提示，收藏记录照常显示。 */
    @Test fun phrasesOpenFavoritesWithoutGroupsOrCreateNotice() {
        rule.setContent {
            MaterialTheme {
                ClipboardBoardView(text, emptyList(), false, false, pins, false, null,
                    onBack = {}, onQuickSend = {}, onSelectText = { _, _ -> }, onSelectImage = {},
                    onAddQuick = {}, onPinsChange = {}, onRemove = {},
                    onSystemPaste = {}, onShare = { _, _ -> },
                    onAddPinned = {}, onEditText = { _, _, _ -> },
                    groups = ClipboardGroupState(), initialTabKey = "FAVORITES",
                    modifier = Modifier.width(360.dp).height(260.dp))
            }
        }
        rule.waitForIdle()
        rule.onNodeWithTag("clipboard-phrases-no-group").assertDoesNotExist()
        rule.onNodeWithTag("clipboard-phrases-create-group").assertDoesNotExist()
        rule.onNodeWithTag("clipboard-filter:FAVORITES").assertContentDescriptionEquals("收藏，已选中")
        // 收藏的常用语在，普通历史不在这一页。
        rule.onNodeWithTag("clipboard-card:text:1").assertIsDisplayed()
        rule.onNodeWithTag("clipboard-card:text:11").assertDoesNotExist()
    }

    @androidx.compose.runtime.Composable
    private fun Label(width: Int, dark: Boolean, glass: Boolean) =
        Text("${width}dp ${if (dark) "深" else "浅"} ${if (glass) "玻璃" else "实色"}", fontSize = 10.sp,
            color = Color.White, modifier = Modifier.width(90.dp))

    @androidx.compose.runtime.Composable
    private fun Board(width: Int, dark: Boolean, glass: Boolean, tab: String) {
        CompositionLocalProvider(LocalKeyboardInputPreferences provides
            KeyboardInputPreferences(frostedGlass = FrostedGlassConfig.defaults(dark, enabled = glass))) {
            MaterialTheme(colorScheme = if (dark) darkColorScheme() else lightColorScheme()) {
                ClipboardGroupTestBoard(width, text, pins, groups, tab)
            }
        }
    }

    private fun saveBoard(file: File) {
        val bounds = rule.onNodeWithTag("clipboard-board").fetchSemanticsNode().boundsInRoot
        val bitmap = Bitmap.createBitmap(bounds.width.toInt(), bounds.height.toInt(), Bitmap.Config.ARGB_8888)
        rule.runOnIdle {
            rule.activity.window.decorView.draw(android.graphics.Canvas(bitmap).apply {
                translate(-bounds.left, -bounds.top)
            })
        }
        file.parentFile?.mkdirs()
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun save(file: File) {
        // Robolectric 下 captureToImage 等不到 PixelCopy；直接把整个窗口画到位图上。
        val root = rule.activity.window.decorView
        val bitmap = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        rule.runOnIdle { root.draw(android.graphics.Canvas(bitmap)) }
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}

@androidx.compose.runtime.Composable
internal fun ClipboardGroupTestBoard(width: Int, text: List<ClipboardItem>, pins: Set<String>, groups: ClipboardGroupState,
    tab: String?, onPaste: (String, Long) -> Unit = { _, _ -> }, resume: ClipboardBoardPosition? = null,
    save: ((ClipboardBoardPosition) -> Unit)? = null, list: Boolean = false, total: Int = -1,
    newCopyAt: Long? = null, onCopyLocated: (Long) -> Unit = {}, remove: (List<String>) -> Unit = {}) {
    ClipboardBoardView(text, emptyList(), false, false, pins, false, null,
        onBack = {}, onQuickSend = {}, onSelectText = onPaste, onSelectImage = {},
        onAddQuick = {}, onPinsChange = {}, onRemove = { cards -> remove(cards.map { it.key }) },
        onSystemPaste = {}, onShare = { _, _ -> },
        onAddPinned = {}, onEditText = { _, _, _ -> },
        // 同生产路径：不传 onManageGroups，长按菜单里没有分组入口。
        groups = groups, initialTabKey = tab,
        initialPosition = resume, newCopyAt = newCopyAt, onCopyLocated = onCopyLocated,
        onRememberPosition = save, unpinnedTextTotal = total,
        modifier = Modifier.width(width.dp).height(220.dp))
}
