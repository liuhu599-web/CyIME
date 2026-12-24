package com.kingzcheung.xime.ui.settings

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.kingzcheung.xime.ui.common.menuSwipeBack

data class SettingsNavigationRequest(val route: String, val id: Int)

@Composable
fun SettingsScreen(
    initialRoute: String? = null,
    initialPluginId: String? = null,
    initialPluginSettings: Boolean = false,
    onThemeChanged: () -> Unit = {},
    onWizardBack: () -> Unit = {},
    navigationRequest: SettingsNavigationRequest? = null,
) {
    val navController = rememberNavController()
    val startDestination = if (initialRoute == "manage_dict") SettingsRoutes.Dictionary
    else if (initialRoute == "schema") SettingsRoutes.Schema
    else SettingsRoutes.Main

    // Shortcuts enter the existing settings graph with Main underneath, so Back
    // works exactly as it does when the page is opened from the settings home.
    LaunchedEffect(initialRoute) {
        // 键盘提示「缺手写模型」发的是 model_management，冷启动时也要落到模型页（以前只在设置已打开时才认）。
        val route = if (initialRoute == "model_management") SettingsRoutes.ModelLocal else initialRoute
        // 起始页已处理的几个之外，图里有的页面都可直接进（键盘菜单长按跳到对应设置）；不认识的留在首页。
        // 第二十七版：扩展/插件/模型市场路由已删，open_fragment 带这些旧路由一律留在首页，不再进下载页。
        if (route != null && !isBlockedSettingsRoute(route) &&
            route !in setOf(SettingsRoutes.Main, "manage_dict", SettingsRoutes.Schema)) {
            runCatching { navController.navigate(route) { launchSingleTop = true } }
        }
    }

    // 第二十七版：open_plugin_id 深链不再进任何插件页（插件已停用，路由已删）；参数保留兼容旧 Intent。
    @Suppress("UNUSED_EXPRESSION") initialPluginId
    @Suppress("UNUSED_EXPRESSION") initialPluginSettings

    LaunchedEffect(navigationRequest) {
        val request = navigationRequest ?: return@LaunchedEffect
        val destination = when {
            request.route == "manage_dict" -> SettingsRoutes.Dictionary
            request.route == "model_management" -> SettingsRoutes.ModelLocal
            isBlockedSettingsRoute(request.route) -> SettingsRoutes.Main
            else -> request.route
        }
        if (destination == SettingsRoutes.Main) {
            // 冷启动直接进了方案、插件、词库时起始页不是首页：换成首页，不停在那一页。
            if (navController.graph.startDestinationRoute == SettingsRoutes.Main) {
                navController.popBackStack(navController.graph.startDestinationId, inclusive = false)
            } else runCatching {
                navController.navigate(SettingsRoutes.Main) {
                    popUpTo(navController.graph.id) { inclusive = true }
                    launchSingleTop = true
                }
            }
        } else if (navController.currentDestination?.route != destination) {
            runCatching {
                navController.navigate(destination) {
                    popUpTo(navController.graph.startDestinationId) { inclusive = false }
                    launchSingleTop = true
                }
            }
        }
    }
    
    val motion = rememberSettingsMotionEnabled()
    val entry by navController.currentBackStackEntryAsState()
    val back = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
    val context = androidx.compose.ui.platform.LocalContext.current
    // 说明里的「」指路：按内部跳转表亮那一项；已经在那一页就只滚过去高亮，不再压一层。
    val jump: (SettingsSearchEntry) -> Unit = { target ->
        SettingsSearchFocus.open(target)
        val current = navController.currentBackStackEntry
        if (isBlockedSettingsRoute(target.target)) {
            // 已删页（含布局管理）指路不进，留在当前页。
        } else if (isKeyEditorTarget(target.target)) {
            openKeyEditorTarget(context, target.target)
        } else if (!isBlockedSettingsRoute(target.target) &&
            !settingsPageMatches(current?.destination?.route, { current?.arguments?.getString(it) }, target.target)) {
            runCatching { navController.navigate(target.target) }
        }
    }
    androidx.compose.runtime.CompositionLocalProvider(LocalSettingsJump provides jump) {
    NavHost(
        navController = navController,
        startDestination = startDestination,
        modifier = Modifier.menuSwipeBack(entry, if (back != null && entry != null && entry?.destination?.route != SettingsRoutes.Main) {
            { if (back.hasEnabledCallbacks()) back.onBackPressed() }
        } else null),
        enterTransition = { if (motion) SettingsPageMotion.enter else EnterTransition.None },
        exitTransition = { if (motion) SettingsPageMotion.exit else ExitTransition.None },
        popEnterTransition = { if (motion) SettingsPageMotion.popEnter else EnterTransition.None },
        popExitTransition = { if (motion) SettingsPageMotion.popExit else ExitTransition.None },
    ) {
        composable(SettingsRoutes.Main) {
            androidx.compose.runtime.CompositionLocalProvider(LocalSettingsSearchAnchors provides false) {
                SettingsMainContent(
                    onNavigateToLanguages = { navController.navigate("languages") },
                    onNavigateToSchema = { navController.navigate(SettingsRoutes.Schema) },
                    onNavigateToMarket = {}, // 第二十七版扩展页已删
                    onNavigateToTheme = { navController.navigate(SettingsRoutes.Theme) },
                    onNavigateToKeyEffect = { navController.navigate(SettingsRoutes.KeyEffect) },
                    onNavigateToLayoutDisplay = { navController.navigate(SettingsRoutes.LayoutDisplay) },
                    onNavigateToDictionary = { navController.navigate(SettingsRoutes.Dictionary) },
                    onNavigateToPlugins = {}, // 第二十七版插件页已删
                    onNavigateToModelLocal = { navController.navigate(SettingsRoutes.ModelLocal) },
                    onNavigateToHandwritingTraining = { navController.navigate(SettingsRoutes.HandwritingTraining) },
                    onNavigateToSmartPrediction = { navController.navigate(SettingsRoutes.SmartPrediction) },
                    onNavigateToSpeechToText = { navController.navigate(SettingsRoutes.SpeechToText) },
                    onNavigateToAbout = { navController.navigate(SettingsRoutes.About) },
                    onNavigateToClipboard = { navController.navigate(SettingsRoutes.ClipboardPanel) },
                    onNavigateToBackup = { navController.navigate(SettingsRoutes.Backup) },
                    onNavigateToRoute = { if (!isBlockedSettingsRoute(it)) runCatching { navController.navigate(it) } },
                )
            }
        }
        composable(SettingsRoutes.TypingStats) { TypingStatsScreen { navController.popBackStack() } }
        // 第十版：实体键盘相关内容全部去掉，设置页和搜索都不再出现。
        composable("languages") {
            // 第二十七版：方案固定全拼+小鹤双拼，导入/辅助码/日语入口与路由全删（旧搜索跳转由 isBlockedSettingsRoute 拦下）。
            LanguageSettingsContent(onBack = { navController.popBackStack() },
                onOpenDoublePinyin = { navController.navigate(SettingsRoutes.DoublePinyin) },
                onOpenChineseInput = { navController.navigate(SettingsRoutes.ChineseInput) },
                onOpenEnglishInput = { navController.navigate(SettingsRoutes.EnglishInput) },
                onOpenSchema = { navController.navigate(SettingsRoutes.Schema) })
        }
        composable(SettingsRoutes.ChineseInput) { ChineseInputSettingsContent { navController.popBackStack() } }
        composable(SettingsRoutes.EnglishInput) { EnglishInputSettingsContent { navController.popBackStack() } }
        composable(SettingsRoutes.DoublePinyin) { DoublePinyinSettingsContent { navController.popBackStack() } }
        composable(SettingsRoutes.Schema) {
            val leaveSchema = {
                if (initialRoute == "schema") {
                    // 从键盘「方案管理」直接进来时起始页就是方案页，首页不在栈里：换成首页，不压在方案页上面。
                    // 以前 popUpTo(首页) 找不到首页，栈成了「方案 → 首页」，首页按返回又回到方案页，来回跳出不去（#491）。
                    navController.navigate(SettingsRoutes.Main) {
                        popUpTo(navController.graph.id) { inclusive = true }
                    }
                } else navController.popBackStack()
                onWizardBack()
            }
            BackHandler(enabled = initialRoute == "schema", onBack = leaveSchema)
            SchemaSettingsContent(
                onBack = leaveSchema,
                onNavigateToRimeFileBrowser = { navController.navigate(SettingsRoutes.RimeFileBrowser) },
            )
        }
        // 第二十七版导入方案路由删：旧跳转由 isBlockedSettingsRoute 拦下落首页。
        composable(SettingsRoutes.ModelLocal) {
            ModelLocalContent(
                onBack = { navController.popBackStack() },
            )
        }
        composable(SettingsRoutes.Theme) {
            ThemeSettingsContent(
                onBack = { navController.popBackStack() },
                onThemeChanged = onThemeChanged
            )
        }
        composable(SettingsRoutes.Performance) {
            PerformanceSettingsContent(onBack = { navController.popBackStack() })
        }
        composable(SettingsRoutes.KeyEffect) {
            KeyEffectSettingsContent(
                onBack = { navController.popBackStack() }
            )
        }
        composable("${SettingsRoutes.LayoutDisplay}?page={page}",
            arguments = listOf(navArgument("page") { type = NavType.StringType; nullable = true; defaultValue = null })) { entry ->
            LayoutDisplaySettingsContent(
                onBack = { navController.popBackStack() },
                onOpenLayout = { navController.navigate(it) },
                initialPage = entry.arguments?.getString("page"),
            )
        }
        // 第二十七版布局只留 26 键：九键与 14 键、滑行子页路由不再注册，旧搜索跳转由 isBlockedSettingsRoute 拦下。
        composable(LayoutInputCategory.Qwerty.route) {
            LayoutInputSettingsContent(LayoutInputCategory.Qwerty, onBack = { navController.popBackStack() },
                onNavigate = { navController.navigate(it) })
        }
        composable(SettingsRoutes.GlideContribute) {
            GlideContributeScreen(onBack = { navController.popBackStack() })
        }
        composable(SettingsRoutes.SmartPrediction) {
            SmartPredictionSettingsContent(onBack = { navController.popBackStack() })
        }
        composable(SettingsRoutes.SpeechToText) {
            SpeechToTextSettingsContent(
                onBack = { navController.popBackStack() },
                onNavigateToLogViewer = { navController.navigate(SettingsRoutes.LogViewer) },
                onNavigateToPluginSettings = {}, // 第二十七版插件设置页已删
            )
        }
        // 词库页带 tab 参数（dictionary?tab=self_learn 等）：深链/内部跳转落对应标签，
        // 不带参数照旧进「我的短语」。标签值见 SettingsRoutes.DictionaryTab* 与 dictionaryTabIndex。
        composable("${SettingsRoutes.Dictionary}?tab={tab}",
            arguments = listOf(navArgument("tab") { type = NavType.StringType; nullable = true; defaultValue = null })) { entry ->
            DictionarySettingsContent(
                onBack = { navController.popBackStack() },
                onCellDictionaries = { navController.navigate(SettingsRoutes.CellDictionaries) },
                onContribute = { navController.navigate(SettingsRoutes.DictContribute) },
                onTypoReport = { navController.navigate(SettingsRoutes.TypoReport) },
                initialTab = dictionaryTabIndex(entry.arguments?.getString("tab")),
            )
        }
        composable(SettingsRoutes.DictContribute) {
            DictContributeScreen(onBack = { navController.popBackStack() })
        }
        composable(SettingsRoutes.TypoReport) {
            TypoReportScreen(onBack = { navController.popBackStack() })
        }
        composable(SettingsRoutes.CellDictionaries) {
            CellDictionarySettingsContent(onBack = { navController.popBackStack() })
        }
        composable(SettingsRoutes.RimeFileBrowser) {
            RimeFileBrowserContent(
                onBack = { navController.popBackStack() }
            )
        }
        composable(SettingsRoutes.ClipboardSync) {
            ClipboardSyncSettingsContent(
                onBack = { navController.popBackStack() },
                onNavigateToPlugins = {}, // 第二十七版插件页已删
                onOpenWebDav = {}, // 第二十七版云备份/WebDAV 已删，备份只留本地导出/导入
            )
        }
        composable(SettingsRoutes.ClipboardPanel) {
            ClipboardPanelSettingsContent(
                onBack = { navController.popBackStack() },
                onNavigateToGroups = { navController.navigate(SettingsRoutes.ClipboardGroups) },
                onNavigateToSync = { navController.navigate(SettingsRoutes.ClipboardSync) },
            )
        }
        composable(SettingsRoutes.ClipboardGroups) {
            ClipboardGroupSettingsContent(onBack = { navController.popBackStack() })
        }
        composable(SettingsRoutes.KeyboardResize) {
            KeyboardPanelSettingsContent(com.kingzcheung.xime.keyboard.KeyboardPanelLaunch.Panel.RESIZE) { navController.popBackStack() }
        }
        composable(SettingsRoutes.ToolbarArrange) {
            KeyboardPanelSettingsContent(com.kingzcheung.xime.keyboard.KeyboardPanelLaunch.Panel.ARRANGE) { navController.popBackStack() }
        }
        composable(SettingsRoutes.Other) {
            OtherSettingsContent(onBack = { navController.popBackStack() }, onNavigateToRoute = { if (!isBlockedSettingsRoute(it)) runCatching { navController.navigate(it) } })
        }
        composable(SettingsRoutes.Backup) {
            BackupSettingsContent(onBack = { navController.popBackStack() },
                onOpenWebDav = {}) // 第二十七版云备份/WebDAV 已删
        }
        composable(SettingsRoutes.About) {
            AboutContent(
                onBack = { navController.popBackStack() },
                onNavigateToPrivacy = { navController.navigate(SettingsRoutes.Privacy) },
                onNavigateToLicenses = { navController.navigate(SettingsRoutes.Licenses) },
                onNavigateToCredits = { navController.navigate(SettingsRoutes.Credits) },
                onNavigateToReleaseNotes = { navController.navigate(SettingsRoutes.ReleaseNotes) },
                onNavigateToLogViewer = { navController.navigate(SettingsRoutes.LogViewer) },
                onNavigateToFeedback = { navController.navigate(SettingsRoutes.Feedback) },
                onNavigateToStorageSpace = { navController.navigate(SettingsRoutes.StorageSpace) }
            )
        }
        // 第二十七版「按设备推荐配置」引导整页删：不再问双拼方案/九键/字幕，旧跳转由 isBlockedSettingsRoute 拦下。
        composable(SettingsRoutes.StorageSpace) {
            StorageSpaceScreen(
                onBack = { navController.popBackStack() },
                onNavigateToPlugins = {}, // 第二十七版插件页已删；旧插件文件在存储空间里清理
                onNavigateToModels = { navController.navigate(SettingsRoutes.ModelLocal) },
                onNavigateToPerformance = { navController.navigate(SettingsRoutes.Performance) }
            )
        }
        composable(SettingsRoutes.Feedback) {
            FeedbackScreen(onBack = { navController.popBackStack() })
        }
        composable(SettingsRoutes.LogViewer) {
            LogViewerScreen(
                onBack = { navController.popBackStack() }
            )
        }
        composable(SettingsRoutes.Handwriting) {
            HandwritingSettingsContent(onBack = { navController.popBackStack() },
                onOpenModels = { navController.navigate(SettingsRoutes.ModelLocal) },
                onOpenTraining = { navController.navigate(SettingsRoutes.HandwritingTraining) },
                onOpenContribute = { navController.navigate(SettingsRoutes.HandwritingContribute) })
        }
        composable(SettingsRoutes.HandwritingContribute) {
            HandwritingTrainingScreen(
                onBack = { navController.popBackStack() },
                contribute = true,
            )
        }
        composable(SettingsRoutes.HandwritingTraining) {
            val context = androidx.compose.ui.platform.LocalContext.current
            HandwritingTrainingScreen(
                onBack = { navController.popBackStack() },
                // 上次停在贡献题就接着写贡献题
                contribute = androidx.compose.runtime.remember {
                    com.kingzcheung.xime.handwriting.training.HandwritingContribution.lastOpened(context)
                },
            )
        }
        composable(SettingsRoutes.Privacy) {
            PrivacyPolicyContent(
                onBack = { navController.popBackStack() }
            )
        }
        composable(SettingsRoutes.Licenses) {
            LicensesContent(
                onBack = { navController.popBackStack() }
            )
        }
        composable(SettingsRoutes.Credits) {
            CreditsContent(onBack = { navController.popBackStack() })
        }
        composable(SettingsRoutes.ReleaseNotes) {
            ReleaseNotesContent(onBack = { navController.popBackStack() })
        }
    }
    }
}

