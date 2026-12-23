package com.kingzcheung.xime.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import androidx.compose.ui.text.TextRange

/**
 * 第二十七版精简后：打字统计、跨端备份、字幕/插件、滑行、表情、布局管理等入口已删，
 * 对应用例改断言搜不到/索引里没有；留下来的设置照旧断言搜得到。
 * 注意模糊匹配会把沾边的别的条目带出来（如搜「布局管理」会出「语言与方案」），
 * 这类只断言已删词条不在结果里，不硬断言整表为空。
 */
class SettingsSearchTest {
    private fun titles(q: String) = searchSettings(q).map { it.title }

    /** 已删词条：索引里不该再有这个标题。 */
    private fun assertTitlesGone(vararg gone: String) {
        for (title in gone) assertFalse(title, SettingsSearchIndex.any { it.title == title })
    }

    /** 搜这些说法整表无结果。 */
    private fun assertNoResults(vararg queries: String) {
        for (q in queries) assertTrue(q, titles(q).isEmpty())
    }

    /** 第二十八版模型管理入口恢复：三词直达且排第一，路径走语音转文本。 */
    @Test fun modelManagementSearchGoesFirst() {
        for (query in listOf("模型管理", "删除模型", "下载模型")) {
            val results = searchSettings(query)
            assertTrue(query, results.isNotEmpty())
            assertEquals(query, "模型管理", results.first().title)
            assertEquals(query, SettingsRoutes.ModelLocal, results.first().target)
            assertEquals(query, "智能 › 语音转文本 › 模型管理", results.first().path)
        }
        for (query in listOf("已下载模型", "模型大小", "清理模型", "Paraformer", "SenseVoice", "X-ASR", "整句模型")) {
            assertEquals(query, "模型管理", titles(query).firstOrNull())
        }
        // 旧标题已改名，索引里不再有「已安装的模型」这一条。
        assertTitlesGone("已安装的模型")
        assertEquals("自动更新模型", titles("自动更新模型").first())
    }

    @Test fun typingStatsBackupIsGoneButPlainBackupRemains() {
        assertNoResults("打字统计 备份", "统计 恢复", "统计丢了", "打字统计 导出", "打字统计 恢复")
        assertTitlesGone("打字统计")
        assertTrue("导出备份" in titles("导出备份"))
        assertTrue("从备份恢复" in titles("从备份恢复"))
    }

    @Test fun portableJsonSectionIsGone() {
        assertNoResults("跨端")
        assertTitlesGone("跨端备份（JSON）")
        // JSON 现在只剩导入词库那条；选词记忆照常搜得到且排第一。
        assertTrue("导入的词库" in titles("JSON"))
        assertEquals("选词记忆", titles("选词记忆").first())
    }

    @Test fun gifSearchFindsNothing() {
        assertNoResults("gif")
        assertTitlesGone("用自己的图片")
    }

    @Test fun emojiReturnSwitchIsGone() {
        assertNoResults("emoji", "表情锁定", "非锁定", "输入界面")
        assertTitlesGone("选完 Emoji 自动返回")
    }

    @Test fun enterBehaviorAndPhoneShortcutFindTheSendSwitch() {
        for (query in listOf("换行变空格", "回车变空格", "发送不了", "发不出去", "Ctrl+Enter")) {
            assertTrue(query, "回车发送" in titles(query))
        }
    }

    @Test fun keyLightSettingsAreGone() {
        assertNoResults("按下亮起", "键内炫光", "仅亮灭", "按键动效", "光效")
        assertTitlesGone("键面光效", "键帽回弹", "按下亮起", "键内炫光", "按键动效")
        assertFalse(SettingsSearchIndex.any { it.target == SettingsRoutes.KeyEffect && it.title in listOf("按下亮起", "键内炫光", "按键动效") })
        // 按键反馈的说法还找得到按键效果页。
        assertTrue("按键效果" in titles("按键反馈"))
    }

