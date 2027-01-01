package com.kingzcheung.xime.ui.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 天坦解释库整条念（第二十九版，用户定）：单字候选整条念天坦表、多音字几个读音段都念，
 * 不按拼音截段；两到三字词组逐字仍念对应一段（有分读音行按 342 条拼音行选段，
 * 无分读音行取天坦第一段），四字以上只念词组。直接读 assets 里的真表验，不拿抄本糊弄。
 */
class CharExplainTest {
    private fun assetFile(name: String): File = listOf(
        File("src/main/assets/$name"),
        File("app/src/main/assets/$name"),
    ).first { it.isFile }

    private val whole: Map<String, String> by lazy {
        assetFile("sr_char_explain_tiantan.tsv").bufferedReader(Charsets.UTF_8)
            .useLines { CharExplain.parseWhole(it) }
    }

    private val table: CharExplain.Table by lazy {
        val base = assetFile("sr_char_explain.tsv").bufferedReader(Charsets.UTF_8)
            .useLines { CharExplain.parse(it) }
        base.withWhole(whole)
    }

    /** 单字整条念：行两段都念，拼音注释/输入串/无读音都不截段（候选栏、展开区、首选自动朗读同走此路）。 */
    @Test fun singleCharReadsWholeTiantanEntry() {
        val hang = "航列的杭,形维的陉"
        assertEquals(hang, table.explain("行", reading = "hang"))
        assertEquals(hang, table.explain("行", reading = "xing"))
        assertEquals(hang, table.explain("行", reading = "háng"))
        assertEquals(hang, table.explain("行", input = "hang"))
        assertEquals(hang, table.explain("行", input = "h"))
        assertEquals(hang, table.explain("行"))
        assertTrue(table.explain("行").contains("航列的杭"))
        assertTrue(table.explain("行").contains("形维的陉"))

        assertEquals("佧车的佧,卡壳的卡", table.explain("卡", reading = "ka"))
        assertEquals("佧车的佧,卡壳的卡", table.explain("卡", reading = "qia"))
        // 的整条含助词段，不再只念旧表的「目的」或按 de 截成「我的的」。
        assertEquals("目弟的弟,助词的的", table.explain("的", reading = "de"))
        assertTrue(table.explain("的").contains("助词的的"))
    }

    /** 用户五例与抽样多音字：单字都是天坦整条（同音字朗读稿原样），不再按读音只念一段。 */
    @Test fun sampledPolyphonesReadWholeWhenSingle() {
        assertEquals("大小的大,代夫的代", table.explain("大", reading = "da"))
        assertEquals("蔸好的蔸,督市的督", table.explain("都", reading = "dou"))
        assertEquals("石头的十,五但的但", table.explain("石", reading = "shi"))
        assertEquals("众量的众,崇复的崇", table.explain("重", reading = "zhong"))
        assertEquals("偿短的偿,掌大的掌", table.explain("长", reading = "chang"))
        assertEquals("乐观的叻,因月的月", table.explain("乐", reading = "le"))
        assertEquals("孩有的孩,环原的环", table.explain("还", reading = "hai"))
        assertEquals("蟀领的蟀,效律的律", table.explain("率", reading = "lv"))
        // 天坦表里冠只有一段，带声调注释也不去旧表截另一段；分声调只在词组逐字时生效。
        assertEquals("冠军的冠", table.explain("冠", reading = "guan1"))
    }

    /** 用户定版覆盖与核对项：它/李覆盖源表，他/她/天/刘/张/王与源表一致。 */
    @Test fun userOverridesAndCheckedEntries() {
        assertEquals("动物的它", table.explain("它"))
        assertEquals("动物的它", table.explain("它", reading = "ta"))
        assertEquals("木子李", table.explain("李", reading = "li"))
        assertEquals("男他的他", table.explain("他"))
        assertEquals("女她的她", table.explain("她"))
        assertEquals("天地的天", table.explain("天"))
        assertEquals("姓刘的刘", table.explain("刘"))
        assertEquals("张开的张", table.explain("张"))
        assertEquals("王子的王", table.explain("王"))
        // 联想序号前缀剥掉后同样整条念。
        assertEquals(table.explain("张"), table.explain("1 张"))
        assertEquals(table.explain("行"), table.explain("1 行"))
    }

