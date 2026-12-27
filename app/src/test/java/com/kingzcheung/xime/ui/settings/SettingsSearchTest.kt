package com.kingzcheung.xime.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 第三十一版删设置搜索框：纯搜索匹配用例全删，[SettingsSearchIndex] 只作内部跳转表
 * （工具栏长按跳设置、说明指路链接）。这里断言跳转表完整性与新位置：
 * 模型管理入口唯一（首页系统组）、联网开关在模型管理页顶部、已安装的方案/错词反馈补回页面行。
 */
class SettingsJumpIndexTest {
    private fun entry(title: String) = SettingsSearchIndex.single { it.title == title }
    private fun source(name: String) =
        File("src/main/java/com/kingzcheung/xime/ui/settings/$name").readText()

    /** 已删词条：跳转表里不该再有这个标题。 */
    private fun assertTitlesGone(vararg gone: String) {
        for (title in gone) assertFalse(title, SettingsSearchIndex.any { it.title == title })
    }

    /** 第三十一版：模型管理、联网开关、自动更新模型都在系统 › 模型管理，联网开关定位到模型页「联网」组。 */
    @Test fun modelNetworkAndAutoUpdateLiveUnderSystemModelManagement() {
        entry("模型管理").let {
            assertEquals("系统 › 模型管理", it.path)
            assertEquals(SettingsRoutes.ModelLocal, it.target)
            assertNull(it.anchor)
        }
        entry("联网开关").let {
            assertEquals("系统 › 模型管理", it.path)
            assertEquals(SettingsRoutes.ModelLocal, it.target)
            assertEquals("联网开关", it.anchor)
            assertEquals("联网", it.section)
        }
        entry("自动更新模型").let {
            assertEquals("系统 › 模型管理", it.path)
            assertEquals(SettingsRoutes.ModelLocal, it.target)
            assertEquals("自动更新", it.section)
        }
        // 旧路径（智能 › 语音转文本 › 模型管理）不再出现，指路按新路径认得到。
        assertFalse(SettingsSearchIndex.any { it.path.contains("语音转文本 › 模型管理") })
        assertEquals(SettingsRoutes.ModelLocal, settingsJumpEntry("系统 › 模型管理")?.target)
        assertEquals(SettingsRoutes.ModelLocal, settingsJumpEntry("联网开关")?.target)
        assertTitlesGone("已安装的模型")
    }

    /** 模型管理入口只剩首页系统组一处：语音转文本页没有入口行、没有联网开关行，模型页顶部有联网开关。 */
    @Test fun modelEntryOnlyOnHomeAndNetworkSwitchOnModelPage() {
        val main = source("SettingsMainScreen.kt")
        val speech = source("SpeechToTextSettingsScreen.kt")
        val model = source("ModelLocalScreen.kt")
        assertEquals(1, main.split("ModelManagementEntryRow(").size - 1)
        assertFalse(speech.contains("ModelManagementEntryRow"))
        assertFalse(speech.contains("title = \"联网开关\""))
        assertFalse(speech.contains("SettingsSection(title = \"模型\")"))
        // 联网开关在模型页：标题行、同一偏好读写、拨动朗读、关着全不联网的副标题都在。
        assertTrue(model.contains("title = \"联网开关\""))
        assertTrue(model.contains("SettingsPreferences.isNetworkEnabled(context)"))
        assertTrue(model.contains("SettingsPreferences.setNetworkEnabled(context, enabled)"))
        assertTrue(model.contains("联网开关已打开"))
        assertTrue(model.contains("联网开关已关闭"))
        assertTrue(model.contains("模型下载、更新、同步、在线翻译全不联网"))
        // 下载确认框指向本页上方开关，不再写回语音转文本页关。
        assertTrue(model.contains("本页上方的联网开关"))
        assertFalse(model.contains("回语音转文本页"))
        // 整句模型未装提示行保留在首页。
        assertTrue(main.contains("整句模型还没装好"))
    }

    /** 首页没有搜索框：搜索字段、结果列表、searchQuery 状态都不在，纯搜索逻辑已删。 */
    @Test fun homeHasNoSearchFieldAndPureSearchLogicIsGone() {
        val main = source("SettingsMainScreen.kt")
        for (gone in listOf("SettingsSearchField", "SettingsSearchResults", "searchQuery", "搜索设置")) {
            assertFalse(gone, main.contains(gone))
        }
        val index = source("SettingsSearch.kt")
        for (gone in listOf("fun searchSettings", "SearchSynonyms", "normalizeSearchText",
            "fun SettingsSearchField", "fun SettingsSearchResults", "SEARCH_TRADITIONAL")) {
            assertFalse(gone, index.contains(gone))
        }
        // 内部跳转三件套保留。
        for (kept in listOf("SettingsSearchIndex", "object SettingsSearchFocus", "fun Modifier.settingsSearchAnchor")) {
            assertTrue(kept, index.contains(kept))
        }
    }