    @Test fun layoutManagementIsGone() {
        // 模糊匹配会带出别的条目，只断言「布局管理」词条和它的目标都不在结果里。
        for (query in listOf("布局管理", "自定义布局", "布局排序")) {
            assertTrue(query, searchSettings(query).none { it.title == "布局管理" || it.target == SEARCH_TARGET_CUSTOM_LAYOUT })
        }
        assertTitlesGone("布局管理")
        assertFalse(SettingsSearchIndex.any { it.target == SEARCH_TARGET_CUSTOM_LAYOUT })
    }

    @Test fun candidateEmphasisAndEnglishCompletionAreGone() {
        assertNoResults("太黑", "候选字", "字重", "加粗", "英文补全单词", "单词补全")
        assertTitlesGone("突出显示选中词", "英文补全建议")
        // 「首选词」现在只剩标点上屏首选；「英文补全」带出的也不是已删的补全开关。
        assertTrue("标点上屏首选" in titles("首选词"))
        assertFalse("英文补全建议" in titles("英文补全"))
    }

    @Test fun everydayWordsFindTheSwitch() {
        // 九键拂动已删，搜“长按”找的是空格长按语音时长。
        assertTrue("空格长按语音时长" in titles("长按"))
        assertFalse("拂动选字母" in titles("长按"))
        assertTitlesGone("拂动选字母")
        assertTrue("数字框自动数字键盘" in titles("验证码"))
        assertTrue("按键效果" in titles("振动"))
    }

    @Test fun glossSettingIsGoneAndEnglishFindsTheEnglishPage() {
        assertNoResults("单词", "英文单词", "选英文", "下一项")
        assertTitlesGone("候选注释内容")
        assertEquals("英文输入", titles("英文").first())
        assertFalse("候选注释内容" in titles("英文"))
    }

    /** 中文输出、拼音纠错、模糊音在「中文输入」页，英文输入单独一页；搜到的都去那一页。候选表情、九键数字模糊已删。 */
    @Test fun chineseAndEnglishInputItemsOpenTheirOwnPages() {
        val chinese = listOf("繁体输出", "生僻字", "日文汉字", "韩文汉字", "粤语字", "时间日期候选", "打符号名出符号", "化学式", "希腊字母",
            "邻键纠错", "双拼邻键纠错", "模糊音也用于双拼", "模糊音")
        val english = listOf("网址、邮箱框自动切英文", "选词后自动加空格", "标点后自动加空格", "拼错时给正确的词", "单独的 i 改成 I",
            "打 @ 时给邮箱后缀")
        for (title in chinese) SettingsSearchIndex.single { it.title == title }.let {
            assertEquals(title, SettingsRoutes.ChineseInput, it.target)
            assertEquals(title, "输入 › 语言与方案 › 中文输入", it.path)
        }
        for (title in english) SettingsSearchIndex.single { it.title == title }.let {
            assertEquals(title, SettingsRoutes.EnglishInput, it.target)
            assertEquals(title, "输入 › 语言与方案 › 英文输入", it.path)
        }
        assertTitlesGone("候选里显示表情", "九键按数字也模糊")
        assertEquals(SettingsRoutes.ChineseInput, settingsJumpEntry("语言与方案 › 中文输入")?.target)
    }

    /** 「导入方案」入口已删：搜不到那一行，语言与方案页本身照常在。 */
    @Test fun importSchemeEntryIsGone() {
        assertTitlesGone("导入方案")
        assertNoResults("怎么导入")
        for (q in listOf("导入方案", "rime")) {
            assertTrue(q, searchSettings(q).none { it.title == "导入方案" })
        }
        assertTrue("语言与方案" in titles("导入方案"))
        assertTrue("已安装的方案" in titles("已安装的方案"))
    }

    @Test fun titleMatchesComeFirst() {
        assertEquals("繁体输出", titles("繁体输出").first())
        assertEquals("中文上屏联想", titles("中文上屏联想").first())
    }

    @Test fun allTermsMustMatchAndBlankFindsNothing() {
        assertEquals("中文上屏联想", titles("中文 上屏").first())
        assertTrue(titles("中文 上屏").none { it == "按键效果" })
        // 日语已删，两个词都沾不上的更搜不到。
        assertTrue(titles("假名 方向").isEmpty())
        assertTrue(titles("   ").isEmpty())
        assertTrue(titles("不存在的设置词").isEmpty())
    }

