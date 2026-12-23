package com.kingzcheung.xime.ui.settings

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.twotone.ContentPaste
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import com.kingzcheung.xime.ui.i18n.Text
import androidx.compose.material3.Scaffold
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.kingzcheung.xime.clipboard.CLIPBOARD_SHOW_IN_BAR_KEY
import com.kingzcheung.xime.clipboard.clipboardShowsInCandidateBar
import com.kingzcheung.xime.ui.menubar.CLIPBOARD_CARD_TEXT_SIZE_CHOICES
import com.kingzcheung.xime.ui.menubar.CLIPBOARD_CARD_TEXT_SIZE_KEY
import com.kingzcheung.xime.ui.menubar.CLIPBOARD_CLOSE_AFTER_PASTE_KEY
import com.kingzcheung.xime.ui.menubar.clipboardCardTextPercent
import com.kingzcheung.xime.ui.menubar.clipboardClosesAfterPaste

/**
 * 设置 › 剪贴板（第二十七版精简，用户定）。
 *
 * 只留：文字大小、候选栏显示刚复制的内容、上屏后自动关闭剪贴板、数量上限、保留时间、
 * 验证码自动获取、通知读取权限、导出/导入剪贴板。
 * 删掉的入口（实时预览、排列、列表文字预览、最近图片、退格不删建议条、粘贴后移到最前开关、
 * 记录片段开关、图片占用上限、按类型清空、记录密码等敏感内容、验证码发到其他设备、
 * 剪贴板同步、导出 Markdown、自建分组）的旧值都在各自读取处强制成固定值，见各读取函数注释；
 * 其中粘贴后移到最前、记录片段是功能固定开，敏感内容、同步、最近图片是固定关。
 * 面板分类只剩「全部」「收藏」两个标签，记录一条不删。
 *
 * [onNavigateToGroups] / [onNavigateToSync] 只为兼容现有路由调用保留，本页不再有这两个入口。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ClipboardPanelSettingsContent(
    onBack: () -> Unit,
    @Suppress("UNUSED_PARAMETER") onNavigateToGroups: () -> Unit = {},
    @Suppress("UNUSED_PARAMETER") onNavigateToSync: () -> Unit = {},
) {
    Scaffold(
        containerColor = MaterialTheme.colorScheme.surface,
        topBar = {
            TopAppBar(
                title = { Text("剪贴板") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    titleContentColor = MaterialTheme.colorScheme.onSurface
                ),
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp).settingsVerticalScroll(),
            verticalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            ClipboardTextSizeSetting()
            ClipboardPasteSettings()
            ClipboardHistoryLimitsSetting()
            SettingsSection(title = "隐私", content = {
                VerificationCodeSettings(inSection = false)
            })
            SettingsSection(title = "导出与导入", content = {
                ClipboardExportSetting()
                SettingsRowDivider()
                ClipboardImportSetting()
            })
            Spacer(Modifier.height(8.dp))
        }
    }
}

/** 文字大小四档单选（原滑杆改分段按钮，读屏逐档念、双击选）。只放大剪贴板卡片里的字。 */
@Composable
private fun ClipboardTextSizeSetting() {
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("clipboard_board", Context.MODE_PRIVATE) }
    var textPercent by remember { mutableStateOf(clipboardCardTextPercent(prefs.getInt(CLIPBOARD_CARD_TEXT_SIZE_KEY, 100))) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        textPercent = clipboardCardTextPercent(prefs.getInt(CLIPBOARD_CARD_TEXT_SIZE_KEY, 100))
    }
    SettingsSection(title = "外观", searchKey = "剪贴板外观", content = {
        SettingsChoiceRow("文字大小", "只改剪贴板里的字，候选和按键不变") {
            SettingsSegmented(
                CLIPBOARD_CARD_TEXT_SIZE_CHOICES,
                textPercent,
                { when (it) { 100 -> "标准"; 115 -> "较大"; 130 -> "大"; else -> "特大" } },
                "clipboard-card-text",
            ) {
                textPercent = it
                prefs.edit().putInt(CLIPBOARD_CARD_TEXT_SIZE_KEY, it).apply()
            }
        }
    })
}

@Composable
private fun ClipboardPasteSettings() {
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("clipboard_board", Context.MODE_PRIVATE) }
    var closeAfterPaste by remember { mutableStateOf(clipboardClosesAfterPaste(prefs)) }
    var showInBar by remember { mutableStateOf(clipboardShowsInCandidateBar(context)) }
    SettingsSection(title = "粘贴", content = {
        SettingsToggleItem(
            icon = Icons.TwoTone.ContentPaste,
            title = "候选栏显示刚复制的内容",
            subtitle = "复制后打开键盘，候选栏先给出这条",
            checked = showInBar,
            onCheckedChange = {
                showInBar = it
                prefs.edit().putBoolean(CLIPBOARD_SHOW_IN_BAR_KEY, it).apply()
            },
        )
        SettingsRowDivider()
        SettingsToggleItem(
            icon = Icons.TwoTone.ContentPaste,
            title = "上屏后自动关闭剪贴板",
            subtitle = "关掉后可以连续粘贴多条；粘贴过的那条会移到最前面",
            checked = closeAfterPaste,
            onCheckedChange = {
                closeAfterPaste = it
                prefs.edit().putBoolean(CLIPBOARD_CLOSE_AFTER_PASTE_KEY, it).apply()
            },
        )
    })
}