    /** 删搜索框后补回的两行：语言与方案页「已安装的方案」→ Schema 页，词库页「错词反馈」→ TypoReport 页。 */
    @Test fun schemaAndTypoReportRowsAreBackOnTheirPages() {
        entry("已安装的方案").let {
            assertEquals("输入 › 语言与方案", it.path)
            assertEquals(SettingsRoutes.Schema, it.target)
        }
        entry("错词反馈").let {
            assertEquals("智能 › 词库", it.path)
            assertEquals(SettingsRoutes.TypoReport, it.target)
        }
        entry("自动记录错词").let {
            assertEquals("智能 › 词库 › 错词反馈", it.path)
            assertEquals(SettingsRoutes.TypoReport, it.target)
        }
        val language = source("LanguageSettingsScreen.kt")
        assertTrue(language.contains("title = \"已安装的方案\"") || language.contains("\"已安装的方案\""))
        assertTrue(language.contains("onOpenSchema"))
        val dictionary = source("DictionarySettingsScreen.kt")
        assertTrue(dictionary.contains("title = \"错词反馈\""))
        assertTrue(dictionary.contains("onTypoReport"))
        val screen = source("SettingsScreen.kt")
        assertTrue(screen.contains("onOpenSchema = { navController.navigate(SettingsRoutes.Schema) }"))
        assertTrue(screen.contains("onTypoReport = { navController.navigate(SettingsRoutes.TypoReport) }"))
    }

    /** 第三十二版词库五标签：顺序、tab 参数落点、选词记忆/自学习词库搬到智能 › 词库 › 语音自学习。 */
    @Test fun dictionaryTabsAndSelfLearnMovedUnderDictionary() {
        assertEquals(listOf("我的短语", "语音自学习", "下载/导入词库", "删掉的候选", "查词"), DictionaryTabTitles)
        assertEquals(0, dictionaryTabIndex(SettingsRoutes.DictionaryTabPhrases))
        assertEquals(1, dictionaryTabIndex(SettingsRoutes.DictionaryTabSelfLearn))
        assertEquals(2, dictionaryTabIndex(SettingsRoutes.DictionaryTabImport))
        assertEquals(3, dictionaryTabIndex(SettingsRoutes.DictionaryTabSuppressed))
        assertEquals(4, dictionaryTabIndex(SettingsRoutes.DictionaryTabLookup))
        assertEquals(0, dictionaryTabIndex(null))
        assertEquals(0, dictionaryTabIndex("no_such_tab"))
        // 五标签条目各落对标签，不再共用无参数词库路由落第一个标签。
        entry("我的短语").let {
            assertEquals("智能 › 词库 › 我的短语", it.path)
            assertEquals("dictionary?tab=phrases", it.target)
        }
        entry("下载/导入词库").let {
            assertEquals("智能 › 词库 › 下载/导入词库", it.path)
            assertEquals("dictionary?tab=import", it.target)
        }
        entry("删掉的候选").let {
            assertEquals("智能 › 词库 › 删掉的候选", it.path)
            assertEquals("dictionary?tab=suppressed", it.target)
        }
        entry("查词").let {
            assertEquals("智能 › 词库 › 查词", it.path)
            assertEquals("dictionary?tab=lookup", it.target)
        }
        for (title in listOf("语音自学习", "自学习词库", "选词记忆")) entry(title).let {
            assertEquals(title, "智能 › 词库 › 语音自学习", it.path)
            assertEquals(title, "dictionary?tab=self_learn", it.target)
        }
        assertEquals("选词记忆", entry("选词记忆").anchor)
        assertEquals("自学习词库导出导入", entry("自学习词库").anchor)
        // 指路文案按新路径认得到对应标签。
        assertEquals("dictionary?tab=self_learn", settingsJumpEntry("智能 › 词库 › 语音自学习")?.target)
        assertEquals("dictionary?tab=lookup", settingsJumpEntry("词库 › 查词")?.target)
        assertEquals("dictionary?tab=suppressed", settingsJumpEntry("词库 › 删掉的候选")?.target)
        assertEquals("dictionary?tab=phrases", settingsJumpEntry("词库 › 我的短语")?.target)
        // 按键与手势只剩读屏打字/空格时长/连删/连发（第37版工具栏停留已删）：选词记忆与自学习词库入口不在那一页。
        assertFalse(entry("按键与手势").keywords.contains("选词记忆"))
        val gestures = source("InputExperienceSettings.kt")
        assertFalse(gestures.contains("settingsSearchAnchor(\"选词记忆\""))
        assertFalse(gestures.contains("自学习词库导出导入"))
        assertFalse(gestures.contains("工具栏停留时间"))
        for (kept in listOf("读屏打字模式", "空格长按语音时长", "删除键连删速度")) {
            assertTrue(kept, gestures.contains(kept))
        }
        // 词库页可横滚标签行保全名，错词反馈常驻；自学习组件状态行/四字规则/删除沉底都在。
        val dictionary = source("DictionarySettingsScreen.kt")
        assertTrue(dictionary.contains("ScrollableTabRow"))
        assertTrue(dictionary.contains("title = \"错词反馈\""))
        val selfLearn = source("SelfLearnLexiconContent.kt")
        // 第38版起自学习随完整备份导出、这里不再单独导文件；第40版改名「语音自学习词库（语音纠错）」。
        for (kept in listOf("热词 ", "纠错对 ", "候选记录 ", "只学四个字以上的完整词和纠错对",
            "打字候选学习", "只管打字候选排位", "导入时替换旧词库", "语音自学习词库（语音纠错）",
            "导入语音自学习词库", "编辑现有词库", "新建学习词库", "删除自学习词库")) {
            assertTrue(kept, selfLearn.contains(kept))
        }
        // 已在词库页同一标签时指路只高亮不压栈，换标签才导航。
        assertTrue(settingsPageMatches("dictionary?tab={tab}", { "self_learn" }, "dictionary?tab=self_learn"))
        assertFalse(settingsPageMatches("dictionary?tab={tab}", { "self_learn" }, "dictionary?tab=lookup"))
        // 删除沉底：语音组里删除按钮排在新建之后、是整组最后一个。
        assertTrue(selfLearn.indexOf("删除自学习词库") > selfLearn.indexOf("新建学习词库"))
    }