    @Test fun layoutSubPagesExistAndEveryPageIsSearchable() {
        val pages = LayoutDisplayPages.map { it.first }.toSet()
        val linked = SettingsSearchIndex.mapNotNull { it.target.substringAfter("?page=", "").ifEmpty { null } }.toSet()
        assertEquals(pages, linked)
    }

    /** 「时长与距离」折叠组已删：上滑取消、光标灵敏度搜不到，空格长按语音时长照常搜得到。 */
    @Test fun foldedTimingGroupIsGoneButSpaceHoldTimingRemains() {
        assertTrue(SettingsSearchIndex.none { it.section == "时长与距离" })
        assertNoResults("上滑取消", "光标灵敏度", "时长与距离")
        assertTrue("空格长按语音时长" in titles("空格长按"))
    }

    /** 滑行输入整页已删：搜滑行/划选都无结果，索引里也没有指向滑行页的条目。 */
    @Test fun glideSettingsAreGone() {
        assertNoResults("滑行输入", "划选输入", "滑选输入", "九宫格 滑行")
        assertTitlesGone("滑行输入", "英文滑行", "中文滑行", "九键滑行", "滑行时实时显示词", "逐字删除中文滑行")
        assertFalse(SettingsSearchIndex.any { it.target == LayoutInputCategory.Glide.route })
    }

    /** 新设置树：每项只出现一处，路径都从首页五组之一开始。 */
    @Test fun everySettingLivesInOnePlaceUnderTheNewGroups() {
        val dup = SettingsSearchIndex.groupBy { it.title }.filterValues { it.size > 1 }.keys
        assertTrue("重复：$dup", dup.isEmpty())
        val groups = setOf("配置选择", "输入", "外观", "智能", "系统")
        val stray = SettingsSearchIndex.filter { it.path.substringBefore(" › ") !in groups }.map { it.title }
        assertTrue("不在新分组下：$stray", stray.isEmpty())
    }

    /** 说明里的词、同义说法、语音输入常见的同音错字都能找到；已删的靠边停靠/游戏/鼠标/手柄/显示模式/玻璃效果搜不到。 */
    @Test fun descriptionsSynonymsAndVoiceTypos() {
        assertEquals("触觉反馈模式", titles("触觉反馈").first())
        assertTrue("触觉反馈模式" in titles("震动"))
        assertEquals("振动强弱", titles("震动强度").first())
        assertTrue("振动强弱" in titles("按键振动振幅"))
        assertTrue("空格两侧的标点" in titles("拳角"))
        assertTrue("空格两侧的标点" in titles("板角"))
        assertNoResults("扶窗", "打游戏", "WASD", "鼠标", "侧键", "手柄", "xbox", "遥控器", "夜间模式", "毛玻璃")
        assertTitlesGone("靠边停靠", "游戏直通", "鼠标侧键", "手柄操作", "显示模式", "玻璃效果", "点按振动")
        assertTrue("剪贴板" in titles("剪切板"))
        assertTitlesGone("剪贴板排列", "最近图片")
        assertNoResults("卡片显示行数", "图片高度", "最近截图")
        assertTrue("性能与省电" in titles("卡顿"))
        assertTrue("我的短语" in titles("快捷短语"))
        // 「Ctrl + 空格」已删，ctrl 现在带出的是回车发送（Ctrl+Enter）。
        assertTitlesGone("Ctrl + 空格")
        assertTrue("回车发送" in titles("ctrl"))
        assertTrue("回车发送" in titles("ＣＴＲＬ"))
    }

    /** 开着「繁体输出」搜设置：繁体字按简体找。注音、14 键已删，繁体说法也搜不到。 */
    @Test fun traditionalCharactersFindSimplifiedSettings() {
        assertEquals(titles("繁体输出"), titles("繁體輸出"))
        assertTrue("繁体输出" in titles("繁體"))
        assertNoResults("注音轉簡體")
        assertEquals(titles("14键"), titles("十四鍵"))
        assertTrue(titles("十四鍵").isEmpty())
        assertTrue("剪贴板" in titles("剪貼板"))
    }