/**
 * 第二十七版已删的扩展/插件/市场路由：内部跳转表、open_fragment、键盘长按、旧 Intent
 * 带这些路由时一律不进（落首页）。路由常量保留兼容旧引用。
 * 联网开关与模型下载、删除、切换都在 [SettingsRoutes.ModelLocal]（系统 › 模型管理）。
 */
internal fun isBlockedSettingsRoute(route: String): Boolean {
    val path = route.substringBefore('?').trim('/')
    return path == SettingsRoutes.Market || path == SettingsRoutes.Plugins ||
        path.startsWith("plugin_detail/") || path.startsWith("plugin_settings/") ||
        path == SettingsRoutes.PluginSettings ||
        path.startsWith("model_market_detail/") || path.startsWith("schema_market_detail/") ||
        path == SettingsRoutes.WebDav || // 云备份/WebDAV 已删，旧搜索/深链落首页
        // 输入方案分类已删页：辅助码/日语输入/推荐配置引导/导入方案/九键与滑行布局子页，旧搜索跳转落首页不崩。
        path == SettingsRoutes.AuxCode || path == SettingsRoutes.JapaneseInput ||
        path == SettingsRoutes.SetupGuide || path == SettingsRoutes.SchemaImport ||
        path == LayoutInputCategory.Nine.route || path == LayoutInputCategory.Glide.route ||
        path == SEARCH_TARGET_CUSTOM_LAYOUT // 布局管理已删，布局固定标准 26 键
}
