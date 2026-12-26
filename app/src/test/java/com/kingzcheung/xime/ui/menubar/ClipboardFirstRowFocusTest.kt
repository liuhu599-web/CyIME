package com.kingzcheung.xime.ui.menubar

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kingzcheung.xime.clipboard.ClipboardItem
import com.kingzcheung.xime.ui.keyboard.KeyboardInputPreferences
import com.kingzcheung.xime.ui.keyboard.LocalKeyboardInputPreferences
import com.kingzcheung.xime.ui.keyboard.LocalScreenReaderTyping
import com.kingzcheung.xime.ui.theme.KeyboardThemes
import com.kingzcheung.xime.ui.theme.XimeTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** 打开剪贴板自动聚焦的第一行：原生锚点 View 同承焦点、标签、点击，直接激活粘贴。 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w420dp-h800dp-hdpi")
class ClipboardFirstRowFocusTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun firstRowAutoFocusNodeHasLabelAndClick() {
        KeyboardThemes.initFromConfig(rule.activity)
        var selectedText: String? = null
        val items = listOf(
            ClipboardItem(1L, "第一行内容", timestamp = 2000L),
            ClipboardItem(2L, "第二行内容", timestamp = 1000L),
        )
        rule.setContent {
            XimeTheme(darkTheme = false) {
                CompositionLocalProvider(
                    LocalKeyboardInputPreferences provides KeyboardInputPreferences(),
                    LocalScreenReaderTyping provides true,
                ) {
                    Box(Modifier.width(400.dp).height(300.dp)) {
                        ClipboardBoardView(
                            textItems = items, images = emptyList(), initialImages = false,
                            expanded = false, pins = emptySet(), photoAccess = false, failure = null,
                            onBack = {}, onQuickSend = {},
                            onSelectText = { text, _ -> selectedText = text },
                            onSelectImage = {}, onSplit = { _, _ -> }, onAddQuick = {},
                            onPinsChange = {}, onRemove = {}, onPhotoAccess = {}, onPick = {},
                            onSystemPaste = {}, onShare = { _, _ -> }, onPullRemote = null,
                        )
                    }
                }
            }
        }
        rule.waitForIdle()
        // 第一行盖原生锚点：真实 View 带标签、可点击可长按，请求读屏焦点目标就是它。
        fun findAnchor(view: android.view.View): ClipboardFocusAnchorView? {
            if (view is ClipboardFocusAnchorView) return view
            if (view is android.view.ViewGroup) {
                for (i in 0 until view.childCount) findAnchor(view.getChildAt(i))?.let { return it }
            }
            return null
        }
        val anchor = findAnchor(rule.activity.window.decorView)
        assertTrue("第一行原生焦点锚点应存在", anchor != null)
        anchor!!
        assertTrue(anchor.contentDescription.toString().contains("第一行内容"))
        assertTrue(anchor.isClickable)
        assertTrue(anchor.isLongClickable)
        assertTrue(anchor.isFocusable)
        val info = anchor.createAccessibilityNodeInfo()
        assertTrue(info.isClickable)
        assertTrue(info.actionList.any {
            it.id == android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK })
        // 真机读屏开着时无障碍服务已启用；Robolectric 默认关，先打开再验动作。
        val am = rule.activity.getSystemService(android.content.Context.ACCESSIBILITY_SERVICE)
            as android.view.accessibility.AccessibilityManager
        org.robolectric.Shadows.shadowOf(am).setEnabled(true)
        org.robolectric.Shadows.shadowOf(am).setTouchExplorationEnabled(true)
        // 锚点自己请求无障碍焦点：动作被接受且置 accessibilityFocused。
        val acted = anchor.performAccessibilityAction(
            android.view.accessibility.AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null)
        assertTrue(acted)
        assertTrue(anchor.isAccessibilityFocused)
        // 双击等价路径：锚点点击直接粘贴第一行。
        assertTrue(anchor.performClick())
        assertEquals("第一行内容", selectedText)
    }

    @Test fun menuFirstItemAnchorHasLabelClickAndFocus() {
        KeyboardThemes.initFromConfig(rule.activity)
        var clicked = false
        rule.setContent {
            XimeTheme(darkTheme = false) {
                CompositionLocalProvider(
                    LocalKeyboardInputPreferences provides KeyboardInputPreferences(),
                    LocalScreenReaderTyping provides true,
                ) {
                    Box(Modifier.width(400.dp).height(300.dp)) {
                        LongPressMenuOverlay(
                            anchor = androidx.compose.ui.geometry.Rect(0f, 0f, 100f, 50f),
                            occupiedBounds = emptyList(),
                            onDismiss = {},
                            menuItems = listOf(
                                LongPressMenuEntry(null, "收藏") { clicked = true },
                                LongPressMenuEntry(null, "删除") {},
                            ),
                            announceOpen = "菜单已打开，第一项：收藏",
                            focusFirst = true,
                        )
                    }
                }
            }
        }
        rule.waitForIdle()
        fun findAnchors(view: android.view.View, out: MutableList<ClipboardFocusAnchorView>) {
            if (view is ClipboardFocusAnchorView) out.add(view)
            if (view is android.view.ViewGroup) {
                for (i in 0 until view.childCount) findAnchors(view.getChildAt(i), out)
            }
        }
        val anchors = mutableListOf<ClipboardFocusAnchorView>()
        findAnchors(rule.activity.window.decorView, anchors)
        val anchor = anchors.firstOrNull { it.contentDescription.toString().contains("收藏") }
        assertTrue("菜单第一项原生锚点应存在", anchor != null)
        anchor!!
        assertTrue(anchor.isClickable)
        val am = rule.activity.getSystemService(android.content.Context.ACCESSIBILITY_SERVICE)
            as android.view.accessibility.AccessibilityManager
        org.robolectric.Shadows.shadowOf(am).setEnabled(true)
        org.robolectric.Shadows.shadowOf(am).setTouchExplorationEnabled(true)
        assertTrue(anchor.performAccessibilityAction(
            android.view.accessibility.AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null))
        assertTrue(anchor.isAccessibilityFocused)
        assertTrue(anchor.performClick())
        assertTrue(clicked)
    }
}