    /** 「时间日期候选」按说法能搜到（用户 10-31 要的功能）。 */
    @Test fun timeAndDateCandidatesAreSearchable() {
        assertTrue("时间日期候选" in titles("当前时间"))
        assertTrue("时间日期候选" in titles("日期"))
    }

    /** 「打符号名出符号」按符号名和说法能搜到。 */
    @Test fun symbolNameCandidatesAreSearchable() {
        assertTrue("打符号名出符号" in titles("加号"))
        assertTrue("打符号名出符号" in titles("符号名"))
        assertTrue("打符号名出符号" in titles("带圈数字"))
        assertTrue("打符号名出符号" in titles("①"))
    }

    /** 「希腊字母」按字母名和说法能搜到。 */
    @Test fun greekLetterCandidatesAreSearchable() {
        assertTrue("希腊字母" in titles("希腊"))
        assertTrue("希腊字母" in titles("西塔"))
        assertTrue("希腊字母" in titles("alpha"))
    }

    /** 14 键的搜索条目已删：搜“14键”无结果，已安装的方案照常搜得到。 */
    @Test fun fourteenKeyNotInSearchIndex() {
        assertNoResults("14键", "启用14键")
        assertTrue("已安装的方案" in titles("已安装的方案"))
    }

    /** 词没有连着出现时按相邻两字近似匹配：“剪贴板字号”“按键声音大小”这类自己组的说法。候选字大小、长按语言键已删。 */
    @Test fun nearMatchesFindSettingsWithoutExactWords() {
        assertEquals("剪贴板文字大小", titles("剪贴板字号").first())
        assertTrue("音量大小" in titles("按键声音大小"))
        assertNoResults("语言键长按时间")
        assertTitlesGone("候选字大小", "长按语言键")
        assertFalse("候选字大小" in titles("候选字号"))
        // 只沾一个字的不算：太宽的近似会把整张列表都翻出来。
        assertTrue(titles("键盘高度调节").size < 5)
    }

    /** 「数字行」已删：数字栏、平板一排数字都搜不到，数字键盘相关的照常在。 */
    @Test fun numberRowIsGone() {
        assertNoResults("数字栏", "平板 一排数字")
        assertTitlesGone("数字行")
        assertTrue("数字框自动数字键盘" in titles("数字键盘"))
    }

    /** 留下的新功能和用户自己的说法都能找到；拍照识字、插件市场、遮罩、语音纠错等已删的搜不到。 */
    @Test fun newFeaturesAndEverydayWordsAreSearchable() {
        assertTrue("中英混输" in titles("中英混打"))
        assertNoResults("OCR", "拍照识字", "隔音符", "划词", "扩展市场", "变暗", "背景暗度", "同音字", "左右滑 灵敏度")
        assertTitlesGone("拍照识别模型", "逗号键分词", "中文滑行", "插件市场", "浅色遮罩", "深色遮罩", "语音纠错", "左右滑展开距离")
        assertTrue("生僻字" in titles("罕用字"))
        // 同音错字「案件」仍带到按键效果页，但「按键音色」那一行已删。
        assertTrue("按键效果" in titles("案件音色"))
        assertTitlesGone("按键音色")
        assertTrue("数字转阿拉伯数字" in titles("阿拉伯数字"))
        assertTrue("数字转阿拉伯数字" in titles("中文数字"))
        assertTrue("邻键纠错" in titles("纠错"))
        assertFalse("语音纠错" in titles("纠错"))
        assertTrue("数字后标点自动半角" in titles("数字 标点 半角"))
    }