    /** 现表独有字合并兜底：衚现表有、天坦源表无，合并后单字与词组逐字都有解释。 */
    @Test fun legacyOnlyCharMergedAsFallback() {
        assertEquals("衚衕的衚", table.explain("衚"))
        assertEquals("衚衕，衚衕的衚，衚衕的衕", table.explain("衚衕", reading = "hu tong"))
    }

    /** 符号/音标/字母条目保留；源表空值的数字不收，只念数字本身。 */
    @Test fun symbolEntriesKept() {
        assertEquals("a,英文第一个字母", table.explain("a"))
        assertEquals("圈1", table.explain("①"))
        assertEquals("括号数字1", table.explain("⑴"))
        assertEquals("1", table.explain("1"))
    }

    /**
     * 单字标点/符号解释表里没有：CharExplain 内统一换中文名，不返回孤立标点
     * （候选栏、展开区、全屏快滑、逗号句号选候选、首选/联想自动朗读同走此路）；
     * 表里有条目的符号（a、①）仍念条目，数字原样。
     */
    @Test fun singlePunctuationReadsChineseName() {
        assertEquals("逗号", table.explain("，"))
        assertEquals("句号", table.explain("。"))
        assertEquals("顿号", table.explain("、"))
        assertEquals("问号", table.explain("？"))
        assertEquals("感叹号", table.explain("！"))
        assertEquals("左双引号", table.explain("“"))
        assertEquals("艾特", table.explain("@"))
        assertEquals("艾特", table.explain("＠"))
        assertEquals("百分号", table.explain("%"))
        assertEquals("英文逗号", table.explain(","))
        assertEquals("英文句点", table.explain("."))
        // 带读音/输入串也不影响标点中文名。
        assertEquals("逗号", table.explain("，", input = "douhao"))
        // 联想序号前缀剥掉后同样给中文名。
        assertEquals("句号", table.explain("1 。"))
    }

    /**
     * 词组里夹标点逐字给中文名；无汉字串（邮箱后缀、英文串）原样返回不改，
     * 邮箱后缀念法归 EmailSuffixes.spoken，不在这里逐字拆。
     */
    @Test fun wordPunctuationAndEmailSuffixNotRegressed() {
        assertEquals("你好，你们的你，好坏的好", table.explain("你好", reading = "ni hao"))
        val mixed = table.explain("好，", reading = "hao")
        assertTrue(mixed.startsWith("好，"))
        assertTrue(mixed.endsWith("，逗号"))
        assertEquals("@qq.com", table.explain("@qq.com"))
        assertEquals("@q", table.explain("@q"))
        assertEquals("qq", table.explain("qq"))
        assertEquals("hello", table.explain("hello"))
    }

