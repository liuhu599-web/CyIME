package com.kingzcheung.xime.ui.common

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kingzcheung.xime.ui.keyboard.OptionMenuCard
import com.kingzcheung.xime.ui.menubar.LongPressMenuOverlay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 菜单行只留 contentDescription 一份（第三十版）：子 Text 清语义、不设同名 onClickLabel，
 * 否则 mergeDescendants 合并后天坦读屏把菜单名念两遍（带 onClickLabel 三遍）。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w420dp-h800dp-hdpi")
class MenuRowSemanticsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun compactMenuRowSpeaksLabelAndSupportingTextOnce() {
        var clicks = 0
        rule.setContent {
            MaterialTheme {
                CompactMenuRow(label = "删除", supportingText = "删掉这条记录",
                    onClick = { clicks++ }, modifier = Modifier.testTag("menu-row"))
            }
        }
        rule.onAllNodesWithContentDescription("删除，删掉这条记录").assertCountEquals(1)
        rule.onAllNodesWithText("删除").assertCountEquals(0)
        rule.onAllNodesWithText("删掉这条记录").assertCountEquals(0)
        val node = rule.onNodeWithTag("menu-row").fetchSemanticsNode()
        assertEquals(Role.Button, node.config[SemanticsProperties.Role])
        assertNull(node.config[SemanticsActions.OnClick].label)
        rule.onNodeWithTag("menu-row").performClick()
        assertEquals(1, clicks)
    }

    @Test fun disabledMenuRowLabelSaysStopped() {
        // 第三十一版审计：禁用菜单行标签带「已停用」，可用行不带；带说明文字时停用放最后。
        assertEquals("多选，已停用", compactMenuRowAccessibilityLabel("多选", null, enabled = false))
        assertEquals("多选", compactMenuRowAccessibilityLabel("多选", null, enabled = true))
        assertEquals("删除，删掉这条记录，已停用",
            compactMenuRowAccessibilityLabel("删除", "删掉这条记录", enabled = false))
        rule.setContent {
            MaterialTheme {
                CompactMenuRow(label = "多选", enabled = false,
                    onClick = {}, modifier = Modifier.testTag("menu-disabled"))
            }
        }
        rule.onAllNodesWithContentDescription("多选，已停用").assertCountEquals(1)
        rule.onAllNodesWithContentDescription("多选").assertCountEquals(0)
        rule.onAllNodesWithText("多选").assertCountEquals(0)
    }

    @Test fun longPressMenuRowSpeaksLabelOnceWithoutClickLabel() {
        var clicks = 0
        rule.setContent {
            MaterialTheme {
                Box(Modifier.requiredSize(400.dp, 300.dp)) {
                    LongPressMenuOverlay(Rect(10f, 10f, 110f, 60f), emptyList(), onDismiss = {},
                        menuItems = listOf(
                            CompactActionMenuEntry(null, "收藏", tag = "menu-favorite") { clicks++ },
                            CompactActionMenuEntry(null, "删除", tag = "menu-delete") {},
                            CompactActionMenuEntry(null, "多选", enabled = false, tag = "menu-select") {},
                        ))
                }
            }
        }
        rule.onAllNodesWithContentDescription("删除").assertCountEquals(1)
        // 长按菜单的禁用行同样带「已停用」。
        rule.onAllNodesWithContentDescription("多选，已停用").assertCountEquals(1)
        rule.onAllNodesWithText("删除").assertCountEquals(0)
        rule.onAllNodesWithText("收藏").assertCountEquals(0)
        val node = rule.onNodeWithTag("menu-delete").fetchSemanticsNode()
        assertEquals(Role.Button, node.config[SemanticsProperties.Role])
        assertNull(node.config[SemanticsActions.OnClick].label)
        rule.onNodeWithTag("menu-favorite").performClick()
        assertEquals(1, clicks)
    }

    @Test fun optionMenuRowSpeaksChoiceOnce() {
        rule.setContent {
            MaterialTheme {
                OptionMenuCard(title = "源语言", options = listOf("中文", "英文"),
                    selected = "中文", onChoose = {})
            }
        }
        rule.onAllNodesWithContentDescription("选择中文").assertCountEquals(1)
        rule.onAllNodesWithText("中文").assertCountEquals(0)
        rule.onAllNodesWithText("英文").assertCountEquals(0)
        // 标题不是行名，照常念。
        rule.onAllNodesWithText("源语言").assertCountEquals(1)
    }
}