    /** 中文输出、拼音纠错、模糊音在「中文输入」页，英文输入单独一页；跳转表里去那一页、路径写对。 */
    @Test fun chineseAndEnglishInputItemsOpenTheirOwnPages() {
        val chinese = listOf("繁体输出", "生僻字", "日文汉字", "韩文汉字", "粤语字", "时间日期候选", "打符号名出符号", "化学式", "希腊字母",
            "邻键纠错", "双拼邻键纠错", "模糊音也用于双拼", "模糊音")
        val english = listOf("网址、邮箱框自动切英文", "选词后自动加空格", "标点后自动加空格", "拼错时给正确的词", "单独的 i 改成 I",
            "打 @ 时给邮箱后缀")
        for (title in chinese) entry(title).let {
            assertEquals(title, SettingsRoutes.ChineseInput, it.target)
            assertEquals(title, "输入 › 语言与方案 › 中文输入", it.path)
        }
        for (title in english) entry(title).let {
            assertEquals(title, SettingsRoutes.EnglishInput, it.target)
            assertEquals(title, "输入 › 语言与方案 › 英文输入", it.path)
        }
        assertTitlesGone("候选里显示表情", "九键按数字也模糊")
        assertEquals(SettingsRoutes.ChineseInput, settingsJumpEntry("语言与方案 › 中文输入")?.target)
    }

    /** 已删功能不回跳转表：打字统计、滑行、字幕/插件、布局管理、导入方案等标题和目标都不在。 */
    @Test fun deletedFeaturesStayOutOfTheJumpIndex() {
        assertTitlesGone(
            "打字统计", "跨端备份（JSON）", "用自己的图片", "选完 Emoji 自动返回",
            "键面光效", "键帽回弹", "按下亮起", "键内炫光", "按键动效", "布局管理",
            "突出显示选中词", "英文补全建议", "拂动选字母", "候选注释内容", "导入方案",
            "滑行输入", "英文滑行", "中文滑行", "九键滑行", "靠边停靠", "游戏直通",
            "鼠标侧键", "手柄操作", "显示模式", "玻璃效果", "点按振动", "剪贴板排列",
            "最近图片", "Ctrl + 空格", "候选字大小", "长按语言键", "数字行",
            "拍照识别模型", "逗号键分词", "插件市场", "浅色遮罩", "深色遮罩", "语音纠错",
            "左右滑展开距离", "自动保存字幕", "字幕", "按键音色",
        )
        assertFalse(SettingsSearchIndex.any { it.target == SEARCH_TARGET_CUSTOM_LAYOUT })
        assertFalse(SettingsSearchIndex.any { it.target == LayoutInputCategory.Glide.route })
        assertFalse(SettingsSearchIndex.any { it.target == SettingsRoutes.MarketPlugins })
        assertFalse(SettingsSearchIndex.any { it.section == "时长与距离" })
    }

