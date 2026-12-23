package com.kingzcheung.xime.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import com.kingzcheung.xime.ui.i18n.Text
import androidx.compose.material3.Scaffold
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * 「剪贴板分组」第二十七版已删（用户定：分类只留「全部」和「收藏」）：
 * 自带分类标签、自建分组入口、分类开关、拖动排序都不再出现，自动分类判断不再跑。
 * 原分组数据没有删：原分组里的记录照旧保留在「全部」里，也算收藏、出现在「收藏」里，
 * 条数不动。这一页只剩停用说明，防旧搜索词条/路由跳进来时无处可去；
 * 路由与搜索索引在共用文件里，由父级统一清理。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ClipboardGroupSettingsContent(onBack: () -> Unit) {
    Scaffold(
        containerColor = MaterialTheme.colorScheme.surface,
        topBar = {
            TopAppBar(
                title = { Text("剪贴板分组") },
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
            modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp)
                .settingsVerticalScroll(),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            SettingsSection(title = "剪贴板分组", content = {
                Text(
                    "剪贴板分组已停用。面板顶上只剩「全部」和「收藏」两个标签：" +
                        "所有记录都在「全部」里，固定和原来分组里的记录在「收藏」里，一条没有删。",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(16.dp),
                )
            })
        }
    }
}
