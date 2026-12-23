package com.kingzcheung.xime.settings

/** 面向用户的是布局；词典依赖继续安装/编译，但不重复占用语言菜单。 */
object CyimeInputDefaults {
    val recommended = listOf("rime_ice")

    /** 首装就提供小鹤及 14 键，组合由实际安装的方案文件派生。升级保留原先的启停选择。 */
    fun firstDefaults(freshInstall: Boolean): List<String> = if (freshInstall)
        listOf("rime_ice", "double_pinyin_flypy") else recommended

    /**
     * 「已安装的方案」里关着也直接列出、不收进「其他已安装方案（高级）」的。
     * 英文单词方案（11-09）也在这里：关着也列在「语言与方案」英文的方案里，点了才启用，不加进默认启用。
     */
    val listedWhenOff: List<String> get() = recommended + doublePinyin + InputModes.ENGLISH_WORDS

    /**
     * 形码、笔画、注音（用户 11-04：收在「其他已安装方案」里，以为没有）：随包的仓颉、速成、笔画、注音和下载后的五笔
     * 关着也列在「语言与方案」的方案、布局里，点了才启用；不加进默认启用。
     */
    val shapeAndStroke = emptyList<String>() // 读屏版删五笔/仓颉/笔画/注音，只留全拼和小鹤双拼
    /**
     * 只给别的方案查表用的方案，不在方案列表里出现：双拼辅助码的形码表（SpellingPatches.AuxCode）、
     * 小鹤音形自带的单字反查和拼字表（flypydz、flypyok，CuratedRimeSchemes.flypy）。
     */
    val dependencies = setOf("cyime_t9_english", "cyime_k14_english", "cyime_cn_en", "cyime_omission", "cyime_letter_swap",
        "cyime_digit_edit", "cyime_digit_tap", "melt_eng", "radical_pinyin", "numbers", "handwriting", "stroke_phrase",
        "flypydz", "flypyok") + SpellingPatches.AuxCode.schemaIds

    /**
     * 只给别的方案当索引或词表、自己不是输入方式的方案：上面固定的几个，加每个双拼方案停顿纠错、uU 拆字用的索引和混合词词典，
     * 以及自建合并键布局的英文拼写表。
     */
    fun isDependency(id: String) = id in dependencies || id.startsWith(DoublePinyinScheme.PAUSE_PREFIX) ||
        id.startsWith(DoublePinyinScheme.RADICAL_PREFIX) ||
        id.startsWith(DoublePinyinScheme.CN_EN_DICT_PREFIX) || id.startsWith(CustomKeyboardLayout.ENGLISH_PREFIX)

    /**
     * 方案 × 布局的组合配置：所需的方案和布局都启用时自动启用，不作为独立条目单独开关。
     * 例如启用了小鹤双拼（或自然码、自定义双拼）和 14 键，就同时提供这个双拼方案的 14 键版本。
     * 自建的合并键布局（如自己排的 20 键）同样：这个双拼方案和那个布局都启用时提供双拼在那个布局上的版本。
     * 返回组合需要的方案（双拼方案在前）；不是组合配置时为 null。
     */
    fun companionNeeds(id: String): List<String>? = when {
        DoublePinyinSchemes.isK14(id) -> listOf(id.removeSuffix(DoublePinyinScheme.K14_SUFFIX), "pinyin_14jian")
        DoublePinyinSchemes.isOnLayout(id) -> listOf(DoublePinyinSchemes.baseId(id), DoublePinyinSchemes.layoutOf(id)!!)
        else -> null
    }

    fun isCompanion(id: String) = companionNeeds(id) != null

    /** 内置的 26 键双拼（小鹤、首道、自然码、智能ABC、拼音加加、微软）。 */
    val doublePinyin: List<String> get() = listOf("double_pinyin_flypy") // 读屏版双拼只留小鹤

    /**
     * 双拼默认显示在方案栏（用户 10-31：放在「其他已安装方案」里很多人找不到）：缺的内置双拼排在中文26键后面，
     * 已有顺序和当前方案不变。双拼方案文件还没生成时返回 null，留到下次再补。
     */
    fun withDoublePinyin(enabled: List<String>, available: Set<String>): List<String>? {
        if (!available.containsAll(doublePinyin)) return null
        val missing = doublePinyin.filterNot { it in enabled }
        val pinyin = enabled.indexOf("rime_ice")
        val insertAt = if (pinyin < 0) enabled.size else
            pinyin + 1 + enabled.drop(pinyin + 1).takeWhile { it in doublePinyin }.size
        val merged = enabled.take(insertAt) + missing + enabled.drop(insertAt)
        return withCompanions(merged, available)
    }

