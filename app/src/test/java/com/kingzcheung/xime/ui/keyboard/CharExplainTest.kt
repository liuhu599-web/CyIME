package com.kingzcheung.xime.ui.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 多音字组词解释按读音选（第二十八版）：旧表一字一条，行只念「行为的行」、的只念「目的」，
 * 打 hang/de 也照念错读音。直接读 assets 里的真表验，不拿抄本糊弄。
 */
class CharExplainTest {
    private val table: CharExplain.Table by lazy {
        val asset = listOf(
            File("src/main/assets/sr_char_explain.tsv"),
            File("app/src/main/assets/sr_char_explain.tsv"),
        ).first { it.isFile }
        asset.bufferedReader(Charsets.UTF_8).useLines { CharExplain.parse(it) }
    }

    /** 用户五例：按拼音（候选注释）查到对应读音的解释。 */
    @Test fun userExamplesByReading() {
        assertEquals("银行的行", table.explain("行", reading = "hang"))
        assertEquals("大小的大", table.explain("大", reading = "da"))
        assertEquals("我的的", table.explain("的", reading = "de"))
        assertEquals("都是的都", table.explain("都", reading = "dou"))
        assertEquals("石头的石", table.explain("石", reading = "shi"))
    }

    /** 注释拿不到时，单字按输入的完整拼音选（全拼 hang/da/de/dou/shi）。 */
    @Test fun userExamplesByInput() {
        assertEquals("银行的行", table.explain("行", input = "hang"))
        assertEquals("大小的大", table.explain("大", input = "da"))
        assertEquals("我的的", table.explain("的", input = "de"))
        assertEquals("都是的都", table.explain("都", input = "dou"))
        assertEquals("石头的石", table.explain("石", input = "shi"))
    }

    /** 抽样多音字：两个读音的解释能区分，不许串。 */
    @Test fun sampledPolyphonesDistinguishReadings() {
        assertEquals("行为的行", table.explain("行", reading = "xing"))
        assertEquals("银行的行", table.explain("行", reading = "hang"))
        assertEquals("重量的重", table.explain("重", reading = "zhong"))
        assertEquals("重复的重", table.explain("重", reading = "chong"))
        assertEquals("长短的长", table.explain("长", reading = "chang"))
        assertEquals("长大的长", table.explain("长", reading = "zhang"))
        assertEquals("乐观的乐", table.explain("乐", reading = "le"))
        assertEquals("音乐的乐", table.explain("乐", reading = "yue"))
        assertEquals("还有的还", table.explain("还", reading = "hai"))
        assertEquals("还钱的还", table.explain("还", reading = "huan"))
        assertEquals("都是的都", table.explain("都", reading = "dou"))
        assertEquals("首都的都", table.explain("都", reading = "du"))
    }

    /** 词组按词定音：逐字解释时每个字按该词注释里的读音选；四字以上只念词组（现行规矩不变）。 */
    @Test fun wordReadingsPickPerChar() {
        assertEquals("银行，金银的银，银行的行", table.explain("银行", reading = "yin hang"))
        assertTrue(table.explain("首都", reading = "shou du").endsWith("首都的都"))
        assertTrue(table.explain("音乐", reading = "yin yue").endsWith("音乐的乐"))
        assertTrue(table.explain("长大", reading = "zhang da").startsWith("长大，长大的长"))
        assertTrue(table.explain("银行家", reading = "yin hang jia").contains("银行的行"))
        assertEquals("银行行长", table.explain("银行行长", reading = "yin hang hang zhang"))
    }

    /**
     * 拿不到读音（联想候选、简拼/首字母输入）念最常用读音的解释，不并列多读音、不静默没解释：
     * 摸读候选要短，最常用读音大概率就是要的那个。简拼注释在时仍按注释定音（见 wordReadingsPickPerChar）。
     */
    @Test fun noReadingFallsBackToMostCommon() {
        assertEquals("行为的行", table.explain("行"))
        assertEquals("我的的", table.explain("的"))
        assertEquals("都是的都", table.explain("都"))
        assertEquals("行为的行", table.explain("行", input = "h"))
        assertTrue(table.explain("银行", input = "yh").contains("行为的行"))
        // 注释不是拼音（形码、释义）对不上任何读音，同样退回最常用，不念错读音。
        assertEquals("行为的行", table.explain("行", reading = "bank"))
        assertEquals("银行的行", table.explain("行", reading = "时间戳", input = "hang"))
    }

    /** 注释带声调（数字调/声调符号）时同音节也分得开；不带声调取该音节最常用。 */
    @Test fun toneDistinguishesSameSyllable() {
        assertEquals("冠军的冠", table.explain("冠", reading = "guan"))
        assertEquals("冠军的冠", table.explain("冠", reading = "guan4"))
        assertEquals("衣冠的冠", table.explain("冠", reading = "guan1"))
        assertEquals("银行的行", table.explain("行", reading = "háng"))
        assertEquals("行为的行", table.explain("行", reading = "xíng"))
        assertEquals("效率的率", table.explain("率", reading = "lǜ"))
        assertEquals("率领的率", table.explain("率", reading = "shuai"))
    }

    /** 旧表两列条目与用户习惯覆盖照常生效，没有分读音条目的字不受影响。 */
    @Test fun legacyEntriesUnchanged() {
        assertEquals("男他的他", table.explain("他"))
        assertEquals("女她的她", table.explain("她"))
        assertEquals("动物的它", table.explain("它"))
        assertEquals("天地的天", table.explain("天"))
        assertEquals("木子李", table.explain("李", reading = "li"))
        assertEquals("刘备，姓刘的刘，备用的备", table.explain("刘备", reading = "liu bei"))
        assertEquals("1 张".let { table.explain(it) }, table.explain("张"))
    }
}