    /** 11-09 反馈：按「取消候选按钮」「关闭候选按钮」找候选栏最左边的取消键，排第一。 */
    @Test fun candidateCancelButtonFoundByOtherWordOrders() {
        for (q in listOf("取消候选按钮", "关闭候选按钮", "候选时取消按钮", "取消候选", "关闭候选", "关闭按钮")) {
            assertEquals(q, "显示 ‹ 取消键", titles(q).first())
        }
        assertTrue("关联想用 ⊗" in titles("取消联想"))
        assertEquals("显示 ‹ 取消键", titles("候选栏取消按钮").first())
        assertEquals("关联想用 ⊗", titles("联想关闭键用叉号").first())
        assertTrue("键盘尺寸与位置" in titles("单手模式"))
    }

    /** 字幕与插件入口已删：搜字幕、插件都无结果，索引里也没有去插件市场的条目；别的搜索不受影响。 */
    @Test fun captionAndPluginSettingsAreGone() {
        assertNoResults("字幕", "插件")
        assertTitlesGone("自动保存字幕", "字幕", "插件市场")
        assertFalse(SettingsSearchIndex.any { it.target == SettingsRoutes.MarketPlugins })
        assertTrue("繁体输出" in titles("繁体输出"))
    }

    /** 定位的锚点必须真在页面源码里，改了行标题而没改索引会在这里失败。 */
    @Test fun everyAnchorExistsOnItsPage() {
        val dir = java.io.File("src/main/java/com/kingzcheung/xime/ui/settings")
        // 「拼音纠错」里每种纠错一行，标题来自 SpellingPatches.Typo，页面上按它循环画出来。
        val typoTitles = java.io.File("src/main/java/com/kingzcheung/xime/settings/SpellingPatches.kt")
        // 语音转文本页每种语言一组，标题按 "${language.displayName}语音" 拼出来（中文语音、英文语音…）。
        val speechSections = com.kingzcheung.xime.settings.InputLanguage.speech.joinToString("\n") { "\"${it.displayName}语音\"" }
        val source = (dir.listFiles { f -> f.extension == "kt" && f.name != "SettingsSearch.kt" }!! + typoTitles)
            .joinToString("\n") { it.readText() } + "\n" + speechSections
        val missing = SettingsSearchIndex.flatMap { listOfNotNull(it.anchor, it.section) }.distinct()
            .filter { "\"$it\"" !in source }
        assertTrue("页面上找不到：$missing", missing.isEmpty())
    }

    @Test fun focusPrefersTheRowAndFallsBackToItsGroup() {
        val entry = SettingsSearchIndex.first { it.title == "音量大小" }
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
        SettingsSearchFocus.open(SettingsSearchIndex.first { it.title == "键盘布局" })
        assertNull(SettingsSearchFocus.request)
    }

    @Test fun composingPinyinIsNotSearched() {
        // 11-11：编码显示在输入框时，没选字的 wu'hen 不能拿去搜。
        assertEquals("", committedSearchText("wu'hen", TextRange(0, 6)))
        assertEquals("无", committedSearchText("无hen", TextRange(1, 4)))
        assertEquals("无痕", committedSearchText("无痕", null))
        assertEquals("无痕", committedSearchText("无痕", TextRange(2, 2)))
        // 输入法给的范围越界也不崩。
        assertEquals("无", committedSearchText("无h", TextRange(1, 9)))
        // 实际搜的词：拼音搜不到就不拿去搜；整段能搜到（别的输入法边拼英文边搜）照旧。
        assertEquals("", searchTextFor("wu'hen", TextRange(0, 6)))
        assertEquals("字号", searchTextFor("字号", null))
        assertTrue(searchSettings("字号").isNotEmpty())
        assertEquals("字号", searchTextFor("字号", TextRange(1, 2)))
    }

    @Test fun `english screen finds settings by the English names it shows`() {
        val english = com.kingzcheung.xime.ui.i18n.UiTranslations.parse(java.io.File("src/main/assets/i18n/en.tsv").readText())
        assertTrue(searchSettings("keyboard", english = english).any { it.title == "键盘布局" })
        assertTrue(searchSettings("clipboard", english = english).any { it.title == "剪贴板" })
        // 中文照样能搜，没有英文表时英文词搜不到页面标题。
        assertTrue(searchSettings("键盘", english = english).any { it.title == "键盘布局" })
        assertFalse(searchSettings("keyboard").any { it.title == "键盘布局" })
    }
}