    /** 旧 schema_list 可以只启用组合。只在读取旧列表时补齐它需要的方案与布局。 */
    fun restoreStoredCompanionParents(ids: List<String>, available: Set<String>): List<String> {
        val missing = ids.filter { it in available }.mapNotNull(::companionNeeds)
            .filter { available.containsAll(it) }.flatten().filterNot { it in ids }.distinct()
        return if (missing.isEmpty()) ids else ids + missing
    }

    /**
     * 第一次整理时要不要把内置双拼全补进方案栏。新装、接着会出「按设备推荐配置」的不补：那一页先问用哪种双拼，
     * 只打开选中的那一种（10-31 走查：设置向导第 2 步还没问就列出 6 种双拼）。升级的人、老人包（没有那一页）照旧补。
     */
    fun addsDoublePinyinToBar(freshInstall: Boolean, guideWillAsk: Boolean): Boolean = !(freshInstall && guideWillAsk)

    fun withCompanions(ids: List<String>, available: Set<String>): List<String> {
        val base = ids.filterNot(::isCompanion)
        // 按双拼方案在列表里的顺序排列，结果不随已安装文件的枚举顺序变化。
        val implied = available.filter { id -> companionNeeds(id)?.all { it in base } == true }
            .sortedWith(compareBy({ base.indexOf(companionNeeds(it)!!.first()) }, { it }))
        return base + implied
    }

    /** 读屏版可见方案白名单：全拼、小鹤双拼、英文单词；其余（五笔/九键/日语/其他双拼等）不启用、不列出。 */
    val allowedVisible = setOf("rime_ice", "double_pinyin_flypy") + InputModes.ENGLISH_WORDS

    const val FULL_PINYIN = "rime_ice"
    const val FLYPY = "double_pinyin_flypy"

    /**
     * 第二十七版旧方案值迁移（方案偏好读取/选择层统一走这里）：全拼、小鹤双拼、英文单词原样保留；
     * 小鹤的 14 键/九键/自建布局版本回到小鹤 26 键；其余一切已删方案（其他双拼、自定义双拼、九键、
     * 14 键、五笔、仓颉、笔画、注音、日语、导入方案等）一律落到全拼，确保升级后键盘正常出现。
     * 方案 ID 本身不变（rime_ice / double_pinyin_flypy），候选自学习按（编码，词）记录、不含方案 ID，不受影响。
     */
    fun migrateSchemaId(id: String): String = when {
        id == FULL_PINYIN || id == FLYPY || id == InputModes.ENGLISH_WORDS || id == InputModes.ENGLISH -> id
        id.startsWith("$FLYPY" + "_") -> FLYPY
        else -> FULL_PINYIN
    }

    /** 全拼和小鹤双拼恒在启用列表里（文件在时）：关掉任何一个都找不回入口，方案行永远两个选项。 */
    fun withRequiredChinese(ids: List<String>, available: Set<String>): List<String> {
        var result = ids.distinct()
        if (FULL_PINYIN in available && FULL_PINYIN !in result) {
            val at = result.indexOf(FLYPY)
            result = if (at < 0) listOf(FULL_PINYIN) + result else result.take(at) + FULL_PINYIN + result.drop(at)
        }
        if (FLYPY in available && FLYPY !in result) {
            val at = result.indexOf(FULL_PINYIN)
            result = if (at < 0) result + FLYPY else result.take(at + 1) + FLYPY + result.drop(at + 1)
        }
        return result
    }

    fun canonicalIds(ids: List<String>, available: Set<String>): List<String> = ids.mapNotNull { id ->
        when {
            id.isBlank() || id == InputModes.ENGLISH -> null
            // 依赖方案（停顿索引、形码表等）不是输入方式，不迁移成全拼占位。
            isDependency(id) -> null
            else -> migrateSchemaId(id)
        }
    }.distinct()

    fun visibleSchema(id: String, available: Set<String>): Boolean =
        !isDependency(id) && canonicalIds(listOf(id), available).singleOrNull() == id

    fun hasIndependentToggle(id: String, available: Set<String>) = !isCompanion(id) && visibleSchema(id, available)

    fun description(id: String): String? = when (id) {
        "rime_ice", "double_pinyin_flypy" -> "雾凇词库"
        else -> null
    }
}