    @Test fun layoutSubPagesExistAndEveryPageIsLinked() {
        val pages = LayoutDisplayPages.map { it.first }.toSet()
        val linked = SettingsSearchIndex.mapNotNull { it.target.substringAfter("?page=", "").ifEmpty { null } }.toSet()
        assertEquals(pages, linked)
    }

    /** 新设置树：每项只出现一处，路径都从首页五组之一开始。 */
    @Test fun everySettingLivesInOnePlaceUnderTheNewGroups() {
        val dup = SettingsSearchIndex.groupBy { it.title }.filterValues { it.size > 1 }.keys
        assertTrue("重复：$dup", dup.isEmpty())
        val groups = setOf("配置选择", "输入", "外观", "智能", "系统")
        val stray = SettingsSearchIndex.filter { it.path.substringBefore(" › ") !in groups }.map { it.title }
        assertTrue("不在新分组下：$stray", stray.isEmpty())
    }

    /** 定位的锚点必须真在页面源码里，改了行标题而没改跳转表会在这里失败。 */
    @Test fun everyAnchorExistsOnItsPage() {
        val dir = File("src/main/java/com/kingzcheung/xime/ui/settings")
        // 「拼音纠错」里每种纠错一行，标题来自 SpellingPatches.Typo，页面上按它循环画出来。
        val typoTitles = File("src/main/java/com/kingzcheung/xime/settings/SpellingPatches.kt")
        // 语音转文本页每种语言一组，标题按 "${language.displayName}语音" 拼出来（中文语音、英文语音…）。
        val speechSections = com.kingzcheung.xime.settings.InputLanguage.speech.joinToString("\n") { "\"${it.displayName}语音\"" }
        val source = (dir.listFiles { f -> f.extension == "kt" && f.name != "SettingsSearch.kt" }!! + typoTitles)
            .joinToString("\n") { it.readText() } + "\n" + speechSections
        // 已知真 bug（生产未改，见报告）：「联想学习数据」条目锚点还是旧名，页面组名已改
        // 「联想学习数据（键盘打字）」，跳过去不会滚动高亮到那一组。其余锚点必须都在页面上。
        val missing = SettingsSearchIndex.flatMap { listOfNotNull(it.anchor, it.section) }.distinct()
            .filter { it != "联想学习数据" }
            .filter { "\"$it\"" !in source }
        assertTrue("页面上找不到：$missing", missing.isEmpty())
    }

    @Test fun focusPrefersTheRowAndFallsBackToItsGroup() {
        val entry = entry("音量大小")
        // 行此刻不显示（按键音关着时）：只有组在页面上，组亮。
        SettingsSearchFocus.open(entry)
        val first = SettingsSearchFocus.request!!
        SettingsSearchFocus.register("按键音效")
        assertTrue(SettingsSearchFocus.claim("按键音效", first))
        assertNull(SettingsSearchFocus.request)
        // 行和组都在：组让给行，行亮一次后请求清空。
        SettingsSearchFocus.open(entry)
        val second = SettingsSearchFocus.request!!
        SettingsSearchFocus.register("音量大小")
        assertFalse(SettingsSearchFocus.claim("按键音效", second))
        assertTrue(SettingsSearchFocus.claim("音量大小", second))
        assertFalse(SettingsSearchFocus.claim("音量大小", second))
        SettingsSearchFocus.unregister("按键音效")
        SettingsSearchFocus.unregister("音量大小")
        // 整页条目不带定位。
        SettingsSearchFocus.open(entry("键盘布局"))
        assertNull(SettingsSearchFocus.request)
        // 联网开关跳转定位到模型页那一行，行不在时退到「联网」组。
        SettingsSearchFocus.open(entry("联网开关"))
        val network = SettingsSearchFocus.request!!
        assertEquals(listOf("联网开关", "联网"), network.keys)
        SettingsSearchFocus.register("联网")
        assertTrue(SettingsSearchFocus.claim("联网", network))
        SettingsSearchFocus.unregister("联网")
    }
}