    /**
     * 词组逐字选段：有分读音行的字按注释拼音选对应段，无分读音行的字取天坦第一段，
     * 不把整条并列念出来。四字以上只念词组（现行规矩不变）。
     */
    @Test fun wordReadingsPickPerCharSegment() {
        // 银无分读音行取天坦第一段「银行的银」；行有分读音行按 hang 选「银行的行」。
        assertEquals("银行，银行的银，银行的行", table.explain("银行", reading = "yin hang"))
        assertEquals("银行，银行的银，银行的行", table.explain("银行", reading = "yin háng"))
        val behavior = table.explain("行为", reading = "xing wei")
        assertTrue(behavior.contains("行为的行"))
        assertFalse(behavior.contains("航列"))
        assertEquals("卡车，卡车的卡，马车的车", table.explain("卡车", reading = "ka che"))
        assertEquals("关卡，关系的关，关卡的卡", table.explain("关卡", reading = "guan qia"))
        assertEquals("我的，我们的我，我的的", table.explain("我的", reading = "wo de"))
        assertEquals("的确，的确的的，确定的确", table.explain("的确", reading = "di que"))
        assertEquals("都是，都是的都，是否的是", table.explain("都是", reading = "dou shi"))
        assertEquals("大小，大小的大，大小的小", table.explain("大小", reading = "da xiao"))
        assertEquals("石头，石头的石，头脑的头", table.explain("石头", reading = "shi tou"))
        assertEquals("首都，首脑的首，首都的都", table.explain("首都", reading = "shou du"))
        assertEquals("音乐，音月的音，音乐的乐", table.explain("音乐", reading = "yin yue"))
        assertEquals("长大，长大的长，大小的大", table.explain("长大", reading = "zhang da"))
        assertTrue(table.explain("重量", reading = "zhong liang").contains("重量的重"))
        assertTrue(table.explain("重复", reading = "chong fu").contains("重复的重"))
        assertTrue(table.explain("长短", reading = "chang duan").contains("长短的长"))
        assertTrue(table.explain("乐观", reading = "le guan").contains("乐观的乐"))
        assertTrue(table.explain("还有", reading = "hai you").contains("还有的还"))
        assertTrue(table.explain("还钱", reading = "huan qian").contains("还钱的还"))
        assertEquals(
            "银行家，银行的银，银行的行，国家的家",
            table.explain("银行家", reading = "yin hang jia"),
        )
        assertEquals("刘备，姓刘的刘，备用的备", table.explain("刘备", reading = "liu bei"))
        assertEquals("银行行长", table.explain("银行行长", reading = "yin hang hang zhang"))
    }

    /** 词组里同音节多声调：注释带声调细选，不带声调取该音节最常用段。 */
    @Test fun toneDistinguishesSameSyllableInWord() {
        assertEquals("冠军，冠军的冠，军队的军", table.explain("冠军", reading = "guan jun"))
        assertEquals("衣冠，衣服的衣，衣冠的冠", table.explain("衣冠", reading = "yi guan1"))
        assertTrue(table.explain("衣冠", reading = "yi guan").contains("冠军的冠"))
        assertEquals("效率，效果的效，效率的率", table.explain("效率", reading = "xiao lv"))
        assertEquals("率领，率领的率，领导的领", table.explain("率领", reading = "shuai ling"))
    }

    /**
     * 词组拿不到读音（联想、简拼输入）：有分读音行的字念最常用段、无分读音行取天坦第一段，
     * 不整条并列、不静默没解释。
     */
    @Test fun wordWithoutReadingFallsBackPerChar() {
        assertEquals("银行，银行的银，行为的行", table.explain("银行"))
        assertEquals("银行，银行的银，行为的行", table.explain("银行", input = "yh"))
        assertEquals("刘备，姓刘的刘，备用的备", table.explain("刘备"))
    }

    /**
     * 资产完整性：天坦表条数与转换口径一致（源表 21623 − 空键 1 − 空值 10 + 现表独有 1），
     * 现表每个字都在天坦表里（合并无丢失），旧表分读音行仍是 342 条供词组选段。
     */
    @Test fun tiantanAssetCompleteAndCoversLegacy() {
        assertEquals(21613, whole.size)
        assertTrue(whole.keys.all { it.length == 1 })
        assertTrue(whole.values.all { it.isNotEmpty() && !it.startsWith(",") && !it.endsWith(",") })
        assertEquals("动物的它", whole["它"])
        assertEquals("木子李", whole["李"])

        var legacyKeys = 0
        var readingRows = 0
        assetFile("sr_char_explain.tsv").bufferedReader(Charsets.UTF_8).useLines { lines ->
            for (line in lines) {
                if (line.isEmpty() || line.startsWith("#")) continue
                val fields = line.split('\t')
                when (fields.size) {
                    2 -> {
                        legacyKeys++
                        assertTrue("现表字 ${fields[0]} 不在天坦表", whole.containsKey(fields[0]))
                    }
                    3 -> readingRows++
                }
            }
        }
        assertEquals(12144, legacyKeys)
        assertEquals(342, readingRows)
    }
}
